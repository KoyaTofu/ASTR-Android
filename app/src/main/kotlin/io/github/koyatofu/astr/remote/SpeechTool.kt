package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.LlmTool
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.feature.profile.SpeechChange
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** 話し方の道具（T-5）。[AiToolbox] から使う。名前と性格は変えられない。 */
@Singleton
class SpeechTool @Inject constructor(private val remote: AiRemote) {
    val tool: LlmTool = CHANGE_SPEECH

    internal suspend fun run(input: JsonObject): String {
        val politeness = input.value("politeness")?.contentOrNull?.let { name ->
            Politeness.entries.find { it.name == name }
                ?: throw BadValue("politeness は決まった値のどれかにする")
        }
        val receipt = remote.setSpeech(
            SpeechChange(
                politeness = politeness,
                dialect = input.value("dialect")?.contentOrNull,
                callMe = input.value("call_me")?.contentOrNull,
                replyNote = input.value("reply_note")?.contentOrNull
            )
        )
        return if (receipt is Receipt.Done) CHANGED else receipt.reason()
    }

    private companion object {
        const val CHANGED = "変えた。この返事から、新しい話し方で話す。" +
            "「これからは短く話すね」のように、これからどう変わるかを伝える"
        val CHANGE_SPEECH = LlmTool(
            name = "change_speech",
            description = "話し方や返し方を、この先ずっと変える。" +
                "「タメ口でいいよ」「関西弁で話して」「もっと短く話して」などと頼まれたら、聞き返さずに使う。" +
                "変えるものだけを渡し、空の文字を渡すと、なしに戻る。" +
                "「今日だけ短く」「今日はただ聞いてほしい」のような一時の頼みには使わず、その会話の中で応える。",
            inputSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("politeness") {
                        put("type", "string")
                        put("description", "口調。NONE 決めない、POLITE 敬語、CASUAL タメ口")
                        putJsonArray("enum") { Politeness.entries.forEach { add(it.name) } }
                    }
                    text("dialect", "方言。頼まれた言葉のまま。20 字まで")
                    text("call_me", "ユーザーの呼び方。20 字まで")
                    text(
                        "reply_note",
                        "返し方の好み。今の文があれば、それと合わせて 1 つの文にする。100 字まで"
                    )
                }
            }
        )

        fun JsonObjectBuilder.text(name: String, description: String) {
            putJsonObject(name) {
                put("type", "string")
                put("description", description)
            }
        }
    }
}
