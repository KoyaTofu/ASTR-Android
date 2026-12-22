package io.github.koyatofu.astr.core.ai

import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.usage.TokenCounts
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AnthropicLlmClientTest {
    private val server = MockWebServer()
    private lateinit var client: AnthropicLlmClient
    private val apiKey = ApiKey("sk-ant-test-SECRET")
    private val request = LlmRequest(
        model = "claude-haiku-5-5",
        system = listOf(
            PromptBlock("指示", cached = true),
            PromptBlock("要約", cached = true),
            PromptBlock("今日の日付")
        ),
        messages = listOf(
            LlmMessage(LlmMessage.Role.USER, "前の発言"),
            LlmMessage(LlmMessage.Role.USER, "こんにちは", cached = true)
        ),
        maxTokens = 1_024
    )

    @Before
    fun setUp() {
        server.start()
        client = AnthropicLlmClient(OkHttpClient(), server.url("/"))
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun sse(vararg events: String) = MockResponse.Builder()
        .code(200)
        .addHeader("content-type", "text/event-stream")
        .body(events.joinToString("") { "event: x\ndata: $it\n\n" })
        .build()

    private fun error(code: Int, type: String, errorCode: String? = null) = MockResponse.Builder()
        .code(code)
        .body(
            """{"type":"error","error":{"type":"$type","message":"m"""" +
                (errorCode?.let { ""","details":{"error_code":"$it"}""" } ?: "") + "}}"
        )
        .build()

    private suspend fun failureOf(response: MockResponse): LlmFailure {
        server.enqueue(response)
        val last = client.stream(apiKey, request).toList().last()
        return (last as LlmEvent.Failed).failure
    }

    // region 返事の受け取り

    /**
     * 番号：TEST-CONV-16
     * 確かめること：返事の文字を届いた順に渡し、最後に使用量つきで完了を返すこと。
     * 成功の条件：文字 2 つ、完了の順に届き、使用量が 4 種類とも応答の値になる。
     */
    @Test
    fun stream_success_emitsTextThenCompletedWithUsage() = runTest {
        server.enqueue(
            sse(
                """{"type":"message_start","message":{"usage":{"input_tokens":10,""" +
                    """"cache_creation_input_tokens":5,"cache_read_input_tokens":200}}}""",
                """{"type":"content_block_start","index":0,"content_block":{"type":"text"}}""",
                """{"type":"content_block_delta","delta":{"type":"text_delta","text":"やあ。"}}""",
                """{"type":"content_block_delta","delta":{"type":"text_delta","text":"元気？"}}""",
                """{"type":"content_block_stop","index":0}""",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":7}}""",
                """{"type":"message_stop"}"""
            )
        )

        val events = client.stream(apiKey, request).toList()

        assertEquals(
            listOf(
                LlmEvent.TextDelta("やあ。"),
                LlmEvent.TextDelta("元気？"),
                LlmEvent.Completed("end_turn", TokenCounts(10, 7, 5, 200))
            ),
            events
        )
    }

    /**
     * 番号：TEST-CONV-16
     * 確かめること：道具の呼び出しを、分けて届いた入力をつなげて渡すこと。
     * 成功の条件：道具の番号と名前と、つなげた入力が届く。
     */
    @Test
    fun stream_toolUse_emitsToolCallWithJoinedInput() = runTest {
        server.enqueue(
            sse(
                """{"type":"content_block_start","content_block":{"type":"tool_use","id":"toolu_1","name":"end_conversation"}}""",
                """{"type":"content_block_delta","delta":{"type":"input_json_delta","partial_json":"{\"sleep\":"}}""",
                """{"type":"content_block_delta","delta":{"type":"input_json_delta","partial_json":"true}"}}""",
                """{"type":"content_block_stop"}""",
                """{"type":"message_stop"}"""
            )
        )

        val call = client.stream(apiKey, request).toList().first() as LlmEvent.ToolCall

        assertEquals("toolu_1", call.id)
        assertEquals("end_conversation", call.name)
        assertEquals("true", call.input["sleep"]?.jsonPrimitive?.content)
    }

    /**
     * 番号：TEST-CONV-65
     * 確かめること：道具の呼び出しと結果が、同じ番号で対になって送られること。
     * 成功の条件：双子の側に tool_use、ユーザーの側に tool_result が入り、空の文字は送らない。
     */
    @Test
    fun stream_toolResult_isSentWithSameId() = runTest {
        server.enqueue(sse("""{"type":"message_stop"}"""))
        val call = LlmEvent.ToolCall("toolu_1", "end_conversation", JsonObject(emptyMap()))

        client.stream(
            apiKey,
            request.copy(
                messages = listOf(
                    LlmMessage(LlmMessage.Role.USER, "またね"),
                    LlmMessage(LlmMessage.Role.ASSISTANT, "", toolCalls = listOf(call)),
                    LlmMessage(
                        LlmMessage.Role.USER,
                        "",
                        toolResults = listOf(LlmToolResult("toolu_1", "終えた"))
                    )
                )
            )
        ).toList()

        val messages = Json.parseToJsonElement(server.takeRequest().body!!.utf8())
            .jsonObject["messages"]!!.jsonArray
        assertEquals(
            Json.parseToJsonElement(
                """[{"type":"tool_use","id":"toolu_1","name":"end_conversation","input":{}}]"""
            ),
            messages[1].jsonObject["content"]
        )
        assertEquals(
            Json.parseToJsonElement(
                """[{"type":"tool_result","tool_use_id":"toolu_1","content":"終えた"}]"""
            ),
            messages[2].jsonObject["content"]
        )
    }

    /**
     * 番号：TEST-CONV-17
     * 確かめること：送る中身に、キャッシュの印、拡張思考の停止、API キーのヘッダーが入ること。
     * 成功の条件：指示と会話の両方で、印を頼んだものだけに印が付き、thinking が disabled で、x-api-key が渡した値になる。
     */
    @Test
    fun stream_request_hasCacheMarksThinkingOffAndKeyHeader() = runTest {
        server.enqueue(sse("""{"type":"message_stop"}"""))

        client.stream(apiKey, request).toList()

        val recorded = server.takeRequest()
        val body = Json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        val system = body["system"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf(true, true, false), system.map { it["cache_control"] is JsonObject })
        val messages = body["messages"]!!.jsonArray.map {
            it.jsonObject["content"]!!.jsonArray.single().jsonObject
        }
        assertEquals(listOf(false, true), messages.map { it["cache_control"] is JsonObject })
        assertEquals("disabled", body["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(apiKey.value, recorded.headers["x-api-key"])
    }

    // endregion

    // region 失敗の分け方

    /**
     * 番号：TEST-CONV-14
     * 確かめること：API キー、残高、月の上限の失敗を、それぞれの原因に分けること。
     * 成功の条件：401 と 403 は API キー、402 は残高、上限の 429 は月の上限になる。
     */
    @Test
    fun stream_clearCauses_areClassified() = runTest {
        assertEquals(
            FailureCause.API_KEY_REJECTED,
            failureOf(error(401, "authentication_error")).cause
        )
        assertEquals(FailureCause.API_KEY_REJECTED, failureOf(error(403, "permission_error")).cause)
        assertEquals(FailureCause.NO_CREDIT, failureOf(error(402, "billing_error")).cause)
        assertEquals(
            FailureCause.SPEND_LIMIT,
            failureOf(error(429, "rate_limit_error", "enforced_spend_limit_reached")).cause
        )
    }

    /**
     * 番号：TEST-CONV-16
     * 確かめること：混雑、不具合、壊れた応答、つながらないときも、例外を投げず原因つきで失敗を返すこと。
     * 成功の条件：429、529、500 と途中の error は混雑、壊れた本文は壊れた応答、サーバーにつながらないときはネットになる。
     */
    @Test
    fun stream_otherFailures_returnFailedWithoutThrowing() = runTest {
        assertEquals(FailureCause.UNAVAILABLE, failureOf(error(429, "rate_limit_error")).cause)
        assertEquals(FailureCause.UNAVAILABLE, failureOf(error(529, "overloaded_error")).cause)
        assertEquals(FailureCause.UNAVAILABLE, failureOf(error(500, "api_error")).cause)
        assertEquals(
            FailureCause.UNAVAILABLE,
            failureOf(sse("""{"type":"error","error":{"type":"overloaded_error"}}""")).cause
        )
        assertEquals(FailureCause.BROKEN_RESPONSE, failureOf(sse("{not json")).cause)
        assertEquals(
            FailureCause.BROKEN_RESPONSE,
            failureOf(sse("""{"type":"message_start","message":null}""", "[1]")).cause
        )
        assertEquals(
            FailureCause.BROKEN_RESPONSE,
            failureOf(sse("""{"type":"content_block_stop"}""")).cause
        )
        server.close()
        val offline = client.stream(apiKey, request).toList().single() as LlmEvent.Failed
        assertEquals(FailureCause.NO_NETWORK, offline.failure.cause)
    }

    // endregion

    // region API キー

    /**
     * 番号：TEST-CONV-21
     * 確かめること：API キーの確認が、Models API の応答で使えるかどうかを返すこと。
     * 成功の条件：200 なら使える、401 なら API キーの失敗になる。
     */
    @Test
    fun checkApiKey_returnsValidOrCause() = runTest {
        server.enqueue(
            MockResponse.Builder().code(200).body("""{"id":"claude-haiku-5-5"}""").build()
        )
        server.enqueue(error(401, "authentication_error"))

        val valid = client.checkApiKey(apiKey, "claude-haiku-5-5")
        val invalid = client.checkApiKey(apiKey, "claude-haiku-5-5") as ApiKeyCheck.Invalid

        assertEquals(ApiKeyCheck.Valid, valid)
        assertEquals(FailureCause.API_KEY_REJECTED, invalid.failure.cause)
        assertEquals("/v1/models/claude-haiku-5-5", server.takeRequest().url.encodedPath)
    }

    /**
     * 番号：TEST-CONV-21
     * 確かめること：モデル名にパスの区切りが混ざっても、Models API のほかの場所を指さないこと。
     * 成功の条件：`/` を含むモデル名が、1 つの区切りとして符号化されて送られる。
     */
    @Test
    fun checkApiKey_modelWithSlash_isOneEncodedSegment() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())

        client.checkApiKey(apiKey, "../files")

        assertEquals("/v1/models/..%2Ffiles", server.takeRequest().url.encodedPath)
    }

    /**
     * 番号：TEST-CONV-31
     * 確かめること：失敗の説明の文と、API キーを文字にしたものに、API キーが出てこないこと。
     * 成功の条件：401 の失敗の説明と ApiKey の文字に、API キーの値が含まれない。
     */
    @Test
    fun failureDetailAndKeyText_doNotContainApiKey() = runTest {
        val failure = failureOf(error(401, "authentication_error"))

        assertFalse(failure.detail.contains(apiKey.value))
        assertFalse(apiKey.toString().contains(apiKey.value))
    }

    /**
     * 番号：TEST-CONV-31
     * 確かめること：ヘッダーに使えない文字（改行）を含む API キーでも、例外を投げず、失敗の文に API キーが出ないこと。
     * 成功の条件：返事と API キーの確認の両方が API キーの失敗を返し、説明に API キーの値が含まれない。
     */
    @Test
    fun badKeyCharacters_returnFailureWithoutKey() = runTest {
        val pasted = ApiKey("sk-ant-test-SECRET\n")

        val streamed = client.stream(pasted, request).toList().single() as LlmEvent.Failed
        val checked = client.checkApiKey(pasted, "claude-haiku-5-5") as ApiKeyCheck.Invalid

        listOf(streamed.failure, checked.failure).forEach {
            assertEquals(FailureCause.API_KEY_REJECTED, it.cause)
            assertFalse(it.detail.contains("SECRET"))
        }
    }

    // endregion
}
