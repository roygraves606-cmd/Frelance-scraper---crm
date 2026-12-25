package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.Lead
import com.example.data.LeadDraft
import com.example.data.LeadStatus
import com.example.data.ScrapedPlace
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.min

private const val TAG = "GeminiCrmService"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
internal const val PITCH_PRIMARY_MODEL = "gemma-4-e4b-it"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

enum class OutreachChannel(val label: String) {
    EMAIL("Cold Email"),
    SMS("SMS / WhatsApp"),
    CALL_SCRIPT("Phone Script"),
}

class GeminiCrmService {

    private val cardScanSchema = Schema.obj(
        properties = mapOf(
            "name" to Schema.string(description = "Business or company name"),
            "phone" to Schema.string(description = "Phone number"),
            "address" to Schema.string(description = "Street, city, or full address"),
            "contact" to Schema.string(description = "Contact person full name and role"),
            "email" to Schema.string(description = "Email address"),
            "service" to Schema.string(description = "What the business does or service opportunity"),
            "website" to Schema.string(description = "Website URL if visible"),
            "notes" to Schema.string(description = "Opening hours, tagline, or other useful details"),
        ),
        optionalProperties = listOf("phone", "address", "contact", "email", "service", "website", "notes"),
    )

    private val gmapPlacesSchema = Schema.obj(
        properties = mapOf(
            "places" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "name" to Schema.string(description = "Business name"),
                        "category" to Schema.string(description = "Business category or type"),
                        "phone" to Schema.string(description = "Phone number if present"),
                        "address" to Schema.string(description = "Street address or neighborhood"),
                        "website" to Schema.string(description = "Website URL if present"),
                        "rating" to Schema.string(description = "Star rating and review count if present"),
                    ),
                    optionalProperties = listOf("category", "phone", "address", "website", "rating"),
                ),
                description = "List of businesses extracted from the Google Maps page text",
            )
        )
    )

    private fun textGenerationConfig(level: ThinkingLevel, maxTokens: Int = 2048) = generationConfig {
        maxOutputTokens = maxTokens
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun jsonGenerationConfig(
        schema: Schema,
        level: ThinkingLevel,
        maxTokens: Int = 4096,
    ) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = schema
        maxOutputTokens = maxTokens
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryPitchModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PITCH_PRIMARY_MODEL,
            generationConfig = generationConfig {
                maxOutputTokens = 2048
            },
        )
    }

    private val primaryTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = textGenerationConfig(ThinkingLevel.LOW, maxTokens = 2048),
        )
    }

    private val fallbackTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = textGenerationConfig(ThinkingLevel.MINIMAL, maxTokens = 2048),
        )
    }

    private val primaryCardModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = jsonGenerationConfig(cardScanSchema, ThinkingLevel.LOW, maxTokens = 4096),
        )
    }

    private val fallbackCardModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = jsonGenerationConfig(cardScanSchema, ThinkingLevel.MINIMAL, maxTokens = 4096),
        )
    }

    private val primaryPlacesModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = jsonGenerationConfig(gmapPlacesSchema, ThinkingLevel.LOW, maxTokens = 8192),
        )
    }

    private val fallbackPlacesModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = jsonGenerationConfig(gmapPlacesSchema, ThinkingLevel.MINIMAL, maxTokens = 8192),
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private fun isModelUnavailableFailure(e: Exception): Boolean {
        if (e !is ServerException) return false
        val message = e.message.orEmpty().lowercase()
        if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
            return false
        }
        return Regex("\\b404\\b").containsMatchIn(message) ||
            "not found" in message ||
            "not supported" in message
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryModelName: String = PRIMARY_MODEL,
        allowModelUnavailableFallback: Boolean = false,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model ($primaryModelName) timed out; falling back to $FALLBACK_MODEL", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val shouldFallback = isTransientAiFailure(e) ||
                (allowModelUnavailableFallback && isModelUnavailableFailure(e))
            if (!shouldFallback) {
                throw e
            }
            Log.w(TAG, "Primary model ($primaryModelName) hit fallback-eligible error; falling back to $FALLBACK_MODEL", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun scanBusinessCard(bitmap: Bitmap): Result<LeadDraft> {
        return try {
            val scaled = scaleBitmapSafely(bitmap, maxDim = 1440)
            val prompt: Content = content {
                image(scaled)
                text(
                    "Extract business contact details from this image (a business card, storefront sign, flyer, or brochure). " +
                        "Return exact visible strings. Use empty string for any field not clearly visible. Do not guess."
                )
            }

            val jsonText = runWithFallback(primaryCardModel, fallbackCardModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }

            if (jsonText.isBlank()) {
                return Result.failure(IllegalStateException("Gemini returned an empty response for this image."))
            }

            val json = JSONObject(jsonText)
            val name = json.optString("name", "").trim()
            val draft = LeadDraft(
                name = name,
                phone = json.optString("phone", "").trim(),
                address = json.optString("address", "").trim(),
                contact = json.optString("contact", "").trim(),
                email = json.optString("email", "").trim(),
                serviceOffered = json.optString("service", "").trim(),
                website = json.optString("website", "").trim(),
                notes = json.optString("notes", "").trim(),
                status = LeadStatus.NEW,
                source = "ai_scan",
            )
            Result.success(draft)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Business card scan timed out", e)
            Result.failure(Exception("AI card scan timed out. Please try a clearer photo or retry."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Business card scan failed", e)
            Result.failure(e)
        }
    }

    suspend fun parseGMapPageText(rawText: String, queryHint: String): Result<List<ScrapedPlace>> {
        return try {
            val trimmed = rawText.trim().take(16_000)
            if (trimmed.isBlank()) {
                return Result.failure(IllegalArgumentException("No visible Google Maps text was captured."))
            }
            val prompt = buildString {
                appendLine("Extract real local business listings from the following Google Maps page text.")
                if (queryHint.isNotBlank()) {
                    appendLine("Search query context: $queryHint")
                }
                appendLine("Only include actual businesses with real names visible in the text. Do not invent or fabricate entries.")
                appendLine("Ignore Google navigation buttons, map controls, filters, and cookie banners.")
                appendLine()
                appendLine("--- GOOGLE MAPS PAGE TEXT ---")
                appendLine(trimmed)
            }

            val jsonText = runWithFallback(primaryPlacesModel, fallbackPlacesModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }

            if (jsonText.isBlank()) {
                return Result.failure(IllegalStateException("Gemini returned no structured places."))
            }

            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("places") ?: return Result.success(emptyList())
            val results = mutableListOf<ScrapedPlace>()
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                if (name.isBlank()) continue
                val key = name.lowercase()
                if (!seen.add(key)) continue
                results.add(
                    ScrapedPlace(
                        uid = "ai_${i}_${name.hashCode()}",
                        name = name,
                        category = obj.optString("category", "").trim(),
                        phone = obj.optString("phone", "").trim(),
                        address = obj.optString("address", "").trim(),
                        website = obj.optString("website", "").trim(),
                        rating = obj.optString("rating", "").trim(),
                        selected = true,
                    )
                )
            }
            Result.success(results)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "GMap text AI parse timed out", e)
            Result.failure(Exception("AI extraction timed out. Try zooming into fewer businesses."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "GMap text AI parse failed", e)
            Result.failure(e)
        }
    }

    fun generateOutreachPitchStream(
        lead: Lead,
        channel: OutreachChannel,
        freelancerSpecialty: String,
    ): Flow<String> = flow {
        val specialty = freelancerSpecialty.trim().ifBlank { "freelance digital & creative services" }
        val prompt = buildString {
            appendLine("You are a sharp, friendly freelance business consultant writing a short, high-converting outreach message.")
            appendLine("Channel: ${channel.label}")
            appendLine("My freelance specialty: $specialty")
            appendLine("Business name: ${lead.name}")
            if (lead.contact.isNotBlank()) appendLine("Contact person: ${lead.contact}")
            if (lead.serviceOffered.isNotBlank()) appendLine("Service / gig to pitch: ${lead.serviceOffered}")
            if (lead.address.isNotBlank()) appendLine("Location: ${lead.address}")
            if (lead.rating.isNotBlank()) appendLine("Google Maps rating: ${lead.rating}")
            if (lead.website.isNotBlank()) appendLine("Website: ${lead.website}")
            if (lead.notes.isNotBlank()) appendLine("Notes: ${lead.notes}")
            appendLine()
            when (channel) {
                OutreachChannel.EMAIL -> appendLine(
                    "Write a concise cold email with a clear Subject line, warm personalized opening, 1 concrete value proposition, and a low-friction CTA. Keep it under 130 words."
                )
                OutreachChannel.SMS -> appendLine(
                    "Write a brief, natural SMS / WhatsApp opener (2-3 sentences max) that feels personal and ends with an easy yes/no question."
                )
                OutreachChannel.CALL_SCRIPT -> appendLine(
                    "Write a 30-second phone call script with: (1) Friendly opener, (2) Quick reason for calling / value hook, (3) Soft question to book a chat."
                )
            }
            appendLine("Output plain text only without markdown asterisks.")
        }

        val accumulated = StringBuilder()
        runWithFallback(
            primary = primaryPitchModel,
            fallback = fallbackTextModel,
            primaryModelName = PITCH_PRIMARY_MODEL,
            allowModelUnavailableFallback = true,
        ) { model ->
            accumulated.clear()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emit(accumulated.toString())
                }
            }
        }
        if (accumulated.isBlank()) {
            throw IllegalStateException("Gemma 4 4B returned an empty outreach draft.")
        }
    }

    fun analyzePipelineStream(leads: List<Lead>, todayIso: String): Flow<String> = flow {
        val summaryLines = leads.take(40).joinToString("\n") { lead ->
            "- ${lead.name} | status=${lead.statusEnum.label} | followup=${lead.followup.ifBlank { "none" }} | service=${lead.serviceOffered.ifBlank { "unspecified" }} | notes=${lead.notes.take(120)}"
        }
        val prompt = buildString {
            appendLine("You are a pragmatic freelance sales coach reviewing my personal CRM pipeline (today is $todayIso).")
            appendLine("Total leads: ${leads.size}")
            appendLine("Leads snapshot:")
            appendLine(summaryLines)
            appendLine()
            appendLine("Give me a crisp, actionable daily plan with:")
            appendLine("1. Top 3 priority follow-ups right now (call out overdue or hot leads by name).")
            appendLine("2. Conversion bottleneck observation (e.g. too many unapproached or stalled leads).")
            appendLine("3. One quick script/angle to re-engage 'Not responding' leads.")
            appendLine("Keep it concise, practical, and plain text (under 220 words).")
        }

        val accumulated = StringBuilder()
        runWithFallback(primaryTextModel, fallbackTextModel) { model ->
            accumulated.clear()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emit(accumulated.toString())
                }
            }
        }
        if (accumulated.isBlank()) {
            throw IllegalStateException("Gemini returned an empty coaching plan.")
        }
    }

    private fun scaleBitmapSafely(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = min(1f, maxDim.toFloat() / largest.toFloat())
        val targetW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}
