package com.example.ocr

import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import com.example.data.LeadDraft
import com.example.data.LeadStatus
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlin.math.min

private const val TAG = "MlKitCardScanner"

private val EMAIL_REGEX = Regex("[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}")
private val PHONE_REGEX = Regex("(?:\\+?\\d{1,3}[\\s.\\-]?)?(?:\\(?\\d{2,4}\\)?[\\s.\\-]?)?\\d{3,4}[\\s.\\-]?\\d{3,4}")
private val WEBSITE_REGEX = Regex("(?:https?://|www\\.)[a-zA-Z0-9\\-]+(?:\\.[a-zA-Z0-9\\-]+)+(?:/[^\\s]*)?", RegexOption.IGNORE_CASE)
private val BARE_DOMAIN_REGEX = Regex("\\b[a-zA-Z0-9\\-]+\\.(?:com|net|org|io|co|biz|shop|store|studio|design|info|uk|ca|au|in|us|de|fr)\\b(?:/[^\\s]*)?", RegexOption.IGNORE_CASE)

private val STREET_KEYWORDS = listOf(
    "st", "st.", "street", "ave", "ave.", "avenue", "rd", "rd.", "road",
    "blvd", "blvd.", "boulevard", "dr", "dr.", "drive", "ln", "ln.", "lane",
    "way", "suite", "ste", "ste.", "floor", "fl", "plaza", "pkwy", "parkway",
    "hwy", "highway", "unit", "apt", "box", "district", "sector", "marg", "nagar",
)

private val ROLE_KEYWORDS = listOf(
    "ceo", "cto", "cfo", "owner", "founder", "co-founder", "manager",
    "director", "president", "partner", "designer", "developer", "architect",
    "consultant", "chef", "dentist", "doctor", "dr.", "attorney", "realtor",
    "agent", "stylist", "photographer", "head of", "sales", "marketing",
)

private val BUSINESS_HINT_KEYWORDS = listOf(
    "bakery", "cafe", "coffee", "restaurant", "bistro", "kitchen", "salon",
    "spa", "dental", "clinic", "hospital", "studio", "agency", "llc", "inc",
    "ltd", "corp", "co.", "group", "solutions", "services", "repair", "auto",
    "gym", "fitness", "hotel", "inn", "florist", "mart", "store", "shop",
    "plumbing", "electric", "roofing", "law", "consulting", "realty", "media",
)

private val TITLE_LINE_NOISE = Regex("^(?:tel|phone|ph|mob|mobile|cell|call|fax|email|e-mail|mail|web|website|addr|address)\\s*[:.\\-]?\\s*", RegexOption.IGNORE_CASE)

data class OcrScanResult(
    val draft: LeadDraft,
    val rawText: String,
)

class MlKitCardScanner {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun scanBusinessCard(bitmap: Bitmap): Result<OcrScanResult> {
        return try {
            val prepared = prepareBitmap(bitmap)
            val inputImage = InputImage.fromBitmap(prepared, 0)
            val visionText = recognizer.process(inputImage).await()
            val fullText = visionText.text.trim()
            if (fullText.isBlank()) {
                return Result.failure(
                    IllegalStateException("No readable text found in that photo. Try a sharper, well-lit close-up.")
                )
            }

            // Capture line texts paired with bounding-box height so larger headings favor Business Name
            val sizedLines = visionText.textBlocks
                .flatMap { it.lines }
                .mapNotNull { line ->
                    val txt = line.text.trim()
                    if (txt.isBlank()) null
                    else txt to (line.boundingBox?.height() ?: 0)
                }

            val draft = parseCardOcrText(
                rawText = fullText,
                sizedLines = sizedLines,
            )
            Result.success(OcrScanResult(draft = draft, rawText = fullText))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "ML Kit OCR failed", e)
            Result.failure(e)
        }
    }

    private fun prepareBitmap(bitmap: Bitmap): Bitmap {
        val safeBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            bitmap
        }
        val maxDim = 2000
        val largest = maxOf(safeBitmap.width, safeBitmap.height)
        if (largest <= maxDim) return safeBitmap
        val ratio = min(1f, maxDim.toFloat() / largest.toFloat())
        return Bitmap.createScaledBitmap(
            safeBitmap,
            (safeBitmap.width * ratio).toInt().coerceAtLeast(1),
            (safeBitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }
}

/**
 * Deterministic on-device parser converting raw ML Kit OCR output into a CRM [LeadDraft].
 */
fun parseCardOcrText(
    rawText: String,
    sizedLines: List<Pair<String, Int>> = emptyList(),
): LeadDraft {
    val lines = rawText
        .lines()
        .map { it.trim() }
        .filter { it.isNotBlank() }

    val lineHeights: Map<String, Int> = sizedLines
        .groupBy({ it.first }, { it.second })
        .mapValues { entry -> entry.value.maxOrNull() ?: 0 }

    // 1. Email
    val email = EMAIL_REGEX.find(rawText)?.value?.trim().orEmpty()

    // 2. Website (skip email domain)
    val emailDomain = email.substringAfter('@', "").lowercase()
    val websiteMatch = WEBSITE_REGEX.findAll(rawText)
        .map { it.value.trimEnd('.', ',', ';') }
        .firstOrNull { candidate ->
            emailDomain.isEmpty() || !candidate.lowercase().contains(emailDomain) || candidate.lowercase().startsWith("www") || candidate.lowercase().startsWith("http")
        }
        ?: BARE_DOMAIN_REGEX.findAll(rawText)
            .map { it.value.trimEnd('.', ',', ';') }
            .firstOrNull { candidate ->
                val lower = candidate.lowercase()
                !rawText.contains("@$lower", ignoreCase = true) && lower != emailDomain
            }
    val website = websiteMatch?.let {
        if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "https://$it"
    }.orEmpty()

    // 3. Phone (require >= 7 digits and skip zip-only numbers)
    val phone = lines
        .flatMap { line ->
            val cleaned = line.replace(TITLE_LINE_NOISE, "")
            PHONE_REGEX.findAll(cleaned).map { it.value.trim() }
        }
        .firstOrNull { candidate ->
            val digitCount = candidate.count { it.isDigit() }
            val hasPhoneShape = candidate.contains('+') || candidate.contains('-') ||
                candidate.contains('(') || candidate.contains(' ') || digitCount >= 10
            digitCount in 7..15 && hasPhoneShape
        }
        .orEmpty()

    // 4. Address lines
    val addressLines = lines.filter { line ->
        val lower = line.lowercase()
        val hasEmailOrUrl = lower.contains('@') || lower.contains("http") || lower.contains("www.")
        if (hasEmailOrUrl) return@filter false
        val tokens = lower.split(Regex("[\\s,]+"))
        val matchesKeyword = STREET_KEYWORDS.any { kw -> kw in tokens }
        val matchesZipCity = Regex("\\b[A-Z]{2}\\s+\\d{5}(?:-\\d{4})?\\b").containsMatchIn(line) ||
            Regex("\\b\\d{5,6}\\b").containsMatchIn(line) && line.contains(',')
        matchesKeyword || matchesZipCity
    }
    val address = addressLines.distinct().take(2).joinToString(", ")

    // 5. Remaining candidate lines for business name, contact person, service
    val usedSignals = addressLines.toSet()
    val candidates = lines.filter { line ->
        val lower = line.lowercase()
        if (line in usedSignals) return@filter false
        if (email.isNotEmpty() && lower.contains(email.lowercase())) return@filter false
        if (websiteMatch != null && lower.contains(websiteMatch.lowercase().removePrefix("https://").removePrefix("http://"))) return@filter false
        if (phone.isNotEmpty() && line.replace(Regex("[^\\d]"), "").contains(phone.replace(Regex("[^\\d]"), "")) &&
            line.replace(Regex("[\\d\\s+()\\-.]"), "").length <= 8
        ) return@filter false
        val letters = line.count { it.isLetter() }
        letters >= 2
    }

    // Contact person: line containing a role keyword, or line right above a role keyword
    var contact = ""
    var serviceOffered = ""
    var roleIndex = -1
    candidates.forEachIndexed { idx, line ->
        val lower = line.lowercase()
        if (roleIndex == -1 && ROLE_KEYWORDS.any { lower.contains(it) }) {
            roleIndex = idx
            if (idx > 0 && looksLikePersonName(candidates[idx - 1])) {
                contact = candidates[idx - 1]
                serviceOffered = line
            } else {
                serviceOffered = line
            }
        }
    }

    // Business name: prefer line with business keyword or largest bounding box height
    val nameCandidate = candidates
        .filter { it != contact }
        .maxByOrNull { line ->
            val lower = line.lowercase()
            var score = (lineHeights[line] ?: 0) * 2
            if (BUSINESS_HINT_KEYWORDS.any { lower.contains(it) }) score += 80
            if (lines.indexOf(line) == 0) score += 20
            if (ROLE_KEYWORDS.any { lower.contains(it) }) score -= 60
            if (looksLikePersonName(line) && contact.isEmpty()) score -= 15
            score
        }
        ?: lines.firstOrNull { !it.contains('@') && !it.contains("www.", true) }.orEmpty()

    if (contact.isEmpty()) {
        contact = candidates.firstOrNull { it != nameCandidate && looksLikePersonName(it) }.orEmpty()
    }

    if (serviceOffered.isEmpty()) {
        serviceOffered = candidates.firstOrNull {
            it != nameCandidate && it != contact && it.length in 4..60
        }.orEmpty()
    }

    return LeadDraft(
        name = nameCandidate.trim(),
        phone = phone.trim(),
        address = address.trim(),
        contact = contact.trim(),
        email = email.trim(),
        serviceOffered = serviceOffered.trim(),
        website = website.trim(),
        status = LeadStatus.NEW,
        source = "mlkit_ocr",
        notes = "OCR Text:\n$rawText",
    )
}

private fun looksLikePersonName(line: String): Boolean {
    val words = line.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.size !in 2..3) return false
    val lower = line.lowercase()
    if (BUSINESS_HINT_KEYWORDS.any { lower.contains(it) }) return false
    if (ROLE_KEYWORDS.any { lower.contains(it) }) return false
    return words.all { w ->
        w.first().isUpperCase() && w.all { ch -> ch.isLetter() || ch == '.' || ch == '-' || ch == '\'' }
    }
}
