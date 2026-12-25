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
private val TEL_HREF_REGEX = Regex("href=[\"']tel:([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val EMAIL_REGEX = Regex("[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}")
private val WEBSITE_REGEX = Regex("(?:https?://|www\\.)[a-zA-Z0-9\\-]+(?:\\.[a-zA-Z0-9\\-]+)+(?:/[^\\s<>\"']*)?", RegexOption.IGNORE_CASE)
private val BARE_DOMAIN_REGEX = Regex("\\b[a-zA-Z0-9\\-]+\\.(?:com|net|org|io|co|biz|shop|store|studio|design|info|uk|ca|au|in|us|de|fr)\\b(?:/[^\\s<>\"']*)?", RegexOption.IGNORE_CASE)
private val RATING_REGEX = Regex("([1-5]\\.\\d)\\s*(?:stars?)?\\s*\\(([\\d,]+)\\)", RegexOption.IGNORE_CASE)
private val HOURS_HINT_REGEX = Regex("(?:^|\\b)(?:open|closed|opens|closes|24 hours|mon|tue|wed|thu|fri|sat|sun)\\b.*", RegexOption.IGNORE_CASE)
private val CONTACT_PREFIX_REGEX = Regex("^(?:contact|owner|manager|founder|director|person)\\s*[:\\-]\\s*(.+)$", RegexOption.IGNORE_CASE)
private val PHONE_PREFIX_REGEX = Regex("^(?:tel|phone|ph|mob|mobile|cell|call|whatsapp)\\s*[:.\\-]?\\s*", RegexOption.IGNORE_CASE)
private val COORD_REGEX = Regex("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)")
private val PLACE_PATH_REGEX = Regex("/maps/place/([^/?#]+)")
private val QUERY_PARAM_REGEX = Regex("[?&](?:q|query)=([^&#]+)")
private val OG_TITLE_REGEX = Regex("<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val OG_DESC_REGEX = Regex("<meta[^>]+property=[\"']og:description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val ITEMPROP_DESC_REGEX = Regex("<meta[^>]+itemprop=[\"']description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val HTML_TITLE_REGEX = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE)

private val IGNORED_EMAIL_DOMAINS = setOf("google.com", "gstatic.com", "googleapis.com", "schema.org", "w3.org", "example.com")
private val IGNORED_WEB_HOSTS = listOf(
    "google.com", "goo.gl", "gstatic.com", "googleapis.com", "googleusercontent.com",
    "ggpht.com", "g.co", "schema.org", "w3.org", "android.com", "apple.com", "youtube.com",
)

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
    "beauty" to listOf("shop" to "beauty", "shop" to "hairdresser"),
    "spa" to listOf("shop" to "beauty", "leisure" to "spa"),
    "restaurant" to listOf("amenity" to "restaurant"),
    "food" to listOf("amenity" to "restaurant", "amenity" to "fast_food"),
    "pizza" to listOf("amenity" to "restaurant"),
    "gym" to listOf("leisure" to "fitness_centre"),
    "fitness" to listOf("leisure" to "fitness_centre"),
    "auto" to listOf("shop" to "car_repair"),
    "mechanic" to listOf("shop" to "car_repair"),
    "car" to listOf("shop" to "car_repair", "shop" to "car"),
    "repair" to listOf("shop" to "car_repair", "shop" to "electronics"),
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
    "marketing" to listOf("office" to "advertising_agency", "office" to "company"),
    "consulting" to listOf("office" to "consulting", "office" to "company"),
    "software" to listOf("office" to "it", "office" to "company"),
    "web" to listOf("office" to "it", "office" to "company"),
    "design" to listOf("office" to "graphic_design", "office" to "architect"),
    "photography" to listOf("craft" to "photographer", "shop" to "photo"),
    "photographer" to listOf("craft" to "photographer"),
    "pet" to listOf("shop" to "pet", "amenity" to "veterinary"),
    "vet" to listOf("amenity" to "veterinary"),
    "jewelry" to listOf("shop" to "jewelry"),
    "boutique" to listOf("shop" to "clothes", "shop" to "boutique"),
    "clothing" to listOf("shop" to "clothes"),
    "hardware" to listOf("shop" to "hardware"),
    "furniture" to listOf("shop" to "furniture"),
    "catering" to listOf("craft" to "caterer", "amenity" to "restaurant"),
    "cleaning" to listOf("office" to "company", "craft" to "cleaning"),
)

data class ParsedMapsUrlInfo(
    val name: String,
    val lat: Double?,
    val lon: Double?,
    val cleanUrl: String,
    val phone: String = "",
    val email: String = "",
    val address: String = "",
    val website: String = "",
    val category: String = "",
    val rating: String = "",
    val hours: String = "",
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
     * (name, phone, email, contact, address, website, hours, Google Maps deep link) via Overpass + Nominatim.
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

            // 2. Query Overpass API (request extra candidates so contact-rich businesses sort first)
            val overpassPlaces = runCatching {
                queryOverpass(niche, bbox, (limit * 2).coerceAtMost(80))
            }.onFailure {
                Log.w(TAG, "Overpass query failed, will fall back to Nominatim search", it)
            }.getOrDefault(emptyList())

            overpassPlaces.forEach { place ->
                val key = place.name.lowercase()
                if (seen.add(key)) results.add(place)
            }

            // 3. Enrich/supplement from Nominatim search with extratags if we got fewer than 12 results
            if (results.size < 12) {
                val nomPlaces = runCatching {
                    queryNominatimSearch("$niche in $location", limit = 25)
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

            // Sort businesses with phone/email/website/address first so contact-ready leads appear on top
            val sorted = results
                .sortedByDescending {
                    (if (it.phone.isNotBlank()) 6 else 0) +
                        (if (it.email.isNotBlank()) 4 else 0) +
                        (if (it.website.isNotBlank()) 2 else 0) +
                        (if (it.contact.isNotBlank()) 2 else 0) +
                        (if (it.address.isNotBlank()) 1 else 0)
                }
                .take(limit)

            val withContacts = sorted.count { it.phone.isNotBlank() || it.email.isNotBlank() }
            Result.success(
                ExtractionOutcome(
                    places = sorted,
                    sourceLabel = "Extracted ${sorted.size} live businesses ($withContacts with phone/email)",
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

                val rawUrlMatch = URL_REGEX.find(trimmed)?.value

                // Fast-path: multi-line pasted listing text with no link
                if (rawUrlMatch == null && trimmed.lines().count { it.isNotBlank() } >= 2) {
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

                val urlMatch = rawUrlMatch?.let { normalizeHttpsMapsUrl(it) }
                val textWithoutUrl = if (rawUrlMatch != null) trimmed.replace(rawUrlMatch, "") else trimmed
                val linesOutsideUrl = textWithoutUrl
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() && !it.startsWith("http", true) }

                val parsedOutside = if (linesOutsideUrl.isNotEmpty()) {
                    parsePastedGoogleMapsText(linesOutsideUrl.joinToString("\n")).firstOrNull()
                } else null

                var parsedName = parsedOutside?.name.orEmpty().ifBlank { linesOutsideUrl.firstOrNull().orEmpty() }
                var parsedAddress = parsedOutside?.address.orEmpty().ifBlank {
                    linesOutsideUrl.drop(1).firstOrNull { line ->
                        line.any(Char::isDigit) || line.contains(',')
                    }.orEmpty()
                }
                var parsedPhone = parsedOutside?.phone.orEmpty().ifBlank { extractBestPhone(trimmed) }
                var parsedEmail = parsedOutside?.email.orEmpty().ifBlank { extractBestEmail(trimmed) }
                var parsedWebsite = parsedOutside?.website.orEmpty()
                var parsedCategory = parsedOutside?.category.orEmpty()
                var parsedRating = parsedOutside?.rating.orEmpty()
                var parsedHours = parsedOutside?.hours.orEmpty()
                val parsedContact = parsedOutside?.contact.orEmpty()

                var lat: Double? = null
                var lon: Double? = null
                var resolvedUrl = urlMatch.orEmpty()

                if (!urlMatch.isNullOrBlank() && urlMatch.startsWith("https://", ignoreCase = true)) {
                    val fetchInfo = fetchAndInspectMapsUrl(urlMatch)
                    resolvedUrl = fetchInfo.cleanUrl
                    if (parsedName.isBlank()) parsedName = fetchInfo.name
                    if (lat == null) lat = fetchInfo.lat
                    if (lon == null) lon = fetchInfo.lon
                    if (parsedPhone.isBlank()) parsedPhone = fetchInfo.phone
                    if (parsedEmail.isBlank()) parsedEmail = fetchInfo.email
                    if (parsedAddress.isBlank()) parsedAddress = fetchInfo.address
                    if (parsedWebsite.isBlank()) parsedWebsite = fetchInfo.website
                    if (parsedCategory.isBlank()) parsedCategory = fetchInfo.category
                    if (parsedRating.isBlank()) parsedRating = fetchInfo.rating
                    if (parsedHours.isBlank()) parsedHours = fetchInfo.hours
                }

                // Enrich missing contact details via Nominatim & Overpass around coordinates or business name
                var enriched: ScrapedPlace? = null
                if (lat != null && lon != null) {
                    enriched = runCatching { reverseEnrich(lat, lon, parsedName) }.getOrNull()
                    if (enriched != null && parsedPhone.isBlank() && enriched.phone.isBlank() && parsedName.isNotBlank()) {
                        val nearby = runCatching { queryOverpassNearbyName(parsedName, lat, lon) }.getOrNull()
                        if (nearby != null) enriched = nearby
                    }
                }
                if (enriched == null && parsedName.isNotBlank()) {
                    val query = listOf(parsedName, parsedAddress).filter { it.isNotBlank() }.joinToString(" ")
                    enriched = runCatching { queryNominatimSearch(query, limit = 3).firstOrNull() }.getOrNull()
                }

                val finalName = parsedName.ifBlank { enriched?.name.orEmpty() }.ifBlank { "Google Maps Business" }
                val finalAddress = parsedAddress.ifBlank { enriched?.address.orEmpty() }
                val finalPhone = parsedPhone.ifBlank { enriched?.phone.orEmpty() }
                val finalEmail = parsedEmail.ifBlank { enriched?.email.orEmpty() }
                val finalWebsite = parsedWebsite.ifBlank { enriched?.website.orEmpty() }
                val finalCategory = parsedCategory.ifBlank { enriched?.category.orEmpty() }
                val finalRating = parsedRating.ifBlank { enriched?.rating.orEmpty() }
                val finalHours = parsedHours.ifBlank { enriched?.hours.orEmpty() }
                val finalContact = parsedContact.ifBlank { enriched?.contact.orEmpty() }
                val mapsUrl = resolvedUrl.ifBlank {
                    if (lat != null && lon != null) "https://www.google.com/maps/search/?api=1&query=$lat,$lon"
                    else "https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode(finalName, "UTF-8")}"
                }

                val single = ScrapedPlace(
                    uid = "gmap_link_${finalName.hashCode()}_${abs(finalAddress.hashCode())}",
                    name = finalName,
                    category = finalCategory,
                    contact = finalContact,
                    phone = finalPhone,
                    email = finalEmail,
                    address = finalAddress,
                    website = finalWebsite,
                    rating = finalRating,
                    hours = finalHours,
                    mapsUrl = mapsUrl,
                    selected = true,
                )

                val enrichedParts = listOfNotNull(
                    if (finalPhone.isNotBlank()) "phone" else null,
                    if (finalEmail.isNotBlank()) "email" else null,
                    if (finalAddress.isNotBlank()) "address" else null,
                    if (finalWebsite.isNotBlank()) "website" else null,
                )
                val suffix = if (enrichedParts.isNotEmpty()) " (${enrichedParts.joinToString(", ")})" else ""
                Result.success(
                    ExtractionOutcome(
                        places = listOf(single),
                        sourceLabel = "Extracted from Google Maps link$suffix",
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
                body = resp.body?.string()?.take(300_000).orEmpty()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not follow Google Maps URL: ${e.message}")
        }

        val urlParsed = extractCoordsAndNameFromMapsUrl(finalUrl)
        val htmlParsed = extractDetailsFromMapsHtml(body)
        val mergedName = urlParsed.name.ifBlank { htmlParsed.name }
        return urlParsed.copy(
            name = mergedName,
            cleanUrl = finalUrl,
            phone = htmlParsed.phone,
            email = htmlParsed.email,
            address = htmlParsed.address,
            website = htmlParsed.website,
            category = htmlParsed.category,
            rating = htmlParsed.rating,
            hours = htmlParsed.hours,
        )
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
                matchedTags.take(4).forEach { (k, v) ->
                    append("  nwr[\"$k\"=\"$v\"][\"name\"]($bboxStr);\n")
                }
            } else if (safeRegex.isNotBlank()) {
                append("  nwr[\"name\"~\"$safeRegex\",i]($bboxStr);\n")
                append("  nwr[\"shop\"~\"$safeRegex\",i][\"name\"]($bboxStr);\n")
                append("  nwr[\"office\"~\"$safeRegex\",i][\"name\"]($bboxStr);\n")
                append("  nwr[\"craft\"~\"$safeRegex\",i][\"name\"]($bboxStr);\n")
            }
        }
        if (clauses.isBlank()) return emptyList()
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
                    val parsed = parseOverpassElements(elements)
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (e: Exception) {
                Log.w(TAG, "Overpass endpoint $endpoint failed: ${e.message}")
            }
        }
        return emptyList()
    }

    private fun queryOverpassNearbyName(name: String, lat: Double, lon: Double): ScrapedPlace? {
        val safeRegex = name.replace(Regex("[^a-zA-Z0-9 ]"), "").trim().take(40)
        if (safeRegex.length < 3) return null
        val query = "[out:json][timeout:12];\n(\n  nwr[\"name\"~\"$safeRegex\",i](around:250,$lat,$lon);\n);\nout center tags 5;"
        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val formBody = FormBody.Builder().add("data", query).build()
                val req = Request.Builder().url(endpoint).header("User-Agent", USER_AGENT).post(formBody).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val elements = JSONObject(resp.body?.string().orEmpty()).optJSONArray("elements") ?: return@use
                    val best = parseOverpassElements(elements)
                        .maxByOrNull { (if (it.phone.isNotBlank()) 4 else 0) + (if (it.email.isNotBlank()) 2 else 0) }
                    if (best != null) return best
                }
            } catch (_: Exception) {
            }
        }
        return null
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

            val phone = extractOsmPhone(tags)
            val email = firstNonBlankTag(tags, "email", "contact:email", "contact:e-mail")
                .substringBefore(';')
                .trim()
            val contact = firstNonBlankTag(tags, "contact:person", "operator", "owner", "manager")
                .takeIf { it.isNotBlank() && !it.equals(name, ignoreCase = true) }
                .orEmpty()
            val website = extractOsmWebsite(tags)
            val hours = tags.optString("opening_hours", "").trim()

            val address = buildString {
                val house = tags.optString("addr:housenumber", "").trim()
                val street = firstNonBlankTag(tags, "addr:street", "addr:place", "addr:full")
                val suburb = tags.optString("addr:suburb", "").trim()
                val city = firstNonBlankTag(tags, "addr:city", "addr:town", "addr:village")
                val state = tags.optString("addr:state", "").trim()
                val postcode = tags.optString("addr:postcode", "").trim()
                val streetLine = listOf(house, street).filter { it.isNotBlank() }.joinToString(" ")
                val cityLine = listOf(city.ifBlank { suburb }, state, postcode).filter { it.isNotBlank() }.joinToString(" ")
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
                    contact = contact,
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
                val phone = extra?.let { extractOsmPhone(it) }.orEmpty()
                val email = extra?.let { firstNonBlankTag(it, "email", "contact:email") }.orEmpty()
                val contact = extra?.let { firstNonBlankTag(it, "contact:person", "operator", "owner") }
                    ?.takeIf { !it.equals(name, ignoreCase = true) }
                    .orEmpty()
                val website = extra?.let { extractOsmWebsite(it) }.orEmpty()
                val hours = extra?.optString("opening_hours", "")?.trim().orEmpty()
                val type = obj.optString("type", "").replace('_', ' ').replaceFirstChar { it.uppercase() }
                val address = obj.optString("display_name", "").substringAfter(',', "").trim()
                out.add(
                    ScrapedPlace(
                        uid = "nom_${obj.optLong("place_id", i.toLong())}",
                        name = name,
                        category = type,
                        contact = contact,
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
                contact = extra?.let { firstNonBlankTag(it, "contact:person", "operator", "owner") }
                    ?.takeIf { !it.equals(name, ignoreCase = true) }
                    .orEmpty(),
                phone = extra?.let { extractOsmPhone(it) }.orEmpty(),
                email = extra?.let { firstNonBlankTag(it, "email", "contact:email") }.orEmpty(),
                address = obj.optString("display_name", ""),
                website = extra?.let { extractOsmWebsite(it) }.orEmpty(),
                hours = extra?.optString("opening_hours", "")?.trim().orEmpty(),
                mapsUrl = "https://www.google.com/maps/search/?api=1&query=$lat,$lon",
                selected = true,
            )
        }
    }
}

private fun firstNonBlankTag(tags: JSONObject, vararg keys: String): String {
    for (key in keys) {
        val v = tags.optString(key, "").trim()
        if (v.isNotBlank()) return v
    }
    return ""
}

private fun extractOsmPhone(tags: JSONObject): String {
    val raw = firstNonBlankTag(
        tags,
        "phone",
        "contact:phone",
        "contact:mobile",
        "phone:mobile",
        "telephone",
        "contact:telephone",
        "mobile",
        "phone_1",
        "contact:whatsapp",
    )
    if (raw.isBlank()) return ""
    val first = raw.substringBefore(';').substringBefore(',').trim()
    val cleanWa = if (first.contains("wa.me/", ignoreCase = true)) {
        val digits = first.substringAfter("wa.me/").takeWhile { it.isDigit() || it == '+' }
        if (digits.length >= 7) "+${digits.trimStart('+')}" else first
    } else {
        first.removePrefix("tel:").trim()
    }
    return cleanWa
}

private fun extractOsmWebsite(tags: JSONObject): String {
    val direct = firstNonBlankTag(tags, "website", "contact:website", "url", "website:official")
        .substringBefore(';')
        .trim()
    if (direct.isNotBlank()) {
        return if (direct.startsWith("http://", true) || direct.startsWith("https://", true)) direct else "https://$direct"
    }
    val ig = tags.optString("contact:instagram", "").trim()
    if (ig.isNotBlank()) {
        return if (ig.startsWith("http", true)) ig else "https://instagram.com/${ig.trimStart('@')}"
    }
    val fb = tags.optString("contact:facebook", "").trim()
    if (fb.isNotBlank()) {
        return if (fb.startsWith("http", true)) fb else "https://facebook.com/${fb.trimStart('@')}"
    }
    return ""
}

private fun normalizeHttpsMapsUrl(url: String): String {
    return if (url.startsWith("http://", ignoreCase = true)) {
        "https://" + url.substring(7)
    } else {
        url
    }
}

private fun extractBestPhone(text: String): String {
    val telHref = TEL_HREF_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
    if (!telHref.isNullOrBlank() && telHref.count(Char::isDigit) >= 7) {
        return decodeHtmlEntities(telHref)
    }
    return text.lines()
        .flatMap { line ->
            val cleaned = line.replace(PHONE_PREFIX_REGEX, "")
            PHONE_REGEX.findAll(cleaned).map { it.value.trim() }
        }
        .firstOrNull { candidate ->
            val digits = candidate.count(Char::isDigit)
            val looksLikePhone = candidate.contains('+') || candidate.contains('-') ||
                candidate.contains('(') || candidate.contains(' ')
            digits in 7..15 && looksLikePhone
        }
        .orEmpty()
}

private fun extractBestEmail(text: String): String {
    return EMAIL_REGEX.findAll(text)
        .map { it.value.trim() }
        .firstOrNull { email ->
            val domain = email.substringAfter('@', "").lowercase()
            domain.isNotBlank() &&
                domain !in IGNORED_EMAIL_DOMAINS &&
                !domain.endsWith(".png") &&
                !domain.endsWith(".jpg") &&
                !domain.endsWith(".webp")
        }
        .orEmpty()
}

private fun decodeHtmlEntities(raw: String): String {
    return raw
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&#x2F;", "/")
}

fun extractDetailsFromMapsHtml(html: String): ParsedMapsUrlInfo {
    if (html.isBlank()) return ParsedMapsUrlInfo(name = "", lat = null, lon = null, cleanUrl = "")

    val ogTitleRaw = decodeHtmlEntities(
        OG_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: HTML_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: ""
    )
    val ogDescRaw = decodeHtmlEntities(
        OG_DESC_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: ITEMPROP_DESC_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: ""
    )

    var name = cleanGoogleMapsTitle(ogTitleRaw.substringBefore(" · ").trim())
    var address = ogTitleRaw.substringAfter(" · ", "").trim()
        .takeIf { it.isNotBlank() && it != name && !it.equals("Google Maps", true) }
        .orEmpty()
    var category = ""
    var rating = ""
    var hours = ""

    if (ogDescRaw.isNotBlank() && !ogDescRaw.contains("Find local businesses", ignoreCase = true)) {
        val parts = ogDescRaw.split('·').map { it.trim() }.filter { it.isNotBlank() }
        if (parts.isNotEmpty() && name.isBlank()) {
            name = cleanGoogleMapsTitle(parts.first())
        }
        parts.forEach { part ->
            when {
                rating.isBlank() && RATING_REGEX.containsMatchIn(part) -> {
                    val m = RATING_REGEX.find(part)
                    rating = m?.let { "${it.groupValues[1]} (${it.groupValues[2]})" }.orEmpty()
                }
                hours.isBlank() && HOURS_HINT_REGEX.containsMatchIn(part) -> {
                    hours = part
                }
                address.isBlank() && (part.any(Char::isDigit) || part.contains(',')) && !part.startsWith("$") -> {
                    address = part
                }
                category.isBlank() && !part.startsWith("$") && !part.contains("★") &&
                    !part.equals(name, true) && part.length in 2..40 && !part.any(Char::isDigit) -> {
                    category = part
                }
            }
        }
    }

    val phone = extractBestPhone(html)
    val email = extractBestEmail(html)
    val website = WEBSITE_REGEX.findAll(html)
        .map { it.value.trimEnd('.', ',', ';', '"', '\'') }
        .firstOrNull { candidate ->
            val lower = candidate.lowercase()
            IGNORED_WEB_HOSTS.none { blocked -> lower.contains(blocked) } &&
                !lower.endsWith(".js") &&
                !lower.endsWith(".css") &&
                !lower.endsWith(".png") &&
                !lower.endsWith(".svg")
        }
        .orEmpty()

    return ParsedMapsUrlInfo(
        name = name,
        lat = null,
        lon = null,
        cleanUrl = "",
        phone = phone,
        email = email,
        address = address,
        website = website,
        category = category,
        rating = rating,
        hours = hours,
    )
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
        val phone = extractBestPhone(block)
        val email = extractBestEmail(block)

        val emailDomain = email.substringAfter('@', "").lowercase()
        val rawWebsite = WEBSITE_REGEX.findAll(block)
            .map { it.value.trimEnd('.', ',', ';') }
            .firstOrNull { candidate ->
                val lower = candidate.lowercase()
                !lower.contains("google.com/maps") && !lower.contains("maps.app.goo.gl")
            }
            ?: BARE_DOMAIN_REGEX.findAll(block)
                .map { it.value.trimEnd('.', ',', ';') }
                .firstOrNull { candidate ->
                    val lower = candidate.lowercase()
                    lower != emailDomain && !block.contains("@$lower", ignoreCase = true)
                }
        val website = rawWebsite?.let {
            if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "https://$it"
        }.orEmpty()

        val nameLine = lines.firstOrNull { ln ->
            !ln.startsWith("http", true) &&
                !ln.matches(Regex("^[1-5]\\.\\d.*")) &&
                ln.length >= 2 &&
                !ln.equals("Directions", true) &&
                !ln.equals("Save", true) &&
                !ln.equals("Share", true) &&
                !ln.equals("Website", true) &&
                !ln.equals("Call", true)
        }.orEmpty()
        if (nameLine.isBlank()) return

        var category = ""
        var address = ""
        var hours = ""
        var contact = ""

        lines.forEach { ln ->
            if (ln == nameLine) return@forEach

            val contactMatch = CONTACT_PREFIX_REGEX.find(ln)
            if (contactMatch != null && contact.isBlank()) {
                contact = contactMatch.groupValues[1].trim()
                return@forEach
            }

            val firstSegment = ln.substringBefore('·').substringBefore('⋅').trim()
            if (HOURS_HINT_REGEX.matches(firstSegment) && !ln.contains('$') && !RATING_REGEX.containsMatchIn(ln)) {
                if (hours.isBlank()) hours = ln
            } else if (ln.contains('·') || ln.contains('⋅')) {
                val parts = ln.split('·', '⋅').map { it.trim() }.filter { it.isNotBlank() }
                parts.forEach { part ->
                    when {
                        HOURS_HINT_REGEX.containsMatchIn(part) && hours.isBlank() -> hours = part
                        !part.contains('$') && !part.matches(Regex("^[1-5]\\.\\d.*")) &&
                            (part.any(Char::isDigit) || part.contains(',')) && address.isBlank() -> address = part
                        !part.contains('$') && !part.matches(Regex("^[1-5]\\.\\d.*")) &&
                            !part.any(Char::isDigit) && category.isBlank() -> category = part
                    }
                }
            } else if (address.isBlank() && (ln.contains(',') || ln.any(Char::isDigit)) &&
                (phone.isBlank() || !ln.contains(phone)) &&
                !ln.startsWith("http", true) && !ln.contains('@')
            ) {
                address = ln
            } else if (category.isBlank() && ln.length in 3..40 && !ln.any(Char::isDigit) &&
                !ln.startsWith("http", true) && !ln.contains('@') && ln != rawWebsite
            ) {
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
                    contact = contact,
                    phone = phone,
                    email = email,
                    address = address,
                    website = website,
                    rating = rating,
                    hours = hours,
                    mapsUrl = "https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode("$nameLine $address", "UTF-8")}",
                    selected = true,
                )
            )
        }
    }

    blocks.forEachIndexed { idx, block -> parseBlock(block, idx) }
    return results
}
