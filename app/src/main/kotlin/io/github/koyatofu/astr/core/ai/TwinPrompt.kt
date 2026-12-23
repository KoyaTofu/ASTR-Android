package io.github.koyatofu.astr.core.ai

import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.TwinProfile

/** 双子の設定を、AI が読める文にする。 */
internal object TwinPrompt {
    /** 決めてあるものだけを書く。名前がなければ、アプリの名前で名乗る。 */
    fun settings(twin: TwinProfile): String = listOfNotNull(
        "あなたの名前：${twin.name ?: APP_NAME}",
        when (twin.politeness) {
            Politeness.NONE -> null
            Politeness.POLITE -> "口調：敬語で話す"
            Politeness.CASUAL -> "口調：タメ口で話す"
        },
        twin.dialect?.let { "方言：$it" },
        twin.callMe?.let { "ユーザーの呼び方：$it" },
        twin.replyNote?.let { "返し方の好み：$it" },
        twin.personality?.let { "あなたの性格：$it" }
            ?: twin.answers.takeUnless { it.isEmpty }?.let { answers(it) }
    ).joinToString("\n", prefix = "$HEADER\n")

    /** 質問と答え。答えていない質問は書かない。 */
    fun answers(answers: PersonalityAnswers): String =
        QUESTIONS.zip(answers.all).mapNotNull { (question, answer) ->
            answer?.let { question.choices.getOrNull(it) }?.let { "${question.text}：$it" }
        }.joinToString("\n", prefix = "ユーザーが双子に望むこと\n")

    private class Question(val text: String, vararg val choices: String)

    private const val APP_NAME = "ASTR（まだ決めてもらっていないので、アプリの名前を使う。書くときは、いつも ASTR と書く）"
    private const val HEADER = "双子の設定。この通りに話す"
    private val QUESTIONS = listOf(
        Question("悩んでいるとき", "話を聞いてほしい", "一緒に考えてほしい", "はっきり言ってほしい"),
        Question("話すテンポ", "のんびり", "ふつう", "てきぱき"),
        Question("意見が違うとき", "やわらかく伝えて", "理由と一緒に伝えて", "遠慮なく言って")
    )
}
