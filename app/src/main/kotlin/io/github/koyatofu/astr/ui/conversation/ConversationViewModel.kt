package io.github.koyatofu.astr.ui.conversation

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.caller.AstrViewModel
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.time.nextAfter
import io.github.koyatofu.astr.core.time.toClockText
import io.github.koyatofu.astr.core.voice.MicrophoneGate
import io.github.koyatofu.astr.data.conversation.ConversationRepository
import io.github.koyatofu.astr.data.conversation.EarlierMessage
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.Message
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.settings.VoiceOutside
import io.github.koyatofu.astr.feature.alarm.AlarmFeature
import io.github.koyatofu.astr.feature.alarm.Timer
import io.github.koyatofu.astr.feature.memory.MemoryFeature
import io.github.koyatofu.astr.feature.profile.ApiKeyStatus
import io.github.koyatofu.astr.feature.profile.SavedKeyFeature
import io.github.koyatofu.astr.feature.profile.SavedKeyState
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.feature.quietmode.QuietModeFeature
import io.github.koyatofu.astr.feature.quietmode.QuietState
import io.github.koyatofu.astr.frontdesk.Notice
import io.github.koyatofu.astr.frontdesk.TwinFrontDesk
import io.github.koyatofu.astr.remote.UserRemote
import io.github.koyatofu.astr.ui.problem
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Provider
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch

/**
 * 会話の画面の ViewModel。
 *
 * 会話のボタンは窓口係を直接呼び、設定に関わるボタンは UserRemote を押す。議事録は読むだけ。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ConversationViewModel @Inject constructor(
    remote: UserRemote,
    profile: TwinProfileFeature,
    private val quiet: QuietModeFeature,
    savedKey: SavedKeyFeature,
    alarms: AlarmFeature,
    memory: MemoryFeature,
    gate: MicrophoneGate,
    conversations: ConversationRepository,
    settings: SettingsRepository,
    private val desk: TwinFrontDesk,
    private val clock: Clock,
    private val zone: Provider<ZoneId>,
    @param:ApplicationScope private val appScope: CoroutineScope
) : AstrViewModel<UserRemote>(remote) {
    private val _uiState = MutableStateFlow(ConversationUiState())
    val uiState: StateFlow<ConversationUiState> = _uiState.asStateFlow()

    init {
        desk.state
            .onEach { state -> _uiState.update { it.copy(desk = state) } }
            .launchIn(viewModelScope)
        desk.state.map { it.sessionId }
            .distinctUntilChanged()
            .flatMapLatest { id ->
                if (id == null) return@flatMapLatest flowOf(NO_MESSAGES)
                // 読めなければ、吹き出しを出さない。前のやりとりを待たずに、今日の会話を先に出す
                val today = conversations.observeMessages(id).catch { emit(emptyList()) }
                val earlier = conversations.observeEarlierMessages(id, EARLIER_TURNS)
                    .onStart { emit(emptyList()) }
                    .catch { emit(emptyList()) }
                combine(today, earlier) { now, before -> now to before }
            }
            // 日が変わったときに同じ行が 2 つ並ばないように、一緒に入れ替える
            .onEach { (now, before) ->
                _uiState.update { it.copy(messages = now, earlier = before) }
            }
            .launchIn(viewModelScope)
        settings.settings
            .onEach { now -> _uiState.update { it.copy(twin = now.twin) } }
            .launchIn(viewModelScope)
        gate.state
            .onEach { inUse -> _uiState.update { it.copy(microphoneInUse = inUse) } }
            .launchIn(viewModelScope)
        profile.changes
            .onEach { change ->
                _uiState.update { it.copy(budgetNotice = change.state.budgetNotice) }
            }
            .launchIn(viewModelScope)
        quiet.changes
            .onEach { change -> _uiState.update { it.copy(quiet = change.state.toBanner()) } }
            .launchIn(viewModelScope)
        alarms.changes
            .flatMapLatest { change ->
                flow {
                    while (true) {
                        emit(change.state)
                        // 残り時間を進める。動いているものがなければ、次に変わるまで待つ
                        if (change.state.timers.all { it.ringing }) break
                        delay(1.seconds)
                    }
                }
            }
            .onEach { state ->
                _uiState.update {
                    it.copy(
                        timers = state.timers.map { timer -> timer.toRow() },
                        needsExactAlarm = state.needsExactAlarm
                    )
                }
            }
            .launchIn(viewModelScope)
        memory.changes
            .flatMapLatest { change ->
                flow {
                    val pending = change.state.pending
                    // 期限が過ぎたら、案内を片付ける。眠っている間に過ぎることもあるので、時計と比べる
                    while (pending != null && !pending.isExpired(clock.now())) {
                        emit(pending)
                        delay(1.seconds)
                    }
                    emit(null)
                }
            }
            .onEach { pending ->
                _uiState.update { it.copy(pendingForget = pending) }
            }
            .launchIn(viewModelScope)
        combine(profile.changes, savedKey.changes) { now, key ->
            // 前のキーの結果を、入れ直したキーの結果として出さない
            val same = !now.state.loaded || now.state.apiKeyTail == key.state.tail
            key.state.takeIf { same }?.toLine()
        }
            .distinctUntilChanged()
            .withIndex()
            // 画面を作り直しただけなら、もう見せた「使えるよ」は出さない
            .map { (index, line) -> line.takeUnless { index == 0 && it == KeyLine.USABLE } }
            .transformLatest { line ->
                emit(line)
                if (line == KeyLine.USABLE || line == KeyLine.UNCHECKED) {
                    delay(KEY_LINE_SHOWN)
                    emit(null)
                }
            }
            .onEach { line -> _uiState.update { it.copy(keyLine = line) } }
            .launchIn(viewModelScope)
        // 聞き始めてから、端末の中ではできないと分かることもあるので、窓口係の案内を見て聞く
        combine(desk.state, settings.settings) { now, saved ->
            now.notice == Notice.VOICE_LEAVES_DEVICE &&
                saved.voiceOutside == VoiceOutside.NOT_ASKED
        }
            .distinctUntilChanged()
            .onEach { ask -> if (ask) _uiState.update { it.copy(askingVoice = true) } }
            .launchIn(viewModelScope)
        press({ loadProfile() })
    }

    private fun SavedKeyState.toLine(): KeyLine? = when {
        checking -> KeyLine.CHECKING
        status == ApiKeyStatus.NotChecked -> null
        status == ApiKeyStatus.Usable -> KeyLine.USABLE
        status == ApiKeyStatus.Unusable(FailureCause.API_KEY_REJECTED) -> KeyLine.REJECTED
        else -> KeyLine.UNCHECKED
    }

    fun onDismissKeyLine() = _uiState.update { it.copy(keyLine = null) }

    /** 断った後の案内から、声も使うように選び直す。 */
    fun onAskVoice() = _uiState.update { it.copy(askingVoice = true) }

    /** 声を端末の外に送ってよいかの答え。よければ、そのまま話し始める。 */
    fun onVoiceAnswer(allowed: Boolean) {
        _uiState.update { it.copy(askingVoice = false) }
        viewModelScope.launch {
            val receipt = remote.setVoiceOutside(allowed)
            desk.dismissNotice()
            showProblem(receipt)
            if (allowed && receipt is Receipt.Done) startVoiceOrAsk()
        }
    }

    /** [id] は、案内に出している記憶の番号。 */
    fun onForget(id: Long) = settleForget { confirmDeleteMemory(id) }

    fun onKeepMemory() = settleForget { cancelDeleteMemory() }

    fun onDismissProblem() = _uiState.update { it.copy(problem = null) }

    private fun settleForget(button: suspend UserRemote.() -> Receipt<Unit>) {
        viewModelScope.launch {
            showProblem(remote.button())
        }
    }

    /** 画面が見えるようになるたびに呼ぶ。日が変わっていたら、今日の会話に切り替わる。 */
    fun onStart() = call { open() }

    /** 聞かないモード中なら、解除していいかを聞く。自分で始めたときも、時間割のときも同じ。 */
    fun onStartVoice() = call { startVoiceOrAsk() }

    private suspend fun startVoiceOrAsk() {
        desk.startVoice()
        // モードは窓口係が見る。見張りの切り替えが遅れていても、聞かない時間なら断られる
        if (desk.state.value.notice != Notice.QUIET) return
        desk.dismissNotice()
        _uiState.update { it.copy(quietAsk = QuietAsk.TALK) }
    }

    fun onStartQuiet(length: QuietLength) {
        val now = clock.now()
        val until = when (length) {
            QuietLength.Forever -> null
            is QuietLength.For -> now + length.length
            is QuietLength.Until -> length.time.nextAfter(now, zone.get())
        }
        press({ startQuietMode(until) }, ::showProblem)
    }

    fun onStopTimer(id: Long) = press({ stopTimer(id) }, ::showProblem)

    fun onReleaseQuiet() = press({ releaseQuietMode(confirmed = false) }) { receipt ->
        if (receipt is Receipt.NeedsConfirmation) {
            _uiState.update { it.copy(quietAsk = QuietAsk.RELEASE) }
        } else {
            showProblem(receipt)
        }
    }

    /** 解除していいかの確認で、OK が押された。 */
    fun onConfirmRelease() {
        val ask = _uiState.value.quietAsk ?: return
        _uiState.update { it.copy(quietAsk = null) }
        viewModelScope.launch {
            val receipt = remote.releaseQuietMode(confirmed = true)
            // 聞いている間に終わっていて断られたときも、話し始めてよい
            if (ask == QuietAsk.TALK && receipt !is Receipt.Failed) {
                startVoiceOrAsk()
            } else {
                showProblem(receipt)
            }
        }
    }

    fun onKeepQuiet() = _uiState.update { it.copy(quietAsk = null) }

    private fun showProblem(receipt: Receipt<Unit>) =
        _uiState.update { it.copy(problem = receipt.problem()) }

    fun onStopSpeaking() = call { stopSpeaking() }

    fun onEndVoice() = call { endVoice() }

    fun onRetry() = call { retryLast() }

    fun onDismissNotice() = call { dismissNotice() }

    fun onDismissBudgetNotice() = press({ dismissBudgetNotice() })

    fun onDraftChanged(text: String) = call { setDraftPresent(text.isNotBlank()) }

    fun onSend(text: String) {
        if (_uiState.value.sending) return
        _uiState.update { it.copy(sending = true) }
        viewModelScope.launch {
            val sent = desk.send(text) is Receipt.Done
            _uiState.update { it.copy(sending = false, sentText = text.takeIf { sent }) }
        }
    }

    /** 画面がなくなったら、入力欄もなくなる。書きかけを理由に聞き続けないようにする。 */
    override fun onCleared() {
        appScope.launch { desk.setDraftPresent(false) }
    }

    /** 画面が入力欄を片付けたら呼ぶ。 */
    fun onInputCleared() = _uiState.update { it.copy(sentText = null) }

    private fun Timer.toRow(): TimerRow {
        val left = (dueAt - clock.now()).coerceAtLeast(Duration.ZERO)
        val remaining = left.toComponents { hours, minutes, seconds, _ ->
            val rest = "%02d:%02d".format(Locale.ROOT, minutes, seconds)
            if (hours > 0) "$hours:$rest" else rest
        }
        return TimerRow(id, label, remaining.takeIf { !ringing })
    }

    private fun QuietState.toBanner(): QuietBanner? {
        if (mode != AstrMode.QUIET) return null
        val end = quietEnd ?: until
        return QuietBanner(
            end?.toClockText(clock.now(), zone.get()),
            byTimetable = quietEnd != null
        )
    }

    private fun call(button: suspend TwinFrontDesk.() -> Unit) {
        viewModelScope.launch { desk.button() }
    }

    private companion object {
        /** 今日より前のやりとりを、さかのぼって見せる往復の数。 */
        const val EARLIER_TURNS = 10

        /** API キーを確かめた結果を、出しておく時間。 */
        val KEY_LINE_SHOWN = 4.seconds

        val NO_MESSAGES = emptyList<Message>() to emptyList<EarlierMessage>()
    }
}
