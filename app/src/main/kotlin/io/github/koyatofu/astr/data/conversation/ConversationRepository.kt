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

    /** 会話セッションの議事録を、時刻の順に流す。 */
    fun observeMessages(sessionId: Long): Flow<List<Message>>

    /** 議事録に 1 行足し、その行の番号を返す。 */
    suspend fun addMessage(message: NewMessage): Result<Long>

    /**
     * 返事待ちの行を閉じる。返事待ちでない行なら、何も変えずに失敗する。
     *
     * 失敗で閉じるときは原因が要り、失敗でないときは原因を付けない。
     */
    suspend fun finishReply(messageId: Long, reply: FinishedReply): Result<Unit>

    /** 要約と、要約に入れた最後の議事録の行を、一緒に保存する。 */
    suspend fun saveSummary(
        sessionId: Long,
        summary: String,
        summarizedMessageId: Long
    ): Result<Unit>

    /** 残っている返事待ちの行を、予備の文 [text] と原因 [cause] を入れて、すべて失敗で閉じる。閉じた行の数を返す。 */
    suspend fun failPendingReplies(cause: FailureCause, text: String): Result<Int>
}
