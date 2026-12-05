package mihon.translate

import android.graphics.Bitmap
import android.util.Base64
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

@Serializable
data class VisionBubbleItem(
    @SerialName("box_2d") val box2d: List<Int>,
    val text: String,
)

@Serializable
data class TextBatchItem(
    val id: Int,
    val text: String,
)

object LlmResponseParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun stripCodeFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        if (firstNewline == -1) return trimmed.removePrefix("```").removeSuffix("```").trim()
        val withoutStart = trimmed.substring(firstNewline + 1)
        val lastFence = withoutStart.lastIndexOf("```")
        return if (lastFence >= 0) {
            withoutStart.substring(0, lastFence).trim()
        } else {
            withoutStart.trim()
        }
    }

    fun parseVisionBubbles(
        rawResponse: String,
        imageWidth: Int,
        imageHeight: Int,
    ): List<TranslatedCluster> {
        val cleaned = stripCodeFence(rawResponse)
        val arrayElement = when (val parsed = json.parseToJsonElement(cleaned)) {
            is JsonArray -> parsed
            is JsonObject -> parsed["bubbles"]?.jsonArray
                ?: parsed["items"]?.jsonArray
                ?: parsed["translations"]?.jsonArray
                ?: return emptyList()
            else -> return emptyList()
        }

        val items = json.decodeFromJsonElement(
            kotlinx.serialization.builtins.ListSerializer(VisionBubbleItem.serializer()),
            arrayElement,
        )

        return items.mapNotNull { item ->
            if (item.box2d.size < 4 || item.text.isBlank()) return@mapNotNull null
            val yMin = (item.box2d[0].coerceIn(0, 1000) * imageHeight / 1000f).roundToInt()
            val xMin = (item.box2d[1].coerceIn(0, 1000) * imageWidth / 1000f).roundToInt()
            val yMax = (item.box2d[2].coerceIn(0, 1000) * imageHeight / 1000f).roundToInt()
            val xMax = (item.box2d[3].coerceIn(0, 1000) * imageWidth / 1000f).roundToInt()
            if (xMax <= xMin + 4 || yMax <= yMin + 4) return@mapNotNull null
            TranslatedCluster(
                box = OcrBox(xMin, yMin, xMax, yMax, item.text.trim()),
                translatedText = item.text.trim(),
            )
        }
    }

    fun parseTextBatch(rawResponse: String): Map<Int, String> {
        val cleaned = stripCodeFence(rawResponse)
        val arrayElement = when (val parsed = json.parseToJsonElement(cleaned)) {
            is JsonArray -> parsed
            is JsonObject -> parsed["items"]?.jsonArray
                ?: parsed["translations"]?.jsonArray
                ?: return emptyMap()
            else -> return emptyMap()
        }
        val items = json.decodeFromJsonElement(
            kotlinx.serialization.builtins.ListSerializer(TextBatchItem.serializer()),
            arrayElement,
        )
        return items.associate { it.id to it.text.trim() }
    }
}

@Inject
@SingleIn(AppScope::class)
class LlmTranslationClient(
    networkHelper: NetworkHelper,
    private val preferences: TranslatePreferences,
) {
    private val client = networkHelper.client.newBuilder()
        .readTimeout(75, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun translateTextBatch(
        clusters: List<OcrBox>,
        sourceLang: TranslateSourceLanguage,
        targetLanguageName: String,
    ): List<TranslatedCluster> = withContext(Dispatchers.IO) {
        if (clusters.isEmpty()) return@withContext emptyList()

        val payloadItems = buildJsonArray {
            clusters.forEachIndexed { idx, box ->
                add(
                    buildJsonObject {
                        put("id", idx)
                        put("text", box.text)
                    },
                )
            }
        }
        val systemInstruction = buildToneInstruction(sourceLang.displayName, targetLanguageName)
        val userPrompt =
            """
            $systemInstruction

            Translate each dialogue bubble below in sequence using full page context so pronouns, tone, and conversation flow naturally.
            Return ONLY a JSON array of objects with schema [{"id": <int>, "text": "<translated text>"}].

            Input:
            $payloadItems
            """.trimIndent()

        val rawContent = requestTextCompletion(userPrompt)
        val mapped = LlmResponseParser.parseTextBatch(rawContent)
        clusters.mapIndexedNotNull { idx, box ->
            val translated = mapped[idx]?.trim().orEmpty()
            if (translated.isEmpty()) null else TranslatedCluster(box, translated)
        }
    }

    suspend fun translatePageWithVision(
        bitmap: Bitmap,
        sourceLang: TranslateSourceLanguage,
        targetLanguageName: String,
    ): List<TranslatedCluster> = withContext(Dispatchers.IO) {
        val jpegBase64 = encodeResizedJpegBase64(bitmap)
        val toneInstruction = buildToneInstruction(sourceLang.displayName, targetLanguageName)
        val prompt =
            """
            $toneInstruction

            Read all manga speech bubbles, narration boxes, and meaningful text in this page (source language: ${sourceLang.displayName}) in natural manga reading order, and translate them into $targetLanguageName.
            Skip small background sound-effect scribbles unless they are meaningful narration.
            Return ONLY a JSON array of objects using normalized 0..1000 coordinates [ymin, xmin, ymax, xmax] tightly covering each bubble's interior text area:
            [{"box_2d": [ymin, xmin, ymax, xmax], "text": "<natural translation>"}]
            If there is no readable dialogue, return [].
            """.trimIndent()

        val rawContent = requestVisionCompletion(prompt, jpegBase64)
        LlmResponseParser.parseVisionBubbles(rawContent, bitmap.width, bitmap.height)
    }

    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val model = preferences.llmModel.get().trim()
            val baseUrl = preferences.llmBaseUrl.get().trim()
            require(baseUrl.isNotBlank()) { "Base URL is empty" }
            require(model.isNotBlank()) { "Model name is empty" }
            val reply = requestTextCompletion("Reply with exactly: OK").trim()
            reply.ifEmpty { "OK" }
        }
    }

    private fun buildToneInstruction(sourceName: String, targetName: String): String {
        val custom = preferences.customPrompt.get().trim()
        return when (preferences.translationTone.get()) {
            TranslationTone.NATURAL ->
                "You are an expert manga/comic translator from $sourceName to $targetName. " +
                    "Use natural, expressive, idiomatic everyday $targetName dialogue that matches " +
                    "manga characters' tone and relationships. Never translate stiffly word-for-word. " +
                    "Keep lines concise to fit inside speech bubbles."
            TranslationTone.FORMAL ->
                "You are an expert manga translator from $sourceName to $targetName. " +
                    "Use clear, polished, standard $targetName suitable for narration and formal speech. " +
                    "Keep lines concise to fit inside speech bubbles."
            TranslationTone.CUSTOM ->
                custom.ifBlank {
                    "Translate naturally from $sourceName to $targetName for manga speech bubbles."
                }
        }
    }

    private fun requestTextCompletion(prompt: String): String {
        return when (preferences.llmProvider.get()) {
            LlmProviderType.OPENAI_COMPATIBLE -> callOpenAiCompatible(
                userContent = JsonPrimitive(prompt),
            )
            LlmProviderType.GEMINI_NATIVE -> callGeminiNative(
                parts = buildJsonArray {
                    add(buildJsonObject { put("text", prompt) })
                },
            )
        }
    }

    private fun requestVisionCompletion(prompt: String, jpegBase64: String): String {
        return when (preferences.llmProvider.get()) {
            LlmProviderType.OPENAI_COMPATIBLE -> {
                val contentArray = buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", prompt)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("type", "image_url")
                            put(
                                "image_url",
                                buildJsonObject {
                                    put("url", "data:image/jpeg;base64,$jpegBase64")
                                },
                            )
                        },
                    )
                }
                callOpenAiCompatible(userContent = contentArray)
            }
            LlmProviderType.GEMINI_NATIVE -> callGeminiNative(
                parts = buildJsonArray {
                    add(buildJsonObject { put("text", prompt) })
                    add(
                        buildJsonObject {
                            put(
                                "inlineData",
                                buildJsonObject {
                                    put("mimeType", "image/jpeg")
                                    put("data", jpegBase64)
                                },
                            )
                        },
                    )
                },
            )
        }
    }

    private fun callOpenAiCompatible(userContent: kotlinx.serialization.json.JsonElement): String {
        val baseUrl = preferences.llmBaseUrl.get().trim().trimEnd('/')
        val apiKey = preferences.llmApiKey.get().trim()
        val model = preferences.llmModel.get().trim()
        require(baseUrl.isNotBlank() && model.isNotBlank()) { "LLM base URL or model is blank" }

        val bodyJson = buildJsonObject {
            put("model", model)
            put("temperature", 0.3)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", userContent)
                        },
                    )
                },
            )
        }.toString()

        val requestBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
        if (apiKey.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $apiKey")
        }

        val responseText = executeRequest(requestBuilder.build())
        val root = json.parseToJsonElement(responseText).jsonObject
        val choices = root["choices"]?.jsonArray
            ?: error("Missing 'choices' in LLM response: ${responseText.take(300)}")
        val firstMessage = choices.firstOrNull()?.jsonObject?.get("message")?.jsonObject
            ?: error("Empty 'choices' in LLM response")
        val contentEl = firstMessage["content"]
            ?: error("Missing message content in LLM response")

        return when (contentEl) {
            is JsonPrimitive -> contentEl.content
            is JsonArray -> contentEl.mapNotNull { part ->
                part.jsonObject["text"]?.jsonPrimitive?.content
            }.joinToString("\n")
            else -> contentEl.toString()
        }
    }

    private fun callGeminiNative(parts: JsonArray): String {
        val baseUrl = preferences.llmBaseUrl.get().trim().trimEnd('/')
        val apiKey = preferences.llmApiKey.get().trim()
        val model = preferences.llmModel.get().trim()
        require(baseUrl.isNotBlank() && model.isNotBlank()) { "Gemini base URL or model is blank" }
        require(apiKey.isNotBlank()) { "Gemini API key is required" }

        val normalizedModel = model.removePrefix("models/")
        val url = "$baseUrl/models/$normalizedModel:generateContent?key=$apiKey"
        val bodyJson = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("parts", parts)
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", 0.3)
                    put("responseMimeType", "application/json")
                },
            )
        }.toString()

        val request = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val responseText = executeRequest(request)
        val root = json.parseToJsonElement(responseText).jsonObject
        val candidates = root["candidates"]?.jsonArray
            ?: error("Missing 'candidates' in Gemini response: ${responseText.take(300)}")
        val partArray = candidates.firstOrNull()
            ?.jsonObject?.get("content")
            ?.jsonObject?.get("parts")
            ?.jsonArray
            ?: error("Empty Gemini candidates")
        return partArray.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("\n")
    }

    private fun executeRequest(request: Request): String {
        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                error("HTTP ${response.code}: ${body.take(400)}")
            }
            return body
        }
    }

    private fun encodeResizedJpegBase64(bitmap: Bitmap): String {
        val maxSide = max(bitmap.width, bitmap.height)
        val scaled = if (maxSide > MAX_VISION_DIMENSION) {
            val ratio = MAX_VISION_DIMENSION.toFloat() / maxSide
            val w = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
            val h = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } else {
            bitmap
        }

        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            if (scaled !== bitmap) {
                scaled.recycle()
            }
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_VISION_DIMENSION = 1600
    }
}
