package com.example.ui

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.GeminiCrmService
import com.example.ai.OutreachChannel
import com.example.data.Lead
import com.example.data.LeadDraft
import com.example.data.LeadFilter
import com.example.data.LeadRepository
import com.example.data.LeadStatus
import com.example.data.ScrapedPlace
import com.example.ocr.MlKitCardScanner
import com.example.scraper.BusinessLeadExtractor
import com.example.scraper.parsePastedGoogleMapsText
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "CrmViewModel"
private const val STOP_TIMEOUT_MILLIS = 5000L

sealed interface LeadsUiState {
    data object Loading : LeadsUiState
    data class Success(
        val allLeads: List<Lead>,
        val filteredLeads: List<Lead>,
        val filterCounts: Map<LeadFilter, Int>,
        val overdueCount: Int,
    ) : LeadsUiState

    data class Error(val message: String) : LeadsUiState
}

sealed interface ScanUiState {
    data object Idle : ScanUiState
    data object Scanning : ScanUiState
    data class Error(val message: String) : ScanUiState
}

sealed interface PitchUiState {
    data object Idle : PitchUiState
    data object Loading : PitchUiState
    data class Streaming(val text: String) : PitchUiState
    data class Success(val text: String) : PitchUiState
    data class Error(val message: String) : PitchUiState
}

sealed interface PipelineAiState {
    data object Idle : PipelineAiState
    data object Loading : PipelineAiState
    data class Streaming(val text: String) : PipelineAiState
    data class Success(val text: String) : PipelineAiState
    data class Error(val message: String) : PipelineAiState
}

enum class ExtractorMode(val label: String) {
    SEARCH("Directory"),
    MAPS_LINK("Maps Link"),
    PASTE_TEXT("Paste Text"),
}

data class ScraperUiState(
    val mode: ExtractorMode = ExtractorMode.SEARCH,
    val nicheQuery: String = "Bakeries",
    val cityQuery: String = "Austin, TX",
    val mapsLinkInput: String = "",
    val pasteTextInput: String = "",
    val defaultServiceOffered: String = "",
    val isExtracting: Boolean = false,
    val isImporting: Boolean = false,
    val extractedPlaces: List<ScrapedPlace> = emptyList(),
    val extractionMessage: String? = null,
    val errorMessage: String? = null,
)

class CrmViewModel(
    private val repository: LeadRepository,
    private val mlKitScanner: MlKitCardScanner,
    private val leadExtractor: BusinessLeadExtractor,
    private val geminiService: GeminiCrmService,
    private val currentUserId: String,
) : ViewModel() {

    private val _selectedFilter = MutableStateFlow(LeadFilter.ALL)
    val selectedFilter: StateFlow<LeadFilter> = _selectedFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _scanState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanState: StateFlow<ScanUiState> = _scanState.asStateFlow()

    private val _pitchState = MutableStateFlow<PitchUiState>(PitchUiState.Idle)
    val pitchState: StateFlow<PitchUiState> = _pitchState.asStateFlow()

    private val _pipelineAiState = MutableStateFlow<PipelineAiState>(PipelineAiState.Idle)
    val pipelineAiState: StateFlow<PipelineAiState> = _pipelineAiState.asStateFlow()

    private val _scraperState = MutableStateFlow(ScraperUiState())
    val scraperState: StateFlow<ScraperUiState> = _scraperState.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private var pitchJob: Job? = null
    private var coachJob: Job? = null

    private val rawLeadsState: StateFlow<LeadsUiState> = repository.observeLeads(currentUserId)
        .map<List<Lead>, LeadsUiState> { leads ->
            val today = todayIsoDate()
            val counts = LeadFilter.entries.associateWith { filter ->
                if (filter.status == null) leads.size
                else leads.count { it.statusEnum == filter.status }
            }
            val overdue = leads.count { lead ->
                lead.statusEnum.isOpen && lead.followup.isNotBlank() && lead.followup < today
            }
            LeadsUiState.Success(
                allLeads = leads,
                filteredLeads = leads,
                filterCounts = counts,
                overdueCount = overdue,
            )
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.e(TAG, "Error observing leads", rootError)
            emit(LeadsUiState.Error(rootError.localizedMessage ?: "Failed to load leads."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = LeadsUiState.Loading,
        )

    val leadsUiState: StateFlow<LeadsUiState> = combine(
        rawLeadsState,
        _selectedFilter,
        _searchQuery,
    ) { state, filter, query ->
        if (state !is LeadsUiState.Success) return@combine state
        val q = query.trim().lowercase()
        val filtered = state.allLeads.filter { lead ->
            val matchesFilter = filter.status == null || lead.statusEnum == filter.status
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) return@filter true
            listOf(
                lead.name,
                lead.phone,
                lead.address,
                lead.contact,
                lead.email,
                lead.serviceOffered,
                lead.notes,
                lead.website,
            ).any { it.lowercase().contains(q) }
        }
        state.copy(filteredLeads = filtered)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = LeadsUiState.Loading,
    )

    fun setFilter(filter: LeadFilter) {
        _selectedFilter.value = filter
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun saveLead(draft: LeadDraft, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            val result = if (draft.id.isNullOrBlank()) {
                repository.addLead(draft).map { Unit }
            } else {
                repository.updateLead(draft.id, draft)
            }
            result.onSuccess {
                _snackbarMessages.tryEmit(if (draft.id.isNullOrBlank()) "Lead added" else "Lead updated")
                onSaved()
            }.onFailure { err ->
                _snackbarMessages.tryEmit(err.localizedMessage ?: "Could not save lead")
            }
        }
    }

    fun updateLeadStatus(leadId: String, status: LeadStatus) {
        viewModelScope.launch {
            repository.updateStatus(leadId, status)
                .onSuccess {
                    _snackbarMessages.tryEmit("Marked as ${status.label}")
                }
                .onFailure { err ->
                    _snackbarMessages.tryEmit(err.localizedMessage ?: "Failed to update status")
                }
        }
    }

    fun deleteLead(leadId: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deleteLead(leadId)
                .onSuccess {
                    _snackbarMessages.tryEmit("Lead deleted")
                    onDeleted()
                }
                .onFailure { err ->
                    _snackbarMessages.tryEmit(err.localizedMessage ?: "Could not delete lead")
                }
        }
    }

    // --- On-Device ML Kit OCR Card Scanning ---

    fun scanCardImage(bitmap: Bitmap, onExtracted: (LeadDraft) -> Unit) {
        viewModelScope.launch {
            _scanState.value = ScanUiState.Scanning
            mlKitScanner.scanBusinessCard(bitmap)
                .onSuccess { result ->
                    _scanState.value = ScanUiState.Idle
                    onExtracted(result.draft)
                }
                .onFailure { err ->
                    _scanState.value = ScanUiState.Error(
                        err.localizedMessage ?: "Couldn't read text from that image. Try a clearer, closer photo."
                    )
                }
        }
    }

    fun resetScanState() {
        _scanState.value = ScanUiState.Idle
    }

    // --- Gemini AI Outreach & Pipeline Coach ---

    fun generatePitch(lead: Lead, channel: OutreachChannel, freelancerSpecialty: String) {
        pitchJob?.cancel()
        pitchJob = viewModelScope.launch {
            _pitchState.value = PitchUiState.Loading
            try {
                var finalDraft = ""
                geminiService.generateOutreachPitchStream(lead, channel, freelancerSpecialty)
                    .collect { partial ->
                        finalDraft = partial
                        _pitchState.value = PitchUiState.Streaming(partial)
                    }
                if (finalDraft.isNotBlank()) {
                    _pitchState.value = PitchUiState.Success(finalDraft)
                } else {
                    _pitchState.value = PitchUiState.Error("Gemini returned an empty outreach pitch.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Outreach pitch timed out", e)
                _pitchState.value = PitchUiState.Error("Pitch generation timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Outreach pitch failed", e)
                _pitchState.value = PitchUiState.Error(e.localizedMessage ?: "Failed to generate pitch.")
            }
        }
    }

    fun savePitchToLead(leadId: String, pitch: String) {
        viewModelScope.launch {
            repository.saveAiPitch(leadId, pitch)
                .onSuccess {
                    _snackbarMessages.tryEmit("Pitch saved to lead")
                }
                .onFailure { err ->
                    _snackbarMessages.tryEmit(err.localizedMessage ?: "Failed to save pitch")
                }
        }
    }

    fun resetPitchState(existingPitch: String = "") {
        pitchJob?.cancel()
        _pitchState.value = if (existingPitch.isNotBlank()) {
            PitchUiState.Success(existingPitch)
        } else {
            PitchUiState.Idle
        }
    }

    fun analyzePipeline(leads: List<Lead>) {
        if (leads.isEmpty()) {
            _pipelineAiState.value = PipelineAiState.Error("Add a few leads first so Gemini can analyze your pipeline.")
            return
        }
        coachJob?.cancel()
        coachJob = viewModelScope.launch {
            _pipelineAiState.value = PipelineAiState.Loading
            try {
                var finalPlan = ""
                geminiService.analyzePipelineStream(leads, todayIsoDate())
                    .collect { partial ->
                        finalPlan = partial
                        _pipelineAiState.value = PipelineAiState.Streaming(partial)
                    }
                if (finalPlan.isNotBlank()) {
                    _pipelineAiState.value = PipelineAiState.Success(finalPlan)
                } else {
                    _pipelineAiState.value = PipelineAiState.Error("Gemini returned an empty coaching summary.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Pipeline analysis timed out", e)
                _pipelineAiState.value = PipelineAiState.Error("Pipeline analysis timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Pipeline analysis failed", e)
                _pipelineAiState.value = PipelineAiState.Error(e.localizedMessage ?: "Pipeline analysis failed.")
            }
        }
    }

    fun exportBackupJson(): String {
        val state = leadsUiState.value
        val leads = if (state is LeadsUiState.Success) state.allLeads else emptyList()
        return repository.exportLeadsJson(leads)
    }

    fun restoreBackupJson(jsonText: String, onSuccess: (Int) -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            repository.importBackupJson(jsonText)
                .onSuccess { count ->
                    _snackbarMessages.tryEmit("Restored $count leads to cloud CRM")
                    onSuccess(count)
                }
                .onFailure { err ->
                    onError(err.localizedMessage ?: "That doesn't look like a valid CRM backup.")
                }
        }
    }

    // --- Headless Business Lead Extractor (No Map UI / No WebView) ---

    fun setExtractorMode(mode: ExtractorMode) {
        _scraperState.value = _scraperState.value.copy(mode = mode, errorMessage = null)
    }

    fun updateNicheQuery(value: String) {
        _scraperState.value = _scraperState.value.copy(nicheQuery = value)
    }

    fun updateCityQuery(value: String) {
        _scraperState.value = _scraperState.value.copy(cityQuery = value)
    }

    fun updateMapsLinkInput(value: String) {
        _scraperState.value = _scraperState.value.copy(mapsLinkInput = value)
    }

    fun updatePasteTextInput(value: String) {
        _scraperState.value = _scraperState.value.copy(pasteTextInput = value)
    }

    fun updateDefaultServiceOffered(value: String) {
        _scraperState.value = _scraperState.value.copy(defaultServiceOffered = value)
    }

    fun searchBusinessLeads() {
        val current = _scraperState.value
        val niche = current.nicheQuery.trim()
        val city = current.cityQuery.trim()
        if (niche.isBlank() || city.isBlank()) {
            _scraperState.value = current.copy(errorMessage = "Enter both a business type and a city/area.")
            return
        }
        viewModelScope.launch {
            _scraperState.value = current.copy(
                isExtracting = true,
                errorMessage = null,
                extractionMessage = "Fetching business details for \"$niche\" in \"$city\"…",
            )
            leadExtractor.searchBusinesses(niche, city)
                .onSuccess { outcome ->
                    _scraperState.value = _scraperState.value.copy(
                        isExtracting = false,
                        extractedPlaces = outcome.places,
                        extractionMessage = outcome.sourceLabel,
                        errorMessage = null,
                    )
                }
                .onFailure { err ->
                    _scraperState.value = _scraperState.value.copy(
                        isExtracting = false,
                        errorMessage = err.localizedMessage ?: "Failed to extract business details.",
                        extractionMessage = null,
                    )
                }
        }
    }

    fun extractFromMapsLink(rawOverride: String? = null) {
        val input = (rawOverride ?: _scraperState.value.mapsLinkInput).trim()
        if (input.isBlank()) {
            _scraperState.value = _scraperState.value.copy(
                errorMessage = "Paste a Google Maps link or share a business from Google Maps."
            )
            return
        }
        viewModelScope.launch {
            _scraperState.value = _scraperState.value.copy(
                mode = ExtractorMode.MAPS_LINK,
                mapsLinkInput = input,
                isExtracting = true,
                errorMessage = null,
                extractionMessage = "Resolving Google Maps link & enriching details…",
            )
            leadExtractor.extractFromGoogleMapsLinkOrShare(input)
                .onSuccess { outcome ->
                    _scraperState.value = _scraperState.value.copy(
                        isExtracting = false,
                        extractedPlaces = outcome.places,
                        extractionMessage = outcome.sourceLabel,
                        errorMessage = null,
                    )
                }
                .onFailure { err ->
                    _scraperState.value = _scraperState.value.copy(
                        isExtracting = false,
                        errorMessage = err.localizedMessage ?: "Could not extract details from that link.",
                        extractionMessage = null,
                    )
                }
        }
    }

    fun extractFromPastedText() {
        val text = _scraperState.value.pasteTextInput.trim()
        if (text.isBlank()) {
            _scraperState.value = _scraperState.value.copy(
                errorMessage = "Paste business listing text from Google Maps first."
            )
            return
        }
        val parsed = parsePastedGoogleMapsText(text)
        if (parsed.isEmpty()) {
            _scraperState.value = _scraperState.value.copy(
                errorMessage = "Could not detect any business names in that text. Separate multiple businesses with blank lines.",
                extractionMessage = null,
            )
        } else {
            _scraperState.value = _scraperState.value.copy(
                extractedPlaces = parsed,
                extractionMessage = "Parsed ${parsed.size} business lead(s) offline.",
                errorMessage = null,
            )
        }
    }

    fun toggleScrapedPlaceSelection(uid: String) {
        val updated = _scraperState.value.extractedPlaces.map {
            if (it.uid == uid) it.copy(selected = !it.selected) else it
        }
        _scraperState.value = _scraperState.value.copy(extractedPlaces = updated)
    }

    fun setAllScrapedSelected(selected: Boolean) {
        val updated = _scraperState.value.extractedPlaces.map { it.copy(selected = selected) }
        _scraperState.value = _scraperState.value.copy(extractedPlaces = updated)
    }

    fun clearScrapedPlaces() {
        _scraperState.value = _scraperState.value.copy(
            extractedPlaces = emptyList(),
            extractionMessage = null,
            errorMessage = null,
        )
    }

    fun importSelectedScrapedPlaces(
        onImported: (importedPlaces: List<ScrapedPlace>, defaultService: String) -> Unit,
    ) {
        val current = _scraperState.value
        val selected = current.extractedPlaces.filter { it.selected }
        if (selected.isEmpty()) return
        val defaultService = current.defaultServiceOffered
        viewModelScope.launch {
            _scraperState.value = current.copy(isImporting = true, errorMessage = null)
            repository.importScrapedPlaces(selected, defaultService)
                .onSuccess { count ->
                    _scraperState.value = _scraperState.value.copy(
                        isImporting = false,
                        extractedPlaces = emptyList(),
                        extractionMessage = "Imported $count leads into your CRM!",
                    )
                    _snackbarMessages.tryEmit("Imported $count business leads to CRM")
                    onImported(selected, defaultService)
                }
                .onFailure { err ->
                    _scraperState.value = _scraperState.value.copy(
                        isImporting = false,
                        errorMessage = err.localizedMessage ?: "Failed to import leads.",
                    )
                }
        }
    }

    companion object {
        fun todayIsoDate(): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        }
    }
}
