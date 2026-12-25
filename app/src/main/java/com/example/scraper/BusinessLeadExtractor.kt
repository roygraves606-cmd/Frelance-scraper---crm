package com.example.scraper

import android.util.Log
import com.example.data.ScrapedPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAG = "BusinessLeadExtractor"
private const val USER_AGENT = "FreelanceCRM-Android/1.0 (business lead extractor)"

private val OVERPASS_ENDPOINTS = listOf(
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
)

private val URL_REGEX = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
private val PHONE_REGEX = Regex("(?:\\+?\\d{1,3}[\\s.\\-]?)?(?:\\(?\\d{2,5}\\)?[\\s.\\-]?)?\\d{3,5}[\\s.\\-]?\\d{3,5}")
private val TEL_HREF_REGEX = Regex("href=[\"']tel:([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val MAILTO_HREF_REGEX = Regex("href=[\"']mailto:([^\"'?]+)", RegexOption.IGNORE_CASE)
private val JSON_TELEPHONE_REGEX = Regex("\"(?:telephone|phone)\"\\s*:\\s*\"([^\"]{7,25})\"", RegexOption.IGNORE_CASE)
private val EMAIL_REGEX = Regex("[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}")
private val WEBSITE_REGEX = Regex("(?:https?://|www\\.)[a-zA-Z0-9\\-]+(?:\\.[a-zA-Z0-9\\-]+)+(?:/[^\\s<>\"']*)?", RegexOption.IGNORE_CASE)
private val BARE_DOMAIN_REGEX = Regex("\\b[a-zA-Z0-9\\-]+\\.(?:com|net|org|io|co|biz|shop|store|studio|design|info|uk|ca|au|in|us|de|fr)\\b(?:/[^\\s<>\"']*)?", RegexOption.IGNORE_CASE)
private val RATING_REGEX = Regex("([1-5]\\.\\d)\\s*(?:stars?|★)?\\s*\\(([\\d,]+)\\)", RegexOption.IGNORE_CASE)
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
private val SCRIPT_STYLE_REGEX = Regex("<(?:script|style|noscript)[^>]*>[\\s\\S]*?</(?:script|style|noscript)>", RegexOption.IGNORE_CASE)
private val HTML_TAG_REGEX = Regex("<[^>]+>")

private val IGNORED_EMAIL_DOMAINS = setOf("google.com", "gstatic.com", "googleapis.com", "schema.org", "w3.org", "example.com", "sentry.io", "wixpress.com")
private val IGNORED_WEB_HOSTS = listOf(
    "google.com", "goo.gl", "gstatic.com", "googleapis.com", "googleusercontent.com",
    "ggpht.com", "g.co", "schema.org", "w3.org", "android.com", "apple.com", "youtube.com",
)
private val SOCIAL_ONLY_HOSTS = listOf("instagram.com", "facebook.com", "fb.com", "twitter.com", "x.com", "linkedin.com")

private val CITY_ALIASES: Map<String, List<String>> = mapOf(
    "pondycherry" to listOf("Puducherry", "Pondicherry"),
    "pondicherry" to listOf("Puducherry", "Pondicherry"),
    "pondy" to listOf("Puducherry", "Pondicherry"),
    "bangalore" to listOf("Bengaluru", "Bangalore"),
    "bombay" to listOf("Mumbai", "Bombay"),
    "madras" to listOf("Chennai", "Madras"),
    "calcutta" to listOf("Kolkata", "Calcutta"),
    "trivandrum" to listOf("Thiruvananthapuram", "Trivandrum"),
    "cochin" to listOf("Kochi", "Cochin"),
    "vizag" to listOf("Visakhapatnam", "Vizag"),
    "baroda" to listOf("Vadodara", "Baroda"),
    "mysore" to listOf("Mysuru", "Mysore"),
    "gurgaon" to listOf("Gurugram", "Gurgaon"),
    "ooty" to listOf("Udhagamandalam", "Ooty"),
    "poona" to listOf("Pune", "Poona"),
    "benares" to listOf("Varanasi", "Benares"),
    "allahabad" to listOf("Prayagraj", "Allahabad"),
    "mangalore" to listOf("Mangaluru", "Mangalore"),
    "calicut" to listOf("Kozhikode", "Calicut"),
    "trichur" to listOf("Thrissur", "Trichur"),
    "quilon" to listOf("Kollam", "Quilon"),
    "tanjore" to listOf("Thanjavur", "Tanjore"),
    "trichy" to listOf("Tiruchirappalli", "Trichy"),
    "tuticorin" to listOf("Thoothukudi", "Tuticorin"),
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
    "gym" to listOf("leisure" to "fitness_centre", "amenity" to "gym", "sport" to "fitness"),
    "fitness" to listOf("leisure" to "fitness_centre", "amenity" to "gym", "sport" to "fitness"),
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

private val NICHE_SYNONYMS: Map<String, List<String>> = mapOf(
    "gym" to listOf("gym", "fitness", "crossfit", "workout", "barbell", "strength", "muscle", "iron", "pilates", "zumba", "cult", "slam", "gold's", "anytime"),
    "fitness" to listOf("gym", "fitness", "crossfit", "workout", "barbell", "strength", "pilates", "zumba"),
    "bakery" to listOf("bakery", "bakers", "bake", "cake", "pastry", "bread", "confectionery"),
    "bakeries" to listOf("bakery", "bakers", "bake", "cake", "pastry", "bread"),
    "coffee" to listOf("coffee", "cafe", "roaster", "espresso", "tea", "bistro"),
    "cafe" to listOf("cafe", "coffee", "roaster", "espresso", "bistro"),
    "dental" to listOf("dental", "dentist", "orthodont", "tooth", "teeth", "smile"),
    "salon" to listOf("salon", "saloon", "hair", "beauty", "parlour", "parlor", "unisex", "grooming"),
    "restaurant" to listOf("restaurant", "kitchen", "bistro", "dhaba", "dining", "grill", "biryani", "foods"),
    "plumber" to listOf("plumb", "pipe", "sanitary", "hardware"),
    "auto" to listOf("auto", "motor", "garage", "car", "service", "workshop"),
)

private val GYM_NEGATIVE_WORDS = listOf(
    "cricket", "football", "soccer", "badminton", "tennis", "swimming", "pool",
    "basketball", "volleyball", "skating", "karate", "taekwondo", "chess",
    "stadium", "playground", "park", "ground", "academy", "school", "college",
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

private data class AreaBox(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
    val centerLat: Double,
    val centerLon: Double,
    val resolvedLabel: String,
    val shortCity: String,
)

private data class CandidatePlace(
    val place: ScrapedPlace,
    val lat: Double? = null,
    val lon: Double? = null,
    val rawTypeTags: String = "",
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

    private val enrichmentClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Multi-source live directory extractor (Nominatim + Photon + Overpass + business website contact lookup).
     */
    suspend fun searchBusinesses(
        nicheQuery: String,
        cityOrArea: String,
        limit: Int = 30,
    ): Result<ExtractionOutcome> = withContext(Dispatchers.IO) {
        try {
            val niche = nicheQuery.trim()
            val location = cityOrArea.trim()
            require(niche.isNotBlank()) { "Enter a business type (e.g. Bakeries, Gyms, Dental clinics)." }
            require(location.isNotBlank()) { "Enter a city or area (e.g. Puducherry, India or Chennai)." }

            // 1. Geocode the city/area with typo normalization + multi-provider fallback
            val bbox = geocodeArea(location)
                ?: return@withContext Result.failure(
                    IllegalStateException("Could not find location \"$location\". Try checking spelling or adding state/country.")
                )

            // 2. Query Overpass, Photon, and bounded Nominatim in parallel for broader & more accurate results
            val (overpassCandidates, photonCandidates, nomCandidates) = coroutineScope {
                val overpassDeferred = async {
                    runCatching { queryOverpass(niche, bbox, (limit * 2).coerceAtMost(80)) }
                        .onFailure { Log.w(TAG, "Overpass query failed", it) }
                        .getOrDefault(emptyList())
                }
                val photonDeferred = async {
                    runCatching { queryPhotonSearch(niche, bbox, limit = 30) }
                        .onFailure { Log.w(TAG, "Photon query failed", it) }
                        .getOrDefault(emptyList())
                }
                val nomDeferred = async {
                    runCatching { queryNominatimSearchBounded(niche, bbox, limit = 25) }
                        .onFailure { Log.w(TAG, "Nominatim bounded search failed", it) }
                        .getOrDefault(emptyList())
                }
                Triple(overpassDeferred.await(), photonDeferred.await(), nomDeferred.await())
            }

            // 3. Merge, filter by distance to resolved city, score relevance, and deduplicate
            val mergedByKey = LinkedHashMap<String, CandidatePlace>()
            val allRaw = overpassCandidates + photonCandidates + nomCandidates

            allRaw.forEach { candidate ->
                val distKm = if (candidate.lat != null && candidate.lon != null) {
                    haversineKm(bbox.centerLat, bbox.centerLon, candidate.lat, candidate.lon)
                } else null
                if (distKm != null && distKm > 22.0) return@forEach

                val score = computeBusinessRelevanceScore(
                    name = candidate.place.name,
                    category = candidate.place.category,
                    rawTypeTags = candidate.rawTypeTags,
                    niche = niche,
                    hasPhone = candidate.place.phone.isNotBlank(),
                    hasEmail = candidate.place.email.isNotBlank(),
                    hasWebsite = candidate.place.website.isNotBlank(),
                    hasStreetAddress = candidate.place.address.isNotBlank(),
                    distanceKm = distKm,
                )
                if (score <= -5) return@forEach

                val key = normalizeNameKey(candidate.place.name)
                if (key.isBlank()) return@forEach
                val existing = mergedByKey[key]
                mergedByKey[key] = if (existing == null) candidate else mergeCandidates(existing, candidate)
            }

            if (mergedByKey.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "No matching businesses found in ${bbox.resolvedLabel} from open directories. Tap \"Search in Google Maps\" below to grab Google-Maps-only listings."
                    )
                )
            }

            // 4. Fill missing addresses with resolved locality & rebuild Google Maps verify links by business name + area
            val preRanked = mergedByKey.values
                .map { cand ->
                    val effectiveAddress = cand.place.address.ifBlank { bbox.resolvedLabel }
                    val verifyUrl = buildGoogleMapsVerifyUrl(
                        name = cand.place.name,
                        address = effectiveAddress,
                        fallbackCity = bbox.resolvedLabel,
                    )
                    cand.copy(
                        place = cand.place.copy(
                            address = effectiveAddress,
                            mapsUrl = verifyUrl,
                        )
                    )
                }
                .sortedByDescending { cand ->
                    val distKm = if (cand.lat != null && cand.lon != null) {
                        haversineKm(bbox.centerLat, bbox.centerLon, cand.lat, cand.lon)
                    } else null
                    computeBusinessRelevanceScore(
                        name = cand.place.name,
                        category = cand.place.category,
                        rawTypeTags = cand.rawTypeTags,
                        niche = niche,
                        hasPhone = cand.place.phone.isNotBlank(),
                        hasEmail = cand.place.email.isNotBlank(),
                        hasWebsite = cand.place.website.isNotBlank(),
                        hasStreetAddress = cand.place.address != bbox.resolvedLabel && cand.place.address.isNotBlank(),
                        distanceKm = distKm,
                    )
                }
                .take(limit)

            // 5. Enrich top results that have a website URL but missing phone/email
            val enriched = enrichPlacesFromWebsites(preRanked.map { it.place }, maxSitesToFetch = 8)

            val withContacts = enriched.count { it.phone.isNotBlank() || it.email.isNotBlank() }
            Result.success(
                ExtractionOutcome(
                    places = enriched,
                    sourceLabel = "Found ${enriched.size} businesses in ${bbox.resolvedLabel} ($withContacts with phone/email)",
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
                    enriched = runCatching { queryNominatimSearchRaw(query, limit = 3).firstOrNull()?.place }.getOrNull()
                }

                val finalName = parsedName.ifBlank { enriched?.name.orEmpty() }.ifBlank { "Google Maps Business" }
                val finalAddress = parsedAddress.ifBlank { enriched?.address.orEmpty() }
                var finalPhone = parsedPhone.ifBlank { enriched?.phone.orEmpty() }
                var finalEmail = parsedEmail.ifBlank { enriched?.email.orEmpty() }
                val finalWebsite = parsedWebsite.ifBlank { enriched?.website.orEmpty() }
                val finalCategory = parsedCategory.ifBlank { enriched?.category.orEmpty() }
                val finalRating = parsedRating.ifBlank { enriched?.rating.orEmpty() }
                val finalHours = parsedHours.ifBlank { enriched?.hours.orEmpty() }
                val finalContact = parsedContact.ifBlank { enriched?.contact.orEmpty() }

                if ((finalPhone.isBlank() || finalEmail.isBlank()) && finalWebsite.isNotBlank()) {
                    val siteContacts = fetchWebsiteContacts(finalWebsite)
                    if (finalPhone.isBlank()) finalPhone = siteContacts.first
                    if (finalEmail.isBlank()) finalEmail = siteContacts.second
                }

                val mapsUrl = resolvedUrl.takeIf { it.contains("/maps/place/", ignoreCase = true) }
                    ?: buildGoogleMapsVerifyUrl(finalName, finalAddress)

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

    private suspend fun enrichPlacesFromWebsites(
        places: List<ScrapedPlace>,
        maxSitesToFetch: Int,
    ): List<ScrapedPlace> = coroutineScope {
        val semaphore = Semaphore(4)
        val targets = places.withIndex()
            .filter { (_, p) ->
                (p.phone.isBlank() || p.email.isBlank()) &&
                    p.website.isNotBlank() &&
                    SOCIAL_ONLY_HOSTS.none { p.website.contains(it, ignoreCase = true) }
            }
            .take(maxSitesToFetch)
            .associate { (idx, p) ->
                idx to async {
                    semaphore.withPermit {
                        fetchWebsiteContacts(p.website)
                    }
                }
            }

        places.mapIndexed { idx, place ->
            val job = targets[idx] ?: return@mapIndexed place
            val (foundPhone, foundEmail) = runCatching { job.await() }.getOrDefault("" to "")
            place.copy(
                phone = place.phone.ifBlank { foundPhone },
                email = place.email.ifBlank { foundEmail },
            )
        }
    }

    private fun fetchWebsiteContacts(websiteUrl: String): Pair<String, String> {
        return try {
            val req = Request.Builder()
                .url(websiteUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .build()
            enrichmentClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return "" to ""
                val html = resp.body?.string()?.take(200_000).orEmpty()
                val phone = extractBestPhone(html)
                val email = extractBestEmail(html)
                phone to email
            }
        } catch (_: Exception) {
            "" to ""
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
                body = resp.body?.string()?.take(350_000).orEmpty()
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

    private fun geocodeArea(location: String): AreaBox? {
        val candidates = buildLocationQueryCandidates(location)

        // 1. Try Nominatim with ranked place types (prefer city/town/administrative over stray road/village)
        for (candidate in candidates.take(4)) {
            val nom = runCatching { geocodeViaNominatim(candidate) }.getOrNull()
            if (nom != null) return nom
        }

        // 2. Fallback to Photon (handles fuzzy spelling typos like "Pondycherry" -> "Puducherry")
        for (candidate in candidates.take(4)) {
            val photon = runCatching { geocodeViaPhoton(candidate) }.getOrNull()
            if (photon != null) return photon
        }

        // 3. Fallback to Open-Meteo fuzzy city geocoding
        for (candidate in candidates.take(3)) {
            val om = runCatching { geocodeViaOpenMeteo(candidate) }.getOrNull()
            if (om != null) return om
        }

        return null
    }

    private fun geocodeViaNominatim(query: String): AreaBox? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=6&q=$encoded"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val arr = JSONArray(resp.body?.string().orEmpty())
            if (arr.length() == 0) return null

            var bestObj: JSONObject? = null
            var bestRank = Int.MIN_VALUE
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val category = obj.optString("category", "")
                val type = obj.optString("type", "")
                val importance = obj.optDouble("importance", 0.0)
                val rank = when {
                    type in listOf("city", "administrative", "municipality", "town", "state_district") -> 100
                    category == "boundary" || category == "place" -> 70
                    type in listOf("suburb", "district", "county") -> 50
                    else -> 10
                } + (importance * 30).toInt()
                if (rank > bestRank) {
                    bestRank = rank
                    bestObj = obj
                }
            }
            val obj = bestObj ?: return null
            val lat = obj.optString("lat").toDoubleOrNull() ?: return null
            val lon = obj.optString("lon").toDoubleOrNull() ?: return null
            val bb = obj.optJSONArray("boundingbox")
            val rawS = bb?.optString(0)?.toDoubleOrNull() ?: (lat - 0.08)
            val rawN = bb?.optString(1)?.toDoubleOrNull() ?: (lat + 0.08)
            val rawW = bb?.optString(2)?.toDoubleOrNull() ?: (lon - 0.08)
            val rawE = bb?.optString(3)?.toDoubleOrNull() ?: (lon + 0.08)
            val addr = obj.optJSONObject("address")
            val shortCity = listOf(
                addr?.optString("city"),
                addr?.optString("town"),
                addr?.optString("state_district"),
                obj.optString("name"),
            ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
                .ifBlank { query.substringBefore(',').trim() }
            val state = addr?.optString("state")?.trim().orEmpty()
            val country = addr?.optString("country")?.trim().orEmpty()
            val resolvedLabel = listOf(shortCity, state.ifBlank { country })
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
                .ifBlank { shortCity }

            return buildClampedAreaBox(lat, lon, rawS, rawN, rawW, rawE, resolvedLabel, shortCity)
        }
    }

    private fun geocodeViaPhoton(query: String): AreaBox? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://photon.komoot.io/api/?q=$encoded&limit=6&lang=en"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val features = JSONObject(resp.body?.string().orEmpty()).optJSONArray("features") ?: return null
            if (features.length() == 0) return null

            var chosen: JSONObject? = null
            for (i in 0 until features.length()) {
                val feat = features.optJSONObject(i) ?: continue
                val props = feat.optJSONObject("properties") ?: continue
                val type = props.optString("type", "")
                if (type in listOf("city", "town", "district", "state", "county")) {
                    chosen = feat
                    break
                }
                if (chosen == null) chosen = feat
            }
            val feat = chosen ?: return null
            val coords = feat.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
            val lon = coords.optDouble(0).takeIf { !it.isNaN() } ?: return null
            val lat = coords.optDouble(1).takeIf { !it.isNaN() } ?: return null
            val props = feat.optJSONObject("properties")
            val extent = props?.optJSONArray("extent") // [minLon, maxLat, maxLon, minLat]
            val rawW = extent?.optDouble(0)?.takeIf { !it.isNaN() } ?: (lon - 0.08)
            val rawN = extent?.optDouble(1)?.takeIf { !it.isNaN() } ?: (lat + 0.08)
            val rawE = extent?.optDouble(2)?.takeIf { !it.isNaN() } ?: (lon + 0.08)
            val rawS = extent?.optDouble(3)?.takeIf { !it.isNaN() } ?: (lat - 0.08)

            val shortCity = listOf(
                props?.optString("city"),
                props?.optString("name"),
                props?.optString("district"),
            ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
                .ifBlank { query.substringBefore(',').trim() }
            val stateOrCountry = listOf(props?.optString("state"), props?.optString("country"))
                .firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
            val resolvedLabel = listOf(shortCity, stateOrCountry)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")

            return buildClampedAreaBox(lat, lon, rawS, rawN, rawW, rawE, resolvedLabel, shortCity)
        }
    }

    private fun geocodeViaOpenMeteo(query: String): AreaBox? {
        val cityOnly = query.substringBefore(',').trim()
        if (cityOnly.isBlank()) return null
        val encoded = URLEncoder.encode(cityOnly, "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=5&language=en&format=json"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val results = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: return null
            if (results.length() == 0) return null
            val countryHint = query.substringAfter(',', "").trim().lowercase()
            var chosen = results.optJSONObject(0) ?: return null
            if (countryHint.isNotBlank()) {
                for (i in 0 until results.length()) {
                    val item = results.optJSONObject(i) ?: continue
                    val country = item.optString("country", "").lowercase()
                    val admin1 = item.optString("admin1", "").lowercase()
                    if (country.contains(countryHint) || admin1.contains(countryHint)) {
                        chosen = item
                        break
                    }
                }
            }
            val lat = chosen.optDouble("latitude").takeIf { !it.isNaN() } ?: return null
            val lon = chosen.optDouble("longitude").takeIf { !it.isNaN() } ?: return null
            val shortCity = chosen.optString("name", cityOnly).trim().ifBlank { cityOnly }
            val state = chosen.optString("admin1", "").trim()
            val country = chosen.optString("country", "").trim()
            val resolvedLabel = listOf(shortCity, state.ifBlank { country })
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")

            return buildClampedAreaBox(
                lat = lat,
                lon = lon,
                rawS = lat - 0.08,
                rawN = lat + 0.08,
                rawW = lon - 0.08,
                rawE = lon + 0.08,
                resolvedLabel = resolvedLabel,
                shortCity = shortCity,
            )
        }
    }

    private fun buildClampedAreaBox(
        lat: Double,
        lon: Double,
        rawS: Double,
        rawN: Double,
        rawW: Double,
        rawE: Double,
        resolvedLabel: String,
        shortCity: String,
    ): AreaBox {
        val maxSpan = 0.18
        val minSpan = 0.08
        val s = when {
            rawN - rawS > maxSpan -> lat - maxSpan / 2
            rawN - rawS < minSpan -> lat - minSpan / 2
            else -> rawS
        }
        val n = when {
            rawN - rawS > maxSpan -> lat + maxSpan / 2
            rawN - rawS < minSpan -> lat + minSpan / 2
            else -> rawN
        }
        val w = when {
            rawE - rawW > maxSpan -> lon - maxSpan / 2
            rawE - rawW < minSpan -> lon - minSpan / 2
            else -> rawW
        }
        val e = when {
            rawE - rawW > maxSpan -> lon + maxSpan / 2
            rawE - rawW < minSpan -> lon + minSpan / 2
            else -> rawE
        }
        return AreaBox(
            south = s,
            west = w,
            north = n,
            east = e,
            centerLat = lat,
            centerLon = lon,
            resolvedLabel = resolvedLabel,
            shortCity = shortCity,
        )
    }

    private fun queryOverpass(niche: String, box: AreaBox, limit: Int): List<CandidatePlace> {
        val lower = niche.lowercase()
        val matchedTags = NICHE_TO_OSM_TAGS.entries
            .filter { lower.contains(it.key) }
            .flatMap { it.value }
            .distinct()

        val synonymTerms = buildNicheRegexTerms(niche)
        val nameRegex = synonymTerms.joinToString("|")
        val aroundClause = "around:12000,${box.centerLat},${box.centerLon}"

        val clauses = buildString {
            matchedTags.take(4).forEach { (k, v) ->
                append("  nwr[\"$k\"=\"$v\"][\"name\"]($aroundClause);\n")
            }
            if (nameRegex.isNotBlank()) {
                append("  nwr[\"name\"~\"$nameRegex\",i]($aroundClause);\n")
            }
            if (matchedTags.isEmpty()) {
                val safeRaw = niche.replace(Regex("[^a-zA-Z0-9 ]"), "").trim()
                if (safeRaw.isNotBlank()) {
                    append("  nwr[\"shop\"~\"$safeRaw\",i][\"name\"]($aroundClause);\n")
                    append("  nwr[\"office\"~\"$safeRaw\",i][\"name\"]($aroundClause);\n")
                    append("  nwr[\"craft\"~\"$safeRaw\",i][\"name\"]($aroundClause);\n")
                }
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
                    val parsed = parseOverpassElements(elements, box.resolvedLabel)
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (e: Exception) {
                Log.w(TAG, "Overpass endpoint $endpoint failed: ${e.message}")
            }
        }
        return emptyList()
    }

    private fun queryPhotonSearch(niche: String, box: AreaBox, limit: Int): List<CandidatePlace> {
        val q = "$niche ${box.shortCity}".trim()
        val encoded = URLEncoder.encode(q, "UTF-8")
        val url = "https://photon.komoot.io/api/?q=$encoded&lat=${box.centerLat}&lon=${box.centerLon}&limit=$limit&lang=en"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val features = JSONObject(resp.body?.string().orEmpty()).optJSONArray("features") ?: return emptyList()
            val out = mutableListOf<CandidatePlace>()
            for (i in 0 until features.length()) {
                val feat = features.optJSONObject(i) ?: continue
                val props = feat.optJSONObject("properties") ?: continue
                val name = props.optString("name", "").trim()
                if (name.isBlank()) continue
                val coords = feat.optJSONObject("geometry")?.optJSONArray("coordinates")
                val lon = coords?.optDouble(0)?.takeIf { !it.isNaN() }
                val lat = coords?.optDouble(1)?.takeIf { !it.isNaN() }
                val street = listOf(props.optString("housenumber", ""), props.optString("street", ""))
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                val locality = listOf(
                    props.optString("district", ""),
                    props.optString("locality", ""),
                    props.optString("city", ""),
                    props.optString("state", ""),
                ).map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString(", ")
                val address = listOf(street, locality).filter { it.isNotBlank() }.joinToString(", ")
                    .ifBlank { box.resolvedLabel }
                val osmValue = props.optString("osm_value", "").trim()
                val osmKey = props.optString("osm_key", "").trim()
                val category = osmValue.replace('_', ' ').replaceFirstChar { it.uppercase() }

                out.add(
                    CandidatePlace(
                        place = ScrapedPlace(
                            uid = "photon_${props.optLong("osm_id", i.toLong())}_${name.hashCode()}",
                            name = name,
                            category = category,
                            address = address,
                            mapsUrl = buildGoogleMapsVerifyUrl(name, address, box.resolvedLabel),
                            selected = true,
                        ),
                        lat = lat,
                        lon = lon,
                        rawTypeTags = "$osmKey $osmValue",
                    )
                )
            }
            return out
        }
    }

    private fun queryNominatimSearchBounded(niche: String, box: AreaBox, limit: Int): List<CandidatePlace> {
        val q = "$niche ${box.shortCity}".trim()
        val encoded = URLEncoder.encode(q, "UTF-8")
        val viewbox = "${box.west},${box.north},${box.east},${box.south}"
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&extratags=1&bounded=1&viewbox=$viewbox&limit=$limit&q=$encoded"
        return executeNominatimSearchUrl(url, fallbackCity = box.resolvedLabel)
    }

    private fun queryNominatimSearchRaw(query: String, limit: Int): List<CandidatePlace> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&extratags=1&limit=$limit&q=$encoded"
        return executeNominatimSearchUrl(url, fallbackCity = "")
    }

    private fun executeNominatimSearchUrl(url: String, fallbackCity: String): List<CandidatePlace> {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val arr = JSONArray(resp.body?.string().orEmpty())
            val out = mutableListOf<CandidatePlace>()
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
                val rawCategory = obj.optString("category", "")
                val rawType = obj.optString("type", "")
                val typeLabel = rawType.replace('_', ' ').replaceFirstChar { it.uppercase() }
                val address = obj.optString("display_name", "").substringAfter(',', "").trim()
                    .ifBlank { fallbackCity }
                out.add(
                    CandidatePlace(
                        place = ScrapedPlace(
                            uid = "nom_${obj.optLong("place_id", i.toLong())}",
                            name = name,
                            category = typeLabel,
                            contact = contact,
                            phone = phone,
                            email = email,
                            address = address,
                            website = website,
                            hours = hours,
                            mapsUrl = buildGoogleMapsVerifyUrl(name, address, fallbackCity),
                            selected = true,
                        ),
                        lat = lat,
                        lon = lon,
                        rawTypeTags = "$rawCategory $rawType",
                    )
                )
            }
            return out
        }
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
                    val best = parseOverpassElements(elements, "")
                        .maxByOrNull { (if (it.place.phone.isNotBlank()) 4 else 0) + (if (it.place.email.isNotBlank()) 2 else 0) }
                    if (best != null) return best.place
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun parseOverpassElements(elements: JSONArray, fallbackCity: String): List<CandidatePlace> {
        val list = mutableListOf<CandidatePlace>()
        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val tags = el.optJSONObject("tags") ?: continue
            val name = tags.optString("name", "").trim()
            if (name.isBlank()) continue

            val lat = el.optDouble("lat").takeIf { !it.isNaN() }
                ?: el.optJSONObject("center")?.optDouble("lat")?.takeIf { !it.isNaN() }
            val lon = el.optDouble("lon").takeIf { !it.isNaN() }
                ?: el.optJSONObject("center")?.optDouble("lon")?.takeIf { !it.isNaN() }

            val rawCategoryTokens = listOf("amenity", "shop", "craft", "office", "leisure", "tourism", "sport")
                .mapNotNull { key -> tags.optString(key, "").takeIf { it.isNotBlank() } }
            val category = rawCategoryTokens.firstOrNull()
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
                val locality = firstNonBlankTag(tags, "addr:neighbourhood", "addr:quarter", "addr:suburb", "addr:locality")
                val city = firstNonBlankTag(tags, "addr:city", "addr:town", "addr:village", "addr:district")
                val state = tags.optString("addr:state", "").trim()
                val postcode = tags.optString("addr:postcode", "").trim()
                val streetLine = listOf(house, street).filter { it.isNotBlank() }.joinToString(" ")
                val areaLine = listOf(locality, city, state, postcode)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(", ")
                val assembled = listOf(streetLine, areaLine).filter { it.isNotBlank() }.joinToString(", ")
                append(assembled.ifBlank { fallbackCity })
            }

            list.add(
                CandidatePlace(
                    place = ScrapedPlace(
                        uid = "osm_${el.optLong("id", i.toLong())}",
                        name = name,
                        category = category,
                        contact = contact,
                        phone = phone,
                        email = email,
                        address = address,
                        website = website,
                        hours = hours,
                        mapsUrl = buildGoogleMapsVerifyUrl(name, address, fallbackCity),
                        selected = true,
                    ),
                    lat = lat,
                    lon = lon,
                    rawTypeTags = rawCategoryTokens.joinToString(" "),
                )
            )
        }
        return list
    }

    private fun reverseEnrich(lat: Double, lon: Double, fallbackName: String): ScrapedPlace? {
        val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&addressdetails=1&extratags=1&lat=$lat&lon=$lon"
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val obj = JSONObject(resp.body?.string().orEmpty())
            val extra = obj.optJSONObject("extratags")
            val name = obj.optString("name", "").ifBlank { fallbackName }
            val address = obj.optString("display_name", "")
            return ScrapedPlace(
                uid = "rev_${obj.optLong("place_id", 0L)}",
                name = name,
                category = obj.optString("type", "").replace('_', ' ').replaceFirstChar { it.uppercase() },
                contact = extra?.let { firstNonBlankTag(it, "contact:person", "operator", "owner") }
                    ?.takeIf { !it.equals(name, ignoreCase = true) }
                    .orEmpty(),
                phone = extra?.let { extractOsmPhone(it) }.orEmpty(),
                email = extra?.let { firstNonBlankTag(it, "email", "contact:email") }.orEmpty(),
                address = address,
                website = extra?.let { extractOsmWebsite(it) }.orEmpty(),
                hours = extra?.optString("opening_hours", "")?.trim().orEmpty(),
                mapsUrl = buildGoogleMapsVerifyUrl(name, address),
                selected = true,
            )
        }
    }
}

private fun mergeCandidates(primary: CandidatePlace, secondary: CandidatePlace): CandidatePlace {
    val p1 = primary.place
    val p2 = secondary.place
    val bestAddress = when {
        p1.address.length >= p2.address.length -> p1.address
        else -> p2.address
    }
    return CandidatePlace(
        place = p1.copy(
            category = p1.category.ifBlank { p2.category },
            contact = p1.contact.ifBlank { p2.contact },
            phone = p1.phone.ifBlank { p2.phone },
            email = p1.email.ifBlank { p2.email },
            address = bestAddress,
            website = p1.website.ifBlank { p2.website },
            hours = p1.hours.ifBlank { p2.hours },
        ),
        lat = primary.lat ?: secondary.lat,
        lon = primary.lon ?: secondary.lon,
        rawTypeTags = "${primary.rawTypeTags} ${secondary.rawTypeTags}".trim(),
    )
}

fun normalizeLocationQuery(raw: String): String {
    return raw.trim()
        .replace(Regex("\\s*,\\s*"), ", ")
        .replace(Regex("\\s+"), " ")
}

fun buildLocationQueryCandidates(raw: String): List<String> {
    val normalized = normalizeLocationQuery(raw)
    if (normalized.isBlank()) return emptyList()

    val candidates = LinkedHashSet<String>()
    val firstSegment = normalized.substringBefore(',').trim()
    val remainder = normalized.substringAfter(',', "").trim()

    val firstLower = firstSegment.lowercase()
    val aliases = CITY_ALIASES.entries
        .firstOrNull { (alias, _) -> firstLower == alias }
        ?.value
        .orEmpty()

    if (aliases.isNotEmpty()) {
        aliases.forEach { canonical ->
            if (remainder.isNotBlank()) candidates.add("$canonical, $remainder")
            candidates.add(canonical)
            if (remainder.isBlank()) candidates.add("$canonical, India")
        }
    }

    candidates.add(normalized)
    if (remainder.isNotBlank() && firstSegment.isNotBlank()) {
        candidates.add(firstSegment)
    }

    return candidates.toList()
}

fun buildGoogleMapsVerifyUrl(
    name: String,
    address: String,
    fallbackCity: String = "",
): String {
    val cleanName = name.trim()
    val cleanLoc = address.trim().ifBlank { fallbackCity.trim() }
    val parts = buildList {
        if (cleanName.isNotBlank()) add(cleanName)
        if (cleanLoc.isNotBlank() && !cleanLoc.startsWith(cleanName, ignoreCase = true)) {
            add(cleanLoc)
        }
    }
    val query = parts.joinToString(", ").ifBlank { "business" }
    return "https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode(query, "UTF-8")}"
}

private fun buildNicheRegexTerms(niche: String): List<String> {
    val lower = niche.lowercase()
    val matchedSynonyms = NICHE_SYNONYMS.entries
        .filter { lower.contains(it.key) }
        .flatMap { it.value }
    val words = lower.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
    return (matchedSynonyms + words)
        .map { it.replace(Regex("[^a-zA-Z0-9' ]"), "").trim() }
        .filter { it.length >= 3 }
        .distinct()
        .take(10)
}

fun computeBusinessRelevanceScore(
    name: String,
    category: String,
    rawTypeTags: String = "",
    niche: String,
    hasPhone: Boolean,
    hasEmail: Boolean,
    hasWebsite: Boolean,
    hasStreetAddress: Boolean,
    distanceKm: Double?,
): Int {
    val nameLower = name.lowercase()
    val nicheLower = niche.lowercase()
    val synonyms = buildNicheRegexTerms(niche)
    val isGymSearch = nicheLower.contains("gym") || nicheLower.contains("fitness")

    var score = 0
    val nameMatchesNiche = synonyms.any { term -> nameLower.contains(term) }
    if (nameMatchesNiche) score += 10

    val tagAndCatLower = "${category.lowercase()} ${rawTypeTags.lowercase()}"
    if (tagAndCatLower.contains("fitness") || tagAndCatLower.contains("gym") ||
        synonyms.any { term -> tagAndCatLower.contains(term) }
    ) {
        score += 5
    }

    if (isGymSearch && !nameMatchesNiche) {
        if (GYM_NEGATIVE_WORDS.any { neg -> nameLower.contains(neg) }) {
            score -= 15
        }
    }

    if (hasPhone) score += 8
    if (hasEmail) score += 5
    if (hasWebsite) score += 4
    if (hasStreetAddress) score += 3
    if (distanceKm != null) {
        score += when {
            distanceKm <= 4.0 -> 4
            distanceKm <= 10.0 -> 2
            else -> 0
        }
    }
    return score
}

private fun normalizeNameKey(name: String): String {
    return name.lowercase().replace(Regex("[^a-z0-9]"), "")
}

private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
    return 2 * r * atan2(sqrt(a), sqrt(1 - a))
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

fun extractBestPhone(text: String): String {
    val telHref = TEL_HREF_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
    if (!telHref.isNullOrBlank() && telHref.count(Char::isDigit) >= 7) {
        return decodeHtmlEntities(telHref)
    }
    val jsonTel = JSON_TELEPHONE_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
    if (!jsonTel.isNullOrBlank() && jsonTel.count(Char::isDigit) in 7..15) {
        return decodeHtmlEntities(jsonTel)
    }

    val plainText = if (text.contains("<html", ignoreCase = true) || text.contains("<body", ignoreCase = true) || text.contains("<script", ignoreCase = true)) {
        text.replace(SCRIPT_STYLE_REGEX, " ")
            .replace(HTML_TAG_REGEX, "\n")
    } else {
        text
    }

    return plainText.lines()
        .flatMap { line ->
            val cleaned = line.replace(PHONE_PREFIX_REGEX, "")
            PHONE_REGEX.findAll(cleaned).map { it.value.trim() }
        }
        .firstOrNull { candidate ->
            isValidExtractedPhone(candidate)
        }
        .orEmpty()
}

private fun isValidExtractedPhone(candidate: String): Boolean {
    if (candidate.contains('.')) return false // avoid coords or decimals
    val digitsOnly = candidate.filter(Char::isDigit)
    val count = digitsOnly.length
    if (count !in 7..15) return false

    val hasFormatting = candidate.contains('+') || candidate.contains('-') ||
        candidate.contains('(') || candidate.contains(' ')
    if (hasFormatting) {
        // Avoid YYYY-MM-DD style dates
        if (candidate.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) return false
        return true
    }

    // Accept unformatted Indian 10-digit mobile numbers & 0-prefixed STD landlines & 91-prefixed mobiles
    return digitsOnly.matches(Regex("^[6-9]\\d{9}$")) ||
        digitsOnly.matches(Regex("^0\\d{9,10}$")) ||
        digitsOnly.matches(Regex("^91[6-9]\\d{9}$"))
}

private fun extractBestEmail(text: String): String {
    val mailto = MAILTO_HREF_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
    if (!mailto.isNullOrBlank()) {
        val domain = mailto.substringAfter('@', "").lowercase()
        if (domain.isNotBlank() && domain !in IGNORED_EMAIL_DOMAINS) {
            return mailto
        }
    }
    return EMAIL_REGEX.findAll(text)
        .map { it.value.trim() }
        .firstOrNull { email ->
            val domain = email.substringAfter('@', "").lowercase()
            domain.isNotBlank() &&
                domain !in IGNORED_EMAIL_DOMAINS &&
                !domain.endsWith(".png") &&
                !domain.endsWith(".jpg") &&
                !domain.endsWith(".webp") &&
                !domain.endsWith(".svg")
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
                address.isBlank() && (part.any(Char::isDigit) || part.contains(',')) && !part.startsWith("$") && !part.startsWith("₹") -> {
                    address = part
                }
                category.isBlank() && !part.startsWith("$") && !part.startsWith("₹") && !part.contains("★") &&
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
            if (HOURS_HINT_REGEX.matches(firstSegment) && !ln.contains('$') && !ln.contains('₹') && !RATING_REGEX.containsMatchIn(ln)) {
                if (hours.isBlank()) hours = ln
            } else if (ln.contains('·') || ln.contains('⋅')) {
                val parts = ln.split('·', '⋅').map { it.trim() }.filter { it.isNotBlank() }
                parts.forEach { part ->
                    when {
                        HOURS_HINT_REGEX.containsMatchIn(part) && hours.isBlank() -> hours = part
                        !part.contains('$') && !part.contains('₹') && !part.matches(Regex("^[1-5]\\.\\d.*")) &&
                            (part.any(Char::isDigit) || part.contains(',')) && address.isBlank() -> address = part
                        !part.contains('$') && !part.contains('₹') && !part.matches(Regex("^[1-5]\\.\\d.*")) &&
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
                    mapsUrl = buildGoogleMapsVerifyUrl(nameLine, address),
                    selected = true,
                )
            )
        }
    }

    blocks.forEachIndexed { idx, block -> parseBlock(block, idx) }
    return results
}
