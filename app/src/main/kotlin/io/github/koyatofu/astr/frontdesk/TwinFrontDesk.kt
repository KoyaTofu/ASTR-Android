package io.github.koyatofu.astr.frontdesk

import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.FallbackLines
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.network.NetworkMonitor
import io.github.koyatofu.astr.core.time.toSessionDate
import io.github.koyatofu.astr.core.voice.Heard
import io.github.koyatofu.astr.core.voice.HearingProblem
import io.github.koyatofu.astr.core.voice.SpeechOutput
import io.github.koyatofu.astr.core.voice.SpeechToText
import io.github.koyatofu.astr.core.voice.spokenForm
import io.github.koyatofu.astr.data.conversation.ConversationRepository
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.FinishedReply
import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.NewMessage
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.settings.AstrSettings
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.settings.VoiceOutside
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 窓口係。利用者の声と文字を受け、返事を見せて読み上げ、議事録に残す。
 *
 * リモコンも機能も進行役も呼ばない。進行役は [state] の [FrontDeskState.waiting] を見て動き、
 * 返事を [addSentence] などで渡す。返事が来ないときは、決まった時間で予備の文を返す。
 *
 * 状態の元になる変数は [lock] の中でだけ変え、終わりに [publish] でまとめて公開する。
 */
@Singleton
class TwinFrontDesk @Inject constructor(
    private val conversations: ConversationRepository,
    private val settings: SettingsRepository,
    private val network: NetworkMonitor,
    private val mode: ModeController,
    private val ears: SpeechToText,
    private val mouth: SpeechOutput,
    private val clock: Clock,
    private val zone: Provider<ZoneId>,
    @param:ApplicationScope private val scope: CoroutineScope
) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(FrontDeskState())
    val state: StateFlow<FrontDeskState> = _state.asStateFlow()

    private var inVoice = false
    private var waiting: WaitingReply? = null
    private var notice: Notice? = null
    private var troubles = 0
    private var sleepIntent: Boolean? = null
    private var hearing: String? = null
    private var sessionId: Long? = null
    private var unsaved: String? = null

    // 声を止めた返事の続きは、文字だけ受け取る
    private var muted = false

    // あいさつを読み終えたら、声の会話を終える
    private var leaveAfterReply = false
    private var draftPresent = false

    private var listenJob: Job? = null
    private var silence: Timer? = null

    // 閉じ終わるのを待ってから次を開けるための、最後に聞いた係
    private var lastListen: Job? = null
    private var speakJob: Job? = null
    private val speakQueue = ArrayDeque<String>()
    private var sentenceDeadline: Timer? = null
    private var replyDeadline: Timer? = null

    init {
        // 聞かないモードになったら、聞くのも話すのもすぐやめる
        scope.launch {
            mode.state.collect { now ->
                if (now != AstrMode.NORMAL) {
                    lock.withLock {
                        if (inVoice) leaveVoice(Notice.QUIET)
                        publish()
                    }
                }
            }
        }
    }

    // region 画面から

    /** 今日の会話セッションを開く。はじめての設定を終えた直後なら、双子から話し始める。 */
    suspend fun open(): Receipt<Unit> = act {
        if (waiting != null) return@act Receipt.Done(Unit)
        val config = config()
        val session = stored { conversations.currentSession(today(config)) }
            .getOrElse { return@act storageFailed(it) }.id
        sessionId = session
        if (config.setup.awaitsIntroduction && !inVoice) greet(session) else Receipt.Done(Unit)
    }

    // 前から使っている人には、あいさつしない。失敗したあいさつも、ふだんの会話と同じく「もう一度送る」で聞き直す
    private suspend fun greet(session: Long): Receipt<Unit> {
        val begun = stored { conversations.hasMessages() }.getOrElse { return storageFailed(it) }
        if (begun) return Receipt.Done(Unit)
        notice = null
        if (!hasApiKey()) {
            notice = Notice.NO_API_KEY
            return Receipt.Done(Unit)
        }
        inVoice = hearingProblem() == null
        leaveAfterReply = false
        return waitForReply(session)
    }

    /** 声の会話を始める。 */
    suspend fun startVoice(): Receipt<Unit> = act {
        if (inVoice) return@act Receipt.Rejected("もう声の会話中")
        notice = null
        if (!hasApiKey()) return@act rejected(Notice.NO_API_KEY, "API キーがない")
        hearingProblem()?.let { return@act rejected(Notice.of(it), "聞けない: $it") }
        inVoice = true
        leaveAfterReply = false
        muted = false
        // 文字で待っていた返事があれば、それを声で受け取る
        if (waiting == null) listen()
        Receipt.Done(Unit)
    }

    /** 文字の発言を送る。 */
    suspend fun send(text: String): Receipt<Unit> = act {
        val body = text.trim()
        if (body.isEmpty()) return@act Receipt.Rejected("発言が空")
        notice = null
        if (!hasApiKey()) return@act rejected(Notice.NO_API_KEY, "API キーがない")
        addUtterance(body, InputKind.TEXT)
    }

    /** 読み上げをすぐ止めて、聞き始める。残りの返事は文字だけで受け取る。 */
    suspend fun stopSpeaking(): Receipt<Unit> = act {
        if (speakJob == null) return@act Receipt.Rejected("話していない")
        stopVoice()
        muted = true
        leaveAfterReply = false
        listen()
        Receipt.Done(Unit)
    }

    /** 声の会話をやめる。待っている返事は、文字で受け取る。 */
    suspend fun endVoice(): Receipt<Unit> = act {
        if (!inVoice) return@act Receipt.Rejected("声の会話中でない")
        leaveVoice()
        Receipt.Done(Unit)
    }

    /** 失敗した返事を、発言を打ち直さずに聞き直す。 */
    suspend fun retryLast(): Receipt<Unit> = act {
        val session = sessionId ?: return@act Receipt.Rejected(NOTHING_TO_RETRY)
        if (waiting != null) return@act Receipt.Rejected(NOTHING_TO_RETRY)
        val last = stored { Result.success(conversations.observeMessages(session).first()) }
            .getOrElse { return@act storageFailed(it) }.lastOrNull()
        if (last?.speaker != Speaker.AI || last.status != MessageStatus.FAILED) {
            return@act Receipt.Rejected(NOTHING_TO_RETRY)
        }
        notice = null
        if (!hasApiKey()) return@act rejected(Notice.NO_API_KEY, "API キーがない")
        unsaved = null
        stopHearing()
        stopVoice()
        waitForReply(session)
    }

    /** 入力欄に送っていない文字があるか。ある間は、10 秒の無言で聞くのをやめない。 */
    suspend fun setDraftPresent(present: Boolean) {
        act {
            if (draftPresent != present) {
                draftPresent = present
                // 話している途中なら、黙ったときの時計をそのままにする
                if (!present && listenJob != null && hearing == null) startSilence()
            }
            Receipt.Done(Unit)
        }
    }

    suspend fun dismissNotice() {
        act {
            notice = null
            Receipt.Done(Unit)
        }
    }

    // endregion

    // region 進行役から

    /** 返事の文を 1 つ足す。もう待っていない返事なら断る。 */
    suspend fun addSentence(replyId: Long, sentence: String): Receipt<Unit> = act {
        val reply = waitingFor(replyId) ?: return@act Receipt.Rejected(NOT_WAITING)
        waiting = reply.copy(text = reply.text + sentence)
        watchSentence(replyId, config().replySentenceGapTimeout)
        if (inVoice && !muted) say(sentence)
        settle()
        Receipt.Done(Unit)
    }

    /** 返事が届き終えた。 */
    suspend fun finishReply(replyId: Long): Receipt<Unit> = act {
        val reply = waitingFor(replyId) ?: return@act Receipt.Rejected(NOT_WAITING)
        if (reply.text.isBlank()) {
            fail(reply, FailureCause.BROKEN_RESPONSE)
        } else {
            troubles = 0
            close(reply, FinishedReply(reply.text, MessageStatus.OK))
            settle()
        }
        Receipt.Done(Unit)
    }

    suspend fun failReply(replyId: Long, cause: FailureCause): Receipt<Unit> = act {
        val reply = waitingFor(replyId) ?: return@act Receipt.Rejected(NOT_WAITING)
        fail(reply, cause)
        Receipt.Done(Unit)
    }

    /** 会話を終える（T-1）。あいさつを読み終えてから、声の会話を終える。 */
    suspend fun endConversation(replyId: Long, sleep: Boolean): Receipt<Unit> = act {
        waitingFor(replyId) ?: return@act Receipt.Rejected(NOT_WAITING)
        sleepIntent = sleep
        leaveAfterReply = inVoice
        Receipt.Done(Unit)
    }

    suspend fun saveSummary(
        sessionId: Long,
        summary: String,
        summarizedMessageId: Long,
        sources: List<Long> = emptyList(),
        basedOn: Long? = null
    ): Receipt<Unit> = act {
        stored {
            conversations.saveSummary(sessionId, summary, summarizedMessageId, sources, basedOn)
        }
            .fold({ Receipt.Done(Unit) }, { Receipt.Failed(it) })
    }

    // endregion

    /** 起動したときに、前に終わらなかった返事待ちを閉じる。 */
    suspend fun recover(): Receipt<Unit> = act {
        if (waiting != null) return@act Receipt.Rejected("返事を待っている")
        val cause = FailureCause.INTERRUPTED
        stored { conversations.failPendingReplies(cause, FallbackLines.lineFor(cause)) }
            .fold({ Receipt.Done(Unit) }, { Receipt.Failed(it) })
    }

    // region 発言と返事（lock の中で呼ぶ）

    private suspend fun addUtterance(text: String, input: InputKind): Receipt<Unit> {
        stopHearing()
        stopVoice()
        notice = null
        unsaved = null
        waiting?.let { supersede(it) }
        sleepIntent = null
        leaveAfterReply = false
        val session = stored { conversations.currentSession(today(config())) }
            .getOrElse { return storageFailed(it) }.id
        sessionId = session
        stored {
            conversations.addMessage(
                NewMessage(session, clock.now(), Speaker.USER, input, text, MessageStatus.OK)
            )
        }.onFailure { return storageFailed(it) }
        return waitForReply(session)
    }

    private suspend fun waitForReply(session: Long): Receipt<Unit> {
        val input = if (inVoice) InputKind.VOICE else InputKind.TEXT
        val id = stored {
            conversations.addMessage(
                NewMessage(session, clock.now(), Speaker.AI, input, "", MessageStatus.PENDING)
            )
        }.getOrElse { return storageFailed(it) }
        val reply = WaitingReply(id, session)
        muted = false
        waiting = reply
        if (network.isOnline.value) {
            val config = config()
            watchSentence(id, config.replyFirstSentenceTimeout)
            replyDeadline = after(config.replyTimeout) { expire(id) }
        } else {
            fail(reply, FailureCause.NO_NETWORK)
        }
        return Receipt.Done(Unit)
    }

    private suspend fun fail(reply: WaitingReply, cause: FailureCause) {
        if (cause in TROUBLES) troubles++
        Notice.of(cause)?.let { notice = it }
        if (reply.text.isBlank()) {
            val line = FallbackLines.lineFor(cause)
            close(reply, FinishedReply(line, MessageStatus.FAILED, cause))
            if (inVoice && !muted) say(line)
        } else {
            close(reply, FinishedReply(reply.text + FallbackLines.CUT_MARK, MessageStatus.CUT))
        }
        settle()
    }

    // 次の発言が来たので、前の返事をやめる
    private suspend fun supersede(reply: WaitingReply) {
        val cause = FailureCause.SUPERSEDED
        val finished = if (reply.text.isBlank()) {
            FinishedReply(FallbackLines.lineFor(cause), MessageStatus.FAILED, cause)
        } else {
            // 進行役が、まだ答え終えていない話だと分かるように、原因も残す
            FinishedReply(reply.text + FallbackLines.CUT_MARK, MessageStatus.CUT, cause)
        }
        close(reply, finished)
    }

    private suspend fun close(reply: WaitingReply, finished: FinishedReply) {
        sentenceDeadline?.cancel()
        replyDeadline?.cancel()
        waiting = null
        // 残せなくても会話は続ける。行は次の起動で片付く
        stored { conversations.finishReply(reply.id, finished) }
            .onFailure {
                notice = Notice.STORAGE_FAILED
                unsaved = finished.text
            }
    }

    private fun watchSentence(id: Long, limit: Duration) {
        sentenceDeadline?.cancel()
        sentenceDeadline = after(limit) { expire(id) }
    }

    private suspend fun expire(id: Long) {
        waitingFor(id)?.let { fail(it, FailureCause.DEADLINE) }
    }

    private fun waitingFor(id: Long) = waiting?.takeIf { it.id == id }

    /** 声の会話中なら、次に何をするかを決める。 */
    private suspend fun settle() {
        if (!inVoice || speakJob != null || listenJob != null || waiting != null) return
        if (leaveAfterReply) leaveVoice() else listen()
    }

    // endregion

    // region 聞く（lock の中で呼ぶ）

    private suspend fun hearingProblem(): HearingProblem? =
        if (mode.current() != AstrMode.NORMAL) HearingProblem.QUIET else ears.problem(outside())

    /** 声を端末の外に送ってよいか。聞くたびに確かめる。 */
    private suspend fun outside() = config().voiceOutside == VoiceOutside.ALLOWED

    private suspend fun listen() {
        hearingProblem()?.let { return leaveVoice(Notice.of(it)) }
        hearing = null
        startSilence()
        val previous = lastListen
        val job = scope.launch {
            val me = currentCoroutineContext()[Job]
            previous?.join()
            while (true) {
                val end = ears.listen(outside())
                    .onEach { if (it is Heard.Partial) heardPartial(me, it.text) }
                    .first { it !is Heard.Partial }
                // ここまで来たら、マイクは閉じている
                val done = lock.withLock {
                    (listenJob !== me || heard(end)).also { publish() }
                }
                if (done) break
                delay(RELISTEN_DELAY)
            }
        }
        listenJob = job
        lastListen = job
    }

    private suspend fun heardPartial(me: Job?, text: String) = lock.withLock {
        if (listenJob === me && text.isNotBlank()) {
            hearing = text
            silence?.cancel()
            silence = after(HEARING_STUCK) {
                if (listenJob === me) leaveVoice(Notice.MIC_UNAVAILABLE)
            }
            publish()
        }
    }

    // 聞き終えたら true。まだ聞き続けるなら false
    private suspend fun heard(end: Heard): Boolean {
        if (end is Heard.Utterance && end.text.isNotBlank()) {
            // この後の処理は聞く係の中で続くので、自分を止めないよう先に手放す
            listenJob = null
            addUtterance(end.text.trim(), InputKind.VOICE)
            return true
        }
        if (end is Heard.Failed) {
            listenJob = null
            leaveVoice(Notice.of(end.problem))
            return true
        }
        // 音声認識は 10 秒より早く諦めることがある。無言の時計はそのままで、聞き直す
        if (hearing != null) {
            hearing = null
            startSilence()
        }
        return false
    }

    private suspend fun startSilence() {
        silence?.cancel()
        silence = after(config().listenSilenceTimeout) {
            if (listenJob != null && hearing == null) {
                // 送っていない文字がある間は聞き続け、欄が空になったら数え直す
                if (!draftPresent) leaveVoice()
            }
        }
    }

    private fun stopHearing() {
        silence?.cancel()
        listenJob?.cancel()
        listenJob = null
        hearing = null
    }

    // endregion

    // region 話す（lock の中で呼ぶ）

    private fun say(sentence: String) {
        if (mode.current() != AstrMode.NORMAL) return
        speakQueue += spokenForm(sentence) ?: return
        if (speakJob != null) return
        speakJob = scope.launch {
            val me = currentCoroutineContext()[Job]
            while (true) {
                val next = lock.withLock {
                    if (speakJob !== me) return@launch
                    speakQueue.removeFirstOrNull() ?: run {
                        speakJob = null
                        settle()
                        publish()
                        return@launch
                    }
                }
                val spoken = speak(next)
                if (spoken == null || spoken.isFailure) {
                    lock.withLock {
                        if (speakJob === me) notice = Notice.VOICE_OUTPUT_FAILED
                        publish()
                    }
                }
            }
        }
    }

    // 聞かないモードになったら、鍵が空くのを待たずに、ここで音を止める
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun speak(text: String): Result<Unit>? =
        withTimeoutOrNull(SPEAK_START + SPEAK_PER_CHAR * text.length) {
            mode.state.map { it == AstrMode.NORMAL }
                .distinctUntilChanged()
                .mapLatest { allowed ->
                    if (allowed) mouth.speak(text) else Result.success(Unit)
                }
                .first()
        }

    private fun stopVoice() {
        speakQueue.clear()
        speakJob?.cancel()
        speakJob = null
    }

    private fun leaveVoice(reason: Notice? = null) {
        stopHearing()
        stopVoice()
        inVoice = false
        leaveAfterReply = false
        if (reason != null) notice = reason
    }

    // endregion

    // region 共通

    /**
     * 仕事を 1 つずつ行う。前の仕事を [WAIT_LIMIT] まで待ち、空かなければ断る。
     *
     * 画面が閉じても途中で止まらないよう、アプリ全体の Scope で動かす。
     */
    private suspend fun act(body: suspend () -> Receipt<Unit>): Receipt<Unit> = scope.async {
        var locked = false
        try {
            withTimeoutOrNull(WAIT_LIMIT) {
                lock.lock()
                locked = true
            }
            if (!locked) return@async Receipt.Rejected("実行中")
            try {
                body()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                Receipt.Failed(e)
            } catch (e: Exception) {
                Receipt.Failed(e)
            }.also { publish() }
        } finally {
            if (locked) lock.unlock()
        }
    }.await()

    /** 決まった時間の後に [body] を行う。止めた後に動き出さないよう、鍵を取ってから確かめる。 */
    private fun after(limit: Duration, body: suspend () -> Unit): Timer {
        val timer = Timer()
        timer.job = scope.launch {
            delay(limit)
            // body の中で自分の時計を止めても、続きが止まらないよう別に動かす
            scope.launch {
                lock.withLock {
                    if (!timer.cancelled) {
                        body()
                        publish()
                    }
                }
            }
        }
        return timer
    }

    /** 時計。lock の中でだけ触る。時間が来た直後に止めても、動き出さない。 */
    private class Timer {
        var job: Job? = null
        var cancelled = false
            private set

        fun cancel() {
            cancelled = true
            job?.cancel()
        }
    }

    private fun publish() {
        _state.value = FrontDeskState(
            activity = when {
                speakJob != null -> Activity.SPEAKING
                listenJob != null -> Activity.LISTENING
                waiting != null -> Activity.THINKING
                else -> Activity.IDLE
            },
            inVoice = inVoice,
            waiting = waiting,
            notice = notice,
            aiTrouble = troubles >= TROUBLE_LIMIT,
            sleepIntent = sleepIntent,
            hearing = hearing,
            sessionId = sessionId,
            unsavedReply = unsaved
        )
    }

    private suspend fun <T> stored(block: suspend () -> Result<T>): Result<T> =
        withTimeoutOrNull(STORE_LIMIT) { block() }
            ?: Result.failure(IllegalStateException("端末の保存先が $STORE_LIMIT で返らない"))

    private suspend fun config(): AstrSettings = withTimeoutOrNull(STORE_LIMIT) {
        // 読めなければ、初期値で続ける
        settings.settings.catch { emit(AstrSettings()) }.first()
    } ?: AstrSettings()

    private suspend fun hasApiKey(): Boolean = stored { settings.readApiKey() }.getOrNull() != null

    // 日の区切り（午前 4 時など）で数えた今日
    private fun today(config: AstrSettings): LocalDate =
        clock.now().toSessionDate(zone.get(), config.dayBoundaryHour)

    private fun rejected(reason: Notice, text: String): Receipt<Nothing> {
        notice = reason
        return Receipt.Rejected(text)
    }

    private fun storageFailed(cause: Throwable): Receipt<Nothing> {
        if (inVoice) leaveVoice()
        notice = Notice.STORAGE_FAILED
        return Receipt.Failed(cause)
    }

    // endregion

    private companion object {
        const val NOT_WAITING = "もう待っていない"
        const val NOTHING_TO_RETRY = "送り直すものがない"

        /** 「AI につながらない」を出すまでの、続けての失敗の数。 */
        const val TROUBLE_LIMIT = 2
        val TROUBLES = setOf(
            FailureCause.DEADLINE,
            FailureCause.UNAVAILABLE,
            FailureCause.BROKEN_RESPONSE
        )

        val WAIT_LIMIT = 10.seconds
        val STORE_LIMIT = 5.seconds

        /** 話し始めた後に、音声認識が黙ったとみなすまでの時間。 */
        val HEARING_STUCK = 15.seconds
        val RELISTEN_DELAY = 300.milliseconds

        /** 1 文の読み上げを待つ時間。始まるまでの分と、1 文字あたりの分。 */
        val SPEAK_START = 10.seconds
        val SPEAK_PER_CHAR = 400.milliseconds
    }
}
