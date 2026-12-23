package io.github.koyatofu.astr.data.conversation

import io.github.koyatofu.astr.arch.data.Repository
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** 会話セッションと議事録と要約。 */
interface ConversationRepository : Repository {
    /**
     * [sessionDate]（日の区切りで数えた今日）の会話セッションを返す。
     *
     * 今続いている会話セッションの会話日付が [sessionDate] でなければ、閉じてから新しく始める。
     */
    suspend fun currentSession(sessionDate: LocalDate): Result<ChatSession>

    fun observeSession(id: Long): Flow<ChatSession?>

    /** 会話セッションの議事録を、時刻の順に流す。忘れた行は入らない。 */
    fun observeMessages(sessionId: Long): Flow<List<Message>>

    /**
     * [sessionId] のほかの会話セッションの議事録を、新しいほうから [turns] 往復だけ、時刻の順に流す。
     *
     * 往復は、利用者の発言の数で数える。足りなければ、あるだけ流す。
     */
    fun observeEarlierMessages(sessionId: Long, turns: Int): Flow<List<EarlierMessage>>

    /** 議事録に 1 行足し、その行の番号を返す。 */
    suspend fun addMessage(message: NewMessage): Result<Long>

    /**
     * 返事待ちの行を閉じる。返事待ちでない行なら、何も変えずに失敗する。
     *
     * 失敗で閉じるときは原因が要る。途中で閉じるときは、言い直しのときだけ [FailureCause.SUPERSEDED] を付ける。
     */
    suspend fun finishReply(messageId: Long, reply: FinishedReply): Result<Unit>

    /**
     * 要約と、要約に入れた最後の議事録の行を、一緒に保存する。
     *
     * [sources] は要約の元にした行、[basedOn] は元にした前の要約の、最後の行。
     * まとめている間にどちらかが忘れられていたら、何も変えずに失敗する。
     */
    suspend fun saveSummary(
        sessionId: Long,
        summary: String,
        summarizedMessageId: Long,
        sources: List<Long> = emptyList(),
        basedOn: Long? = null
    ): Result<Unit>

    /**
     * [words] のどれかが入っている行を、全部の会話から、新しい順に [limit] 件まで探す。
     *
     * [before] があれば、その番号より前の行だけを見る。
     */
    suspend fun searchMessages(
        words: List<String>,
        limit: Int,
        before: Long? = null
    ): Result<List<Message>>

    /** [ids] の行。もうない行と、忘れた行は入らない。 */
    suspend fun findMessages(ids: List<Long>): Result<List<Message>>

    /**
     * [ids] の行に、忘れた印を付ける。付けた行は、この置き場から読めなくなる。端末のデータは残る。
     *
     * [askedIn] は「忘れて」と頼んだ発言で、その発言と返事にも付ける。
     * 付けた行が入っている要約は捨てる。
     */
    suspend fun forgetMessages(ids: List<Long>, askedIn: Long?): Result<Unit>

    /** 残っている返事待ちの行を、予備の文 [text] と原因 [cause] を入れて、すべて失敗で閉じる。閉じた行の数を返す。 */
    suspend fun failPendingReplies(cause: FailureCause, text: String): Result<Int>

    /** 発言か返事がある会話セッションを、新しい順に流す。 */
    fun observeSessions(): Flow<List<SessionSummary>>

    /** どの日の会話にでも、発言か返事の行があるか。失敗した返事も数える。 */
    suspend fun hasMessages(): Result<Boolean>

    /** 会話セッションを、議事録ごと消す。[today] の会話と、返事待ちの行がある会話は消さない。 */
    suspend fun deleteSession(id: Long, today: LocalDate): Result<DeletedSession>

    /** 暗号にする前の版で書いた文章を、暗号に書き直す。途中で止まっても、次に呼べば残りを続ける。 */
    suspend fun encryptOldTexts(): Result<Unit>
}
