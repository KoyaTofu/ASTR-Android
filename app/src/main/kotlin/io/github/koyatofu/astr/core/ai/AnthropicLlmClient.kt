package io.github.koyatofu.astr.core.ai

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
import kotlinx.serialization.json.long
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
        val call = http.newCall(
            Request.Builder()
                .url(baseUrl.resolve("v1/messages")!!)
                .headers(apiKey)
                .post(requestJson(request).toString().toRequestBody(JSON))
                .build()
        )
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
                }
                if (!call.isCanceled()) trySendBlocking(last)
                close()
            }
        })
        awaitClose { call.cancel() }
    }

    override suspend fun checkApiKey(apiKey: ApiKey, model: String): ApiKeyCheck {
        val call = http.newCall(
            Request.Builder().url(baseUrl.resolve("v1/models/$model")!!).headers(apiKey).build()
        )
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

    private fun Request.Builder.headers(apiKey: ApiKey) = header("x-api-key", apiKey.value)
        .header("anthropic-version", API_VERSION)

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
                                put("cache_control", buildJsonObject { put("type", "ephemeral") })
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
                            put("content", message.text)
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

    /** ストリームのイベントを順に読み、文字と道具の呼び出しと使用量を集める。 */
    private class StreamReader(private val emit: (LlmEvent) -> Unit) {
        private var tokens = TokenCounts()
        private var stopReason: String? = null
        private var toolName: String? = null
        private val toolInput = StringBuilder()

        /** 最後のもの（完了か失敗）なら返す。続くなら null。 */
        fun read(event: JsonObject): LlmEvent? {
            when (event.string("type")) {
                "message_start" -> {
                    val usage = event["message"]?.jsonObject?.get("usage")?.jsonObject
                    tokens = tokens.copy(
                        input = usage.long("input_tokens"),
                        cacheWrite = usage.long("cache_creation_input_tokens"),
                        cacheRead = usage.long("cache_read_input_tokens")
                    )
                }

                "content_block_start" -> {
                    val block = event["content_block"]?.jsonObject
                    if (block?.string("type") == "tool_use") {
                        toolName = block.string("name")
                        toolInput.clear()
                    }
                }

                "content_block_delta" -> {
                    val delta = event["delta"]?.jsonObject
                    when (delta?.string("type")) {
                        "text_delta" -> emit(LlmEvent.TextDelta(delta.string("text").orEmpty()))
                        "input_json_delta" -> toolInput.append(delta.string("partial_json"))
                    }
                }

                "content_block_stop" -> toolName?.let { name ->
                    val input = runCatching {
                        Json.parseToJsonElement(toolInput.ifEmpty { "{}" }.toString()).jsonObject
                    }.getOrNull() ?: return LlmEvent.Failed(AnthropicFailures.broken("bad tool"))
                    emit(LlmEvent.ToolCall(name, input))
                    toolName = null
                }

                "message_delta" -> {
                    stopReason = event["delta"]?.jsonObject?.string("stop_reason") ?: stopReason
                    val usage = event["usage"]?.jsonObject
                    tokens = tokens.copy(output = usage.long("output_tokens"))
                }

                "message_stop" -> return LlmEvent.Completed(stopReason, tokens)

                "error" -> return LlmEvent.Failed(AnthropicFailures.fromStreamError(event))
            }
            return null
        }

        private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)
            ?.takeIf { it.isString }?.content

        private fun JsonObject?.long(key: String) = (this?.get(key) as? JsonPrimitive)?.long ?: 0L
    }

    private companion object {
        const val API_VERSION = "2026-10-21"
        val JSON = "application/json".toMediaType()
    }
}
