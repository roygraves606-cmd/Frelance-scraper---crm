package com.example.scraper

import android.util.Log
import com.example.data.ScrapedPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private const val TAG = "BusinessLeadExtractor"
private const val USER_AGENT = "FreelanceCRM-Android/1.0 (business lead extractor)"

private val OVERPASS_ENDPOINTS = listOf(
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
)

private val URL_REGEX = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
private val PHONE_REGEX = Regex("(?:\\+?\\d{1,3}[\\s.\\-]?)?(?:\\(?\\d{2,4}\\)?[\\s.\\-]?)?\\d{3,4}[\\s.\\-]?\\d{3,4}")
private val EMAIL_REGEX = Regex("[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}")
private val WEBSITE_REGEX = Regex("(?:https?://|www\\.)[a-zA-Z0-9\\-]+(?:\\.[a-zA-Z0-9\\-]+)+(?:/[^\\s]*)?", RegexOption.IGNORE_CASE)
private val RATING_REGEX = Regex("([1-5]\\.\\d)\\s*(?:stars?)?\\s*\\(([\\d,]+)\\)", RegexOption.IGNORE_CASE)
private val COORD_REGEX = Regex("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)")
private val PLACE_PATH_REGEX = Regex("/maps/place/([^/?#]+)")
private val QUERY_PARAM_REGEX = Regex("[?&](?:q|query)=([^&#]+)")
private val OG_TITLE_REGEX = Regex("<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val OG_DESC_REGEX = Regex("<meta[^>]+property=[\"']og:description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val HTML_TITLE_REGEX = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE)

private val NICHE_TO_OSM_TAGS: Map<String, List<Pair<String, String>>> = mapOf(
    "coffee" to listOf("amenity" to "cafe"),
    "cafe" to listOf("amenity" to "cafe"),
    "bakery" to listOf("shop" to "bakery"),
    "bakeries" to listOf("shop" to "bakery"),
    "dental" to listOf("amenity" to "dentist"),
    "dentist" to listOf("amenity" to "dentist"),
    "salon" to listOf("shop" to "hairdresser", "shop" to "beauty"),
    "hair" to listOf("shop" to "hairdresser"),
    "barber" to listOf("shop" to "hairdresser"),
    "spa" to listOf("shop" to "beauty", "leisure" to "spa"),
    "restaurant" to listOf("amenity" to "restaurant"),
    "food" to listOf("amenity" to "restaurant", "amenity" to "fast_food"),
    "pizza" to listOf("amenity" to "restaurant"),
    "gym" to listOf("leisure" to "fitness_centre"),
    "fitness" to listOf("leisure" to "fitness_centre"),
    "auto" to listOf("shop" to "car_repair"),
    "mechanic" to listOf("shop" to "car_repair"),
    "car" to listOf("shop" to "car_repair", "shop" to "car"),
    "plumber" to listOf("craft" to "plumber"),
    "electrician" to listOf("craft" to "electrician"),
    "hotel" to listOf("tourism" to "hotel"),
    "pharmacy" to listOf("amenity" to "pharmacy"),
    "clinic" to listOf("amenity" to "clinic", "amenity" to "doctors"),
    "doctor" to listOf("amenity" to "doctors"),
    "florist" to listOf("shop" to "florist"),
    "flower" to listOf("shop" to "florist"),
    "real estate" to listOf("office" to "estate_agent"),
    "lawyer" to listOf("office" to "lawyer"),
    "accountant" to listOf("office" to "accountant"),
    "agency" to listOf("office" to "advertising_agency", "office" to "company"),
    "photography" to listOf("craft" to "photographer", "shop" to "photo"),
    "photographer" to listOf("craft" to "photographer"),
)

data class ParsedMapsUrlInfo(
    val name: String,
    val lat: Double?,
    val lon: Double?,
    val cleanUrl: String,
)

data class ExtractionOutcome(
    val places: List<ScrapedPlace>,
    val sourceLabel: String,
)

class BusinessLeadExtractor {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Headless business extractor — no map UI required.
     * Queries OpenStreetMap Nominatim to geocode [city], then fetches real business details
     * (name, phone, email, address, website, hours, Google Maps deep link) via Overpass + Nominatim.
     */
    suspend fun searchBusinesses(
        nicheQuery: String,
        cityOrArea: String,
        limit: Int = 30,
    ): Result<ExtractionOutcome> = withContext(Dispatchers.IO) {
        try {
            val niche = nicheQuery.trim()
            val location = cityOrArea.trim()
            require(niche.isNotBlank()) { "Enter a business type (e.g. Bakeries, Dental clinics)." }
            require(location.isNotBlank()) { "Enter a city or area (e.g. Austin, TX)." }

            // 1. Geocode the city/area via Nominatim
            val bbox = geocodeArea(location)
                ?: return@withContext Result.failure(
                    IllegalStateException("Could not find location \"$location\". Try adding state or country.")
                )

            val results = mutableListOf<ScrapedPlace>()
            val seen = HashSet<String>()

            // 2. Try Overpass API for rich structured business data (phone, website, email, hours, address)
            val overpassPlaces = runCatching {
                queryOverpass(niche, bbox, limit)
            }.onFailure {
                Log.w(TAG, "Overpass query failed, will fall back to Nominatim search", it)
            }.getOrDefault(emptyList())

            overpassPlaces.forEach { place ->
                val key = place.name.lowercase()
                if (seen.add(key)) results.add(place)
            }

            // 3. Also enrich/supplement from Nominatim search with extratags if we got fewer than 10 results
            if (results.size < 10) {
                val nomPlaces = runCatching {
                    queryNominatimSearch("$niche in $location", limit = 20)
                }.getOrDefault(emptyList())
                nomPlaces.forEach { place ->
                    val key = place.name.lowercase()
                    if (seen.add(key)) results.add(place)
                }
            }

            if (results.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("No matching businesses found for \"$niche\" in \"$location\". Try a broader niche or city name.")
                )
            }

            // Sort businesses with phone/website/address first so best freelance leads appear on top
            val sorted = results
                .sortedByDescending {
                    (if (it.phone.isNotBlank()) 4 else 0) +
                        (if (it.email.isNotBlank()) 3 else 0) +
                        (if (it.website.isNotBlank()) 2 else 0) +
                        (if (it.address.isNotBlank()) 1 else 0)
                }
                .take(limit)

            Result.success(
                ExtractionOutcome(
                    places = sorted,
                    sourceLabel = "Extracted ${sorted.size} live businesses (no map UI needed)",
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Business lead search failed", e)
            Result.failure(e)
        }
    }

    /**
     * Extracts business details from a Google Maps URL (`maps.app.goo.gl/...` or `google.com/maps/...`)
     * or from raw Android share text sent by the Google Maps app.
     */
    suspend fun extractFromGoogleMapsLinkOrShare(rawInput: String): Result<ExtractionOutcome> =
        withContext(Dispatchers.IO) {
            try {
                val trimmed = rawInput.trim()
                if (trimmed.isBlank()) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Paste a Google Maps link or shared business text first.")
                    )
                }

                val urlMatch = URL_REGEX.find(trimmed)?.value
                val linesOutsideUrl = trimmed
                    .replace(urlMatch.orEmpty(), "")
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }

                var parsedName = linesOutsideUrl.firstOrNull().orEmpty()
                var parsedAddress = linesOutsideUrl.drop(1).firstOrNull { !it.startsWith("http", true) }.orEmpty()
                var parsedPhone = PHONE_REGEX.find(trimmed)?.value?.trim()?.takeIf { it.count(Char::isDigit) >= 7 }.orEmpty()
                var parsedEmail = EMAIL_REGEX.find(trimmed)?.value.orEmpty()
                var lat: Double? = null
                var lon: Double? = null
                var resolvedUrl = urlMatch.orEmpty()

                if (!urlMatch.isNullOrBlank() && urlMatch.startsWith("https://", ignoreCase = true)) {
                    val fetchInfo = fetchAndInspectMapsUrl(urlMatch)
                    resolvedUrl = fetchInfo.cleanUrl
                    if (parsedName.isBlank()) parsedName = fetchInfo.name
                    if (lat == null) lat = fetchInfo.lat
                    if (lon == null) lon = fetchInfo.lon
                }

                // Enrich details via Nominatim (reverse geocode if coordinates exist, else name search)
                var enriched: ScrapedPlace? = null
                if (lat != null && lon != null) {
                    enriched = runCatching { reverseEnrich(lat, lon, parsedName) }.getOrNull()
                }
                if (enriched == null && parsedName.isNotBlank()) {
                    val query = listOf(parsedName, parsedAddress).filter { it.isNotBlank() }.joinToString(" ")
                    enriched = runCatching { queryNominatimSearch(query, limit = 3).firstOrNull() }.getOrNull()
                }

                val finalName = parsedName.ifBlank { enriched?.name.orEmpty() }.ifBlank { "Google Maps Business" }
                val finalAddress = parsedAddress.ifBlank { enriched?.address.orEmpty() }
                val finalPhone = parsedPhone.ifBlank { enriched?.phone.orEmpty() }
                val finalEmail = parsedEmail.ifBlank { enriched?.email.orEmpty() }
                val finalWebsite = enriched?.website.orEmpty()
                val finalCategory = enriched?.category.orEmpty()
                val finalHours = enriched?.hours.orEmpty()
                val mapsUrl = resolvedUrl.ifBlank {
                    if (lat != null && lon != null) "https://www.google.com/maps/search/?api=1&query=$lat,$lon"
                    else "https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode(finalName, "UTF-8")}"
                }

                // Also fallback to local multi-line parser if no URL was provided
                if (urlMatch == null && trimmed.lines().size >= 3) {
                    val pasted = parsePastedGoogleMapsText(trimmed)
                    if (pasted.isNotEmpty()) {
                        return@withContext Result.success(
                            ExtractionOutcome(
                                places = pasted,
                                sourceLabel = "Parsed ${pasted.size} lead(s) from Google Maps text",
                            )
                        )
                    }
                }

                val single = ScrapedPlace(
                    uid = "gmap_link_${finalName.hashCode()}_${abs(finalAddress.hashCode())}",
                    name = finalName,
                    category = finalCategory,
                    phone = finalPhone,
                    email = finalEmail,
                    address = finalAddress,
                    website = finalWebsite,
                    hours = finalHours,
                    mapsUrl = mapsUrl,
                    selected = true,
                )

                val enrichedNote = if (enriched != null) " + directory details" else ""
                Result.success(
                    ExtractionOutcome(
                        places = listOf(single),
                        sourceLabel = "Extracted from Google Maps link$enrichedNote",
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed extracting Google Maps link", e)
                Result.failure(e)
            }
        }

    private fun fetchAndInspectMapsUrl(startUrl: String): ParsedMapsUrlInfo {
        var finalUrl = startUrl
        var body = ""
        try {
            val req = Request.Builder()
                .url(startUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            client.newCall(req).execute().use { resp ->
                finalUrl = resp.request.url.toString()
                body = resp.body?.string()?.take(250_000).orEmpty()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not follow Google Maps URL: ${e.message}")
        }

        val urlParsed = extractCoordsAndNameFromMapsUrl(finalUrl)
        var name = urlParsed.name
        if (name.isBlank() && body.isNotBlank()) {
            val ogTitle = OG_TITLE_REGEX.find(body)?.groupValues?.getOrNull(1)
                ?: HTML_TITLE_REGEX.find(body)?.groupValues?.getOrNull(1)
                ?: ""
            name = cleanGoogleMapsTitle(ogTitle)
        }
        // Check og:description if name is still blank
        if (name.isBlank() && body.isNotBlank()) {
            val ogDesc = OG_DESC_REGEX.find(body)?.groupValues?.getOrNull(1).orEmpty()
            if (ogDesc.isNotBlank() && !ogDesc.contains("Find local businesses", true)) {
                name = ogDesc.substringBefore(" · ").trim()
            }
        }

        return urlParsed.copy(name = name, cleanUrl = finalUrl)
    }

    private data class AreaBox(
        val south: Double,
        val west: Double,
        val north: Double,
        val east: Double,
        val centerLat: Double,
        val centerLon: Double,
    )

    private fun geocodeArea(location: String): AreaBox? {
        val encoded = URLEncoder.encode(location, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=$encoded"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val arr = JSONArray(resp.body?.string().orEmpty())
            if (arr.length() == 0) return null
            val obj = arr.getJSONObject(0)
            val lat = obj.optString("lat").toDoubleOrNull() ?: return null
            val lon = obj.optString("lon").toDoubleOrNull() ?: return null
            val bb = obj.optJSONArray("boundingbox")
            val rawS = bb?.optString(0)?.toDoubleOrNull() ?: (lat - 0.08)
            val rawN = bb?.optString(1)?.toDoubleOrNull() ?: (lat + 0.08)
            val rawW = bb?.optString(2)?.toDoubleOrNull() ?: (lon - 0.08)
            val rawE = bb?.optString(3)?.toDoubleOrNull() ?: (lon + 0.08)
            // Keep Overpass bounding box reasonable (~25km max span) so queries stay fast
            val maxSpan = 0.25
            val s = if (rawN - rawS > maxSpan) lat - maxSpan / 2 else rawS
            val n = if (rawN - rawS > maxSpan) lat + maxSpan / 2 else rawN
            val w = if (rawE - rawW > maxSpan) lon - maxSpan / 2 else rawW
            val e = if (rawE - rawW > maxSpan) lon + maxSpan / 2 else rawE
            return AreaBox(s, w, n, e, lat, lon)
        }
    }

    private fun queryOverpass(niche: String, box: AreaBox, limit: Int): List<ScrapedPlace> {
        val lower = niche.lowercase()
        val matchedTags = NICHE_TO_OSM_TAGS.entries
            .filter { lower.contains(it.key) }
            .flatMap { it.value }
            .distinct()

        val safeRegex = niche.replace(Regex("[^a-zA-Z0-9 ]"), "").trim()
        val bboxStr = "${box.south},${box.west},${box.north},${box.east}"
        val clauses = buildString {
            if (matchedTags.isNotEmpty()) {
                matchedTags.take(3).forEach { (k, v) ->
                    append("  node[\"$k\"=\"$v\"][\"name\"]($bboxStr);\n")
                    append("  way[\"$k\"=\"$v\"][\"name\"]($bboxStr);\n")
                }
            } else if (safeRegex.isNotBlank()) {
                append("  node[\"name\"~\"$safeRegex\",i]($bboxStr);\n")
                append("  way[\"name\"~\"$safeRegex\",i]($bboxStr);\n")
            }
        }
        val query = "[out:json][timeout:18];\n(\n$clauses);\nout center tags $limit;"

        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val formBody = FormBody.Builder().add("data", query).build()
                val req = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", USER_AGENT)
                    .post(formBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val elements = root.optJSONArray("elements") ?: return@use
                    return parseOverpassElements(elements)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Overpass endpoint $endpoint failed: ${e.message}")
            }
        }
        return emptyList()
    }

    private fun parseOverpassElements(elements: JSONArray): List<ScrapedPlace> {
        val list = mutableListOf<ScrapedPlace>()
        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val tags = el.optJSONObject("tags") ?: continue
            val name = tags.optString("name", "").trim()
            if (name.isBlank()) continue

            val lat = el.optDouble("lat").takeIf { !it.isNaN() }
                ?: el.optJSONObject("center")?.optDouble("lat")?.takeIf { !it.isNaN() }
            val lon = el.optDouble("lon").takeIf { !it.isNaN() }
                ?: el.optJSONObject("center")?.optDouble("lon")?.takeIf { !it.isNaN() }

            val category = listOf("amenity", "shop", "craft", "office", "leisure", "tourism")
                .firstNotNullOfOrNull { key -> tags.optString(key, "").takeIf { it.isNotBlank() } }
                ?.replace('_', ' ')
                ?.replaceFirstChar { it.uppercase() }
                .orEmpty()

            val phone = tags.optString("phone", "")
                .ifBlank { tags.optString("contact:phone", "") }
                .ifBlank { tags.optString("contact:mobile", "") }
                .trim()
            val email = tags.optString("email", "")
                .ifBlank { tags.optString("contact:email", "") }
                .trim()
            val website = tags.optString("website", "")
                .ifBlank { tags.optString("contact:website", "") }
                .trim()
            val hours = tags.optString("opening_hours", "").trim()

            val address = buildString {
                val house = tags.optString("addr:housenumber", "").trim()
                val street = tags.optString("addr:street", "").trim()
                val city = tags.optString("addr:city", "").trim()
                val state = tags.optString("addr:state", "").trim()
                val postcode = tags.optString("addr:postcode", "").trim()
                val streetLine = listOf(house, street).filter { it.isNotBlank() }.joinToString(" ")
                val cityLine = listOf(city, state, postcode).filter { it.isNotBlank() }.joinToString(" ")
                append(listOf(streetLine, cityLine).filter { it.isNotBlank() }.joinToString(", "))
            }

            val mapsUrl = if (lat != null && lon != null) {
                "https://www.google.com/maps/search/?api=1&query=$lat,$lon"
            } else {
                "https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode("$name $address", "UTF-8")}"
            }

            list.add(
                ScrapedPlace(
                    uid = "osm_${el.optLong("id", i.toLong())}",
                    name = name,
                    category = category,
                    phone = phone,
                    email = email,
                    address = address,
                    website = website,
                    hours = hours,
                    mapsUrl = mapsUrl,
                    selected = true,
                )
            )
        }
        return list
    }

    private fun queryNominatimSearch(query: String, limit: Int): List<ScrapedPlace> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&extratags=1&limit=$limit&q=$encoded"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val arr = JSONArray(resp.body?.string().orEmpty())
            val out = mutableListOf<ScrapedPlace>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                    .ifBlank { obj.optString("display_name", "").substringBefore(',').trim() }
                if (name.isBlank()) continue
                val extra = obj.optJSONObject("extratags")
                val lat = obj.optString("lat").toDoubleOrNull()
                val lon = obj.optString("lon").toDoubleOrNull()
                val phone = extra?.optString("phone", "")?.ifBlank { extra.optString("contact:phone", "") }.orEmpty()
                val email = extra?.optString("email", "")?.ifBlank { extra.optString("contact:email", "") }.orEmpty()
                val website = extra?.optString("website", "")?.ifBlank { extra.optString("contact:website", "") }.orEmpty()
                val hours = extra?.optString("opening_hours", "").orEmpty()
                val type = obj.optString("type", "").replace('_', ' ').replaceFirstChar { it.uppercase() }
                val address = obj.optString("display_name", "").substringAfter(',', "").trim()
                out.add(
                    ScrapedPlace(
                        uid = "nom_${obj.optLong("place_id", i.toLong())}",
                        name = name,
                        category = type,
                        phone = phone,
                        email = email,
                        address = address,
                        website = website,
                        hours = hours,
                        mapsUrl = if (lat != null && lon != null) "https://www.google.com/maps/search/?api=1&query=$lat,$lon" else "",
                        selected = true,
                    )
                )
            }
            return out
        }
    }

    private fun reverseEnrich(lat: Double, lon: Double, fallbackName: String): ScrapedPlace? {
        val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&addressdetails=1&extratags=1&lat=$lat&lon=$lon"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val obj = JSONObject(resp.body?.string().orEmpty())
            val extra = obj.optJSONObject("extratags")
            val name = obj.optString("name", "").ifBlank { fallbackName }
            return ScrapedPlace(
                uid = "rev_${obj.optLong("place_id", 0L)}",
                name = name,
                category = obj.optString("type", "").replace('_', ' ').replaceFirstChar { it.uppercase() },
                phone = extra?.optString("phone", "")?.ifBlank { extra.optString("contact:phone", "") }.orEmpty(),
                email = extra?.optString("email", "")?.ifBlank { extra.optString("contact:email", "") }.orEmpty(),
                address = obj.optString("display_name", ""),
                website = extra?.optString("website", "")?.ifBlank { extra.optString("contact:website", "") }.orEmpty(),
                hours = extra?.optString("opening_hours", "").orEmpty(),
                mapsUrl = "https://www.google.com/maps/search/?api=1&query=$lat,$lon",
                selected = true,
            )
        }
    }
}

fun extractCoordsAndNameFromMapsUrl(url: String): ParsedMapsUrlInfo {
    val coordMatch = COORD_REGEX.find(url)
    val lat = coordMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    val lon = coordMatch?.groupValues?.getOrNull(2)?.toDoubleOrNull()

    val placeMatch = PLACE_PATH_REGEX.find(url)?.groupValues?.getOrNull(1)
    val queryMatch = QUERY_PARAM_REGEX.find(url)?.groupValues?.getOrNull(1)
    val rawName = placeMatch ?: queryMatch ?: ""
    val decoded = runCatching { URLDecoder.decode(rawName.replace('+', ' '), "UTF-8") }.getOrDefault(rawName)
    val cleanName = decoded
        .trim()
        .takeUnless { it.matches(Regex("^-?\\d+\\.\\d+\\s*,\\s*-?\\d+\\.\\d+$")) }
        .orEmpty()

    return ParsedMapsUrlInfo(
        name = cleanGoogleMapsTitle(cleanName),
        lat = lat,
        lon = lon,
        cleanUrl = url,
    )
}

private fun cleanGoogleMapsTitle(raw: String): String {
    return raw
        .replace(Regex("\\s*[-–·|]\\s*Google Maps.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^Google Maps$", RegexOption.IGNORE_CASE), "")
        .trim()
}

/**
 * Pure offline parser for copied Google Maps business details (single or multi-listing paste).
 */
fun parsePastedGoogleMapsText(rawText: String): List<ScrapedPlace> {
    val cleaned = rawText.trim()
    if (cleaned.isBlank()) return emptyList()

    // Split into chunks by blank lines if multiple blocks exist
    val blocks = cleaned
        .split(Regex("\\n\\s*\\n+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    val results = mutableListOf<ScrapedPlace>()
    val seen = HashSet<String>()

    fun parseBlock(block: String, index: Int) {
        val lines = block.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return

        val ratingMatch = RATING_REGEX.find(block)
        val rating = ratingMatch?.let { "${it.groupValues[1]} (${it.groupValues[2]})" }.orEmpty()
        val phone = PHONE_REGEX.find(block)?.value?.trim()?.takeIf { it.count(Char::isDigit) >= 7 }.orEmpty()
        val email = EMAIL_REGEX.find(block)?.value?.trim().orEmpty()
        val website = WEBSITE_REGEX.find(block)?.value?.trimEnd('.', ',', ';').orEmpty()

        val nameLine = lines.firstOrNull { ln ->
            !ln.startsWith("http", true) &&
                !ln.matches(Regex("^[1-5]\\.\\d.*")) &&
                ln.length >= 2 &&
                !ln.equals("Directions", true) &&
                !ln.equals("Save", true) &&
                !ln.equals("Share", true)
        }.orEmpty()
        if (nameLine.isBlank()) return

        var category = ""
        var address = ""
        lines.forEach { ln ->
            if (ln == nameLine) return@forEach
            if (ln.contains('·')) {
                val parts = ln.split('·').map { it.trim() }.filter { it.isNotBlank() }
                if (parts.isNotEmpty() && category.isBlank()) {
                    category = parts.firstOrNull { !it.contains('$') && !it.matches(Regex("^[1-5]\\.\\d.*")) }.orEmpty()
                }
                if (parts.size > 1 && address.isBlank()) {
                    address = parts.lastOrNull { part ->
                        !part.contains('$') &&
                            !part.matches(Regex("^[1-5]\\.\\d.*")) &&
                            (part.any(Char::isDigit) || part.contains(','))
                    }.orEmpty()
                }
            } else if (address.isBlank() && ln.contains(',') && ln.any(Char::isDigit) && (phone.isBlank() || !ln.contains(phone))) {
                address = ln
            } else if (category.isBlank() && ln.length in 3..35 && !ln.any(Char::isDigit) && !ln.startsWith("http", true) && !ln.contains('@')) {
                category = ln
            }
        }

        val key = nameLine.lowercase()
        if (seen.add(key)) {
            results.add(
                ScrapedPlace(
                    uid = "paste_${index}_${nameLine.hashCode()}",
                    name = nameLine,
                    category = category,
                    phone = phone,
                    email = email,
                    address = address,
                    website = website,
                    rating = rating,
                    mapsUrl = "https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode("$nameLine $address", "UTF-8")}",
                    selected = true,
                )
            )
        }
    }

    blocks.forEachIndexed { idx, block -> parseBlock(block, idx) }
    return results
}
