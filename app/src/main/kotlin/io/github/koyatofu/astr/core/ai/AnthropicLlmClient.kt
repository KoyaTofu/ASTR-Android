package io.github.koyatofu.astr.core.ai

import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.usage.TokenCounts
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Anthropic の Messages API を HTTP で直接呼ぶ。 */
class AnthropicLlmClient @Inject constructor(
    private val http: OkHttpClient,
    @AnthropicBaseUrl private val baseUrl: HttpUrl
) : LlmClient {

    override fun stream(apiKey: ApiKey, request: LlmRequest): Flow<LlmEvent> = callbackFlow {
        val call = newCall(apiKey) {
            url(baseUrl.resolve("v1/messages")!!)
                .post(requestJson(request).toString().toRequestBody(JSON))
        }
        if (call == null) {
            send(LlmEvent.Failed(BAD_KEY))
            close()
            awaitClose()
            return@callbackFlow
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) {
                    trySendBlocking(
                        LlmEvent.Failed(AnthropicFailures.fromIo(e))
                    )
                }
                close()
            }

            override fun onResponse(call: Call, response: Response) {
                val last = try {
                    response.use { readResponse(it) { event -> trySendBlocking(event) } }
                } catch (e: IOException) {
                    LlmEvent.Failed(AnthropicFailures.fromIo(e))
                } catch (e: RuntimeException) {
                    LlmEvent.Failed(AnthropicFailures.broken(e::class.simpleName ?: "error"))
                }
                if (!call.isCanceled()) trySendBlocking(last)
                close()
            }
        })
        awaitClose { call.cancel() }
    }

    override suspend fun checkApiKey(apiKey: ApiKey, model: String): ApiKeyCheck {
        // モデル名は設定の値で、将来は外から取ってくることもある。
        // パスの区切りなどが混ざってもほかの場所を指さないよう、1 つの区切りとして入れる。
        val url = baseUrl.newBuilder().addPathSegments("v1/models").addPathSegment(model).build()
        val call = newCall(apiKey) { url(url) }
            ?: return ApiKeyCheck.Invalid(BAD_KEY)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resume(ApiKeyCheck.Invalid(AnthropicFailures.fromIo(e)))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            if (it.isSuccessful) {
                                ApiKeyCheck.Valid
                            } else {
                                ApiKeyCheck.Invalid(
                                    AnthropicFailures.fromStatus(it.code, it.body.string())
                                )
                            }
                        }
                    } catch (e: IOException) {
                        ApiKeyCheck.Invalid(AnthropicFailures.fromIo(e))
                    } catch (e: RuntimeException) {
                        ApiKeyCheck.Invalid(
                            AnthropicFailures.broken(e::class.simpleName ?: "error")
                        )
                    }
                    cont.resume(result)
                }
            })
        }
    }

    /** 応答を読み、途中のものは [emit] に渡し、最後のもの（完了か失敗）を返す。 */
    private fun readResponse(response: Response, emit: (LlmEvent) -> Unit): LlmEvent {
        if (!response.isSuccessful) {
            return LlmEvent.Failed(
                AnthropicFailures.fromStatus(response.code, response.body.string())
            )
        }
        val reader = StreamReader(emit)
        val source = response.body.source()
        val data = StringBuilder()
        while (true) {
            val line = source.readUtf8Line() ?: break
            when {
                line.startsWith("data:") -> data.append(line.removePrefix("data:").trim())

                line.isEmpty() && data.isNotEmpty() -> {
                    val event = runCatching { Json.parseToJsonElement(data.toString()).jsonObject }
                        .getOrNull() ?: return LlmEvent.Failed(AnthropicFailures.broken("bad json"))
                    data.clear()
                    reader.read(event)?.let { return it }
                }
            }
        }
        return LlmEvent.Failed(AnthropicFailures.broken("stream ended early"))
    }

    /**
     * API キーのヘッダーを付けて呼び出しを作る。
     * 貼り付けた API キーにヘッダーに使えない文字（改行など）があると、OkHttp は API キーを
     * 含む文で例外を投げる。その例外は捨て、null を返す。
     */
    private fun newCall(apiKey: ApiKey, configure: Request.Builder.() -> Request.Builder): Call? =
        try {
            http.newCall(
                Request.Builder()
                    .header("x-api-key", apiKey.value)
                    .header("anthropic-version", API_VERSION)
                    .configure()
                    .build()
            )
        } catch (_: IllegalArgumentException) {
            null
        }

    /** 指示、会話、道具を Messages API の形にする。拡張思考は切り、返事の速さを優先する。 */
    private fun requestJson(request: LlmRequest): JsonObject = buildJsonObject {
        put("model", request.model)
        put("max_tokens", request.maxTokens)
        put("stream", true)
        put("thinking", buildJsonObject { put("type", "disabled") })
        put(
            "system",
            buildJsonArray {
                request.system.forEach { block ->
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", block.text)
                            if (block.cached) {
                                put("cache_control", EPHEMERAL)
                            }
                        }
                    )
                }
            }
        )
        put(
            "messages",
            buildJsonArray {
                request.messages.forEach { message ->
                    add(
                        buildJsonObject {
                            put("role", message.role.name.lowercase())
                            put(
                                "content",
                                contentJson(message)
                            )
                        }
                    )
                }
            }
        )
        if (request.tools.isNotEmpty()) {
            put(
                "tools",
                buildJsonArray {
                    request.tools.forEach { tool ->
                        add(
                            buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("input_schema", tool.inputSchema)
                            }
                        )
                    }
                }
            )
        }
    }

    /** 会話の 1 件の中身。道具の結果は、文字より先に置く決まり。 */
    private fun contentJson(message: LlmMessage) = buildJsonArray {
        message.toolResults.forEach { result ->
            add(
                buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", result.callId)
                    put("content", result.text)
                }
            )
        }
        if (message.text.isNotBlank()) {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", message.text)
                    if (message.cached) put("cache_control", EPHEMERAL)
                }
            )
        }
        message.toolCalls.forEach { call ->
            add(
                buildJsonObject {
                    put("type", "tool_use")
                    put("id", call.id)
                    put("name", call.name)
                    put("input", call.input)
                }
            )
        }
    }

    /** ストリームのイベントを順に読み、文字と道具の呼び出しと使用量を集める。 */
    private class StreamReader(private val emit: (LlmEvent) -> Unit) {
        private var tokens = TokenCounts()
        private var stopReason: String? = null
        private var toolId = ""
        private var toolName: String? = null
        private val toolInput = StringBuilder()

        /** 最後のもの（完了か失敗）なら返す。続くなら null。 */
        fun read(event: JsonObject): LlmEvent? {
            when (event.string("type")) {
                "message_start" -> {
                    val usage = (event["message"] as? JsonObject)?.get("usage") as? JsonObject
                    tokens = tokens.copy(
                        input = usage.long("input_tokens"),
                        cacheWrite = usage.long("cache_creation_input_tokens"),
                        cacheRead = usage.long("cache_read_input_tokens")
                    )
                }

                "content_block_start" -> {
                    val block = event["content_block"] as? JsonObject
                    if (block?.string("type") == "tool_use") {
                        toolId = block.string("id").orEmpty()
                        toolName = block.string("name")
                        toolInput.clear()
                    }
                }

                "content_block_delta" -> {
                    val delta = event["delta"] as? JsonObject
                    when (delta?.string("type")) {
                        "text_delta" -> emit(LlmEvent.TextDelta(delta.string("text").orEmpty()))
                        "input_json_delta" -> toolInput.append(delta.string("partial_json"))
                    }
                }

                "content_block_stop" -> toolName?.let { name ->
                    val input = runCatching {
                        Json.parseToJsonElement(toolInput.ifEmpty { "{}" }.toString()).jsonObject
                    }.getOrNull() ?: return LlmEvent.Failed(AnthropicFailures.broken("bad tool"))
                    emit(LlmEvent.ToolCall(toolId, name, input))
                    toolName = null
                }

                "message_delta" -> {
                    stopReason =
                        (event["delta"] as? JsonObject)?.string("stop_reason") ?: stopReason
                    val usage = event["usage"] as? JsonObject
                    tokens = tokens.copy(output = usage.long("output_tokens"))
                }

                "message_stop" -> return LlmEvent.Completed(stopReason, tokens)

                "error" -> return LlmEvent.Failed(AnthropicFailures.fromStreamError(event))
            }
            return null
        }

        private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)
            ?.takeIf { it.isString }?.content

        private fun JsonObject?.long(key: String) =
            (this?.get(key) as? JsonPrimitive)?.longOrNull ?: 0L
    }

    private companion object {
        const val API_VERSION = "2026-10-21"
        val EPHEMERAL = buildJsonObject { put("type", "ephemeral") }
        val BAD_KEY = LlmFailure(FailureCause.API_KEY_REJECTED, "api key has invalid characters")
        val JSON = "application/json".toMediaType()
    }
}
