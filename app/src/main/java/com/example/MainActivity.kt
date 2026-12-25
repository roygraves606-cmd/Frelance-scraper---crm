package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ai.GeminiCrmService
import com.example.auth.AuthScreen
import com.example.auth.signOut
import com.example.contacts.ContactPayload
import com.example.contacts.ContactSaveResult
import com.example.contacts.REQUIRED_CONTACTS_PERMISSIONS
import com.example.contacts.buildContactPayload
import com.example.contacts.hasContactsPermission
import com.example.contacts.isAutoSaveGmailEnabled
import com.example.contacts.openInsertContactIntent
import com.example.contacts.payloadFromDraft
import com.example.contacts.payloadFromScrapedPlace
import com.example.contacts.saveContactToGmailByBusinessName
import com.example.contacts.savePayloadsToGmailContacts
import com.example.contacts.setAutoSaveGmailEnabled
import com.example.data.Lead
import com.example.data.LeadDraft
import com.example.data.LeadRepository
import com.example.ocr.MlKitCardScanner
import com.example.scraper.BusinessLeadExtractor
import com.example.ui.AiCoachScreen
import com.example.ui.BackupRestoreDialog
import com.example.ui.CrmViewModel
import com.example.ui.GMapScraperScreen
import com.example.ui.LeadFormSheet
import com.example.ui.LeadsScreen
import com.example.ui.OutreachAiSheet
import com.example.ui.ScannerSheet
import com.example.ui.theme.FreelanceCrmTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

const val ROUTE_LEADS = "leads"
const val ROUTE_GMAP_SCRAPER = "gmap_scraper"
const val ROUTE_AI_COACH = "ai_coach"

private data class NavTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val NAV_TABS = listOf(
    NavTab(ROUTE_LEADS, R.string.tab_leads, Icons.Filled.Contacts, Icons.Outlined.Contacts),
    NavTab(ROUTE_GMAP_SCRAPER, R.string.tab_gmap_scraper, Icons.Filled.Map, Icons.Outlined.Map),
    NavTab(ROUTE_AI_COACH, R.string.tab_ai_coach, Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome),
)

class MainActivity : ComponentActivity() {
    private val sharedMapsTextState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Initialize Firebase safely (even if google-services.json was omitted in CI) and App Check
        ensureFirebaseInitialized(this)
        configureAppCheck(this, intent)
        sharedMapsTextState.value = extractSharedText(intent)

        enableEdgeToEdge()
        setContent {
            FreelanceCrmTheme {
                AppNavigation(
                    pendingSharedText = sharedMapsTextState.value,
                    onConsumeSharedText = { sharedMapsTextState.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val shared = extractSharedText(intent)
        if (!shared.isNullOrBlank()) {
            sharedMapsTextState.value = shared
        }
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (text.isBlank()) return subject.takeIf { it.isNotBlank() }
            if (subject.isNotBlank() && !text.contains(subject, ignoreCase = true)) {
                return "$subject\n$text"
            }
            return text
        }
        return null
    }
}

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

@Composable
fun AppNavigation(
    auth: FirebaseAuth? = null,
    pendingSharedText: String? = null,
    onConsumeSharedText: () -> Unit = {},
) {
    val context = LocalContext.current
    val resolvedAuth = remember(auth) {
        auth ?: run {
            ensureFirebaseInitialized(context)
            runCatching { Firebase.auth }.getOrNull()
        }
    }

    if (resolvedAuth == null) {
        AuthScreen(onAuthSuccess = { })
        return
    }

    var currentUser by remember(resolvedAuth) { mutableStateOf(resolvedAuth.currentUser) }
    DisposableEffect(resolvedAuth) {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            currentUser = firebaseAuth.currentUser
        }
        resolvedAuth.addAuthStateListener(listener)
        currentUser = resolvedAuth.currentUser
        onDispose {
            resolvedAuth.removeAuthStateListener(listener)
        }
    }

    val user = currentUser
    val uid = user?.uid
    if (user == null || uid.isNullOrBlank()) {
        AuthScreen(
            onAuthSuccess = {
                currentUser = resolvedAuth.currentUser
            },
        )
    } else {
        key(uid) {
            FreelanceCrmScaffold(
                currentUserId = uid,
                userEmail = user.email.orEmpty(),
                pendingSharedText = pendingSharedText,
                onConsumeSharedText = onConsumeSharedText,
                onSignedOut = {
                    currentUser = resolvedAuth.currentUser
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FreelanceCrmScaffold(
    currentUserId: String,
    userEmail: String,
    pendingSharedText: String? = null,
    onConsumeSharedText: () -> Unit = {},
    onSignedOut: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }

    val viewModel: CrmViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                CrmViewModel(
                    repository = LeadRepository(db),
                    mlKitScanner = MlKitCardScanner(),
                    leadExtractor = BusinessLeadExtractor(),
                    geminiService = GeminiCrmService(),
                    currentUserId = currentUserId,
                )
            }
        }
    )

    val leadsState by viewModel.leadsUiState.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val scanState by viewModel.scanState.collectAsStateWithLifecycle()
    val pitchState by viewModel.pitchState.collectAsStateWithLifecycle()
    val pipelineAiState by viewModel.pipelineAiState.collectAsStateWithLifecycle()
    val scraperState by viewModel.scraperState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    var autoSaveGmailContacts by remember { mutableStateOf(isAutoSaveGmailEnabled(context)) }
    var pendingContactPayloads by remember { mutableStateOf<List<ContactPayload>>(emptyList()) }
    var pendingSingleIntentFallback by remember { mutableStateOf(false) }

    fun executeContactPayloads(payloads: List<ContactPayload>) {
        if (payloads.isEmpty()) return
        scope.launch {
            if (payloads.size == 1) {
                val single = payloads.first()
                when (val res = saveContactToGmailByBusinessName(context, single, userEmail)) {
                    is ContactSaveResult.Saved -> {
                        snackbarHostState.showSnackbar("Saved \"${res.businessName}\" to ${res.accountLabel}")
                    }
                    is ContactSaveResult.Duplicate -> {
                        snackbarHostState.showSnackbar("\"${res.businessName}\" already exists in Contacts")
                    }
                    is ContactSaveResult.MissingDetails -> {
                        snackbarHostState.showSnackbar(res.reason)
                    }
                    is ContactSaveResult.PermissionRequired -> {
                        snackbarHostState.showSnackbar(res.reason)
                    }
                    is ContactSaveResult.Error -> {
                        snackbarHostState.showSnackbar(res.message)
                    }
                }
            } else {
                val batch = savePayloadsToGmailContacts(context, payloads, userEmail)
                val summary = buildString {
                    append("Saved ${batch.savedCount} contact(s) to ${batch.accountLabel}")
                    if (batch.duplicateCount > 0) append(" · ${batch.duplicateCount} already saved")
                }
                snackbarHostState.showSnackbar(summary)
            }
        }
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { grants ->
            val allGranted = grants.values.isNotEmpty() && grants.values.all { it }
            val queued = pendingContactPayloads
            val allowIntentFallback = pendingSingleIntentFallback
            pendingContactPayloads = emptyList()
            pendingSingleIntentFallback = false

            if (allGranted) {
                if (queued.isNotEmpty()) {
                    executeContactPayloads(queued)
                } else {
                    scope.launch {
                        snackbarHostState.showSnackbar("Gmail contact auto-save enabled")
                    }
                }
            } else {
                if (allowIntentFallback && queued.size == 1) {
                    openInsertContactIntent(context, queued.first())
                } else {
                    scope.launch {
                        snackbarHostState.showSnackbar("Grant Contacts permission to auto-save business leads to Gmail")
                    }
                }
            }
        },
    )

    fun syncContactsToGmail(
        payloads: List<ContactPayload>,
        allowSingleIntentFallback: Boolean = false,
    ) {
        val actionable = payloads.filter { it.phone.isNotBlank() || it.email.isNotBlank() }
        if (actionable.isEmpty()) {
            if (allowSingleIntentFallback && payloads.size == 1) {
                scope.launch {
                    snackbarHostState.showSnackbar("Add a phone number or email before saving to Contacts")
                }
            }
            return
        }
        if (hasContactsPermission(context)) {
            executeContactPayloads(actionable)
        } else {
            pendingContactPayloads = actionable
            pendingSingleIntentFallback = allowSingleIntentFallback
            contactsPermissionLauncher.launch(REQUIRED_CONTACTS_PERMISSIONS)
        }
    }

    fun updateAutoSavePreference(enabled: Boolean) {
        autoSaveGmailContacts = enabled
        setAutoSaveGmailEnabled(context, enabled)
        if (enabled && !hasContactsPermission(context)) {
            pendingContactPayloads = emptyList()
            pendingSingleIntentFallback = false
            contactsPermissionLauncher.launch(REQUIRED_CONTACTS_PERMISSIONS)
        }
    }

    var activeFormDraft by remember { mutableStateOf<LeadDraft?>(null) }
    var formIsFromScan by remember { mutableStateOf(false) }
    var showScannerSheet by remember { mutableStateOf(false) }
    var activePitchLead by remember { mutableStateOf<Lead?>(null) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_LEADS

    fun navigateToTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(pendingSharedText) {
        if (!pendingSharedText.isNullOrBlank()) {
            navigateToTab(ROUTE_GMAP_SCRAPER)
            viewModel.extractFromMapsLink(pendingSharedText)
            onConsumeSharedText()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 680.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    Spacer(Modifier.size(16.dp))
                    NAV_TABS.forEach { tab ->
                        val selected = currentRoute == tab.route
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateToTab(tab.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = stringResource(tab.labelRes),
                                )
                            },
                            label = { Text(stringResource(tab.labelRes)) },
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (userEmail.isNotBlank()) {
                                    Text(
                                        text = userEmail,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = {
                                    viewModel.resetScanState()
                                    showScannerSheet = true
                                },
                                modifier = Modifier.testTag("top_scan_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DocumentScanner,
                                    contentDescription = "Scan business card",
                                )
                            }
                            BoxMenu(
                                expanded = showAccountMenu,
                                onExpandChange = { showAccountMenu = it },
                                userEmail = userEmail,
                                autoSaveGmail = autoSaveGmailContacts,
                                onToggleAutoSaveGmail = {
                                    showAccountMenu = false
                                    updateAutoSavePreference(!autoSaveGmailContacts)
                                },
                                onBackupClick = {
                                    showAccountMenu = false
                                    showBackupDialog = true
                                },
                                onSignOutClick = {
                                    showAccountMenu = false
                                    signOut(
                                        credentialManager = credentialManager,
                                        scope = scope,
                                        onSignOutComplete = onSignedOut,
                                    )
                                },
                            )
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                        ),
                    )
                },
                bottomBar = {
                    if (!useNavRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                        ) {
                            NAV_TABS.forEach { tab ->
                                val selected = currentRoute == tab.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateToTab(tab.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes),
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag("nav_tab_${tab.route}"),
                                )
                            }
                        }
                    }
                },
                floatingActionButton = {
                    if (currentRoute == ROUTE_LEADS) {
                        ExtendedFloatingActionButton(
                            onClick = {
                                formIsFromScan = false
                                activeFormDraft = LeadDraft()
                            },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            shape = RoundedCornerShape(16.dp),
                            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                            text = { Text(stringResource(R.string.add_lead)) },
                            modifier = Modifier.testTag("fab_add_lead"),
                        )
                    }
                },
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = ROUTE_LEADS,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    composable(ROUTE_LEADS) {
                        LeadsScreen(
                            leadsState = leadsState,
                            selectedFilter = selectedFilter,
                            searchQuery = searchQuery,
                            onFilterSelected = viewModel::setFilter,
                            onSearchQueryChange = viewModel::setSearchQuery,
                            onAddLeadClick = {
                                formIsFromScan = false
                                activeFormDraft = LeadDraft()
                            },
                            onScanCardClick = {
                                viewModel.resetScanState()
                                showScannerSheet = true
                            },
                            onOpenGMapScraperClick = { navigateToTab(ROUTE_GMAP_SCRAPER) },
                            onEditLeadClick = { lead ->
                                formIsFromScan = false
                                activeFormDraft = LeadDraft(
                                    id = lead.id,
                                    name = lead.name,
                                    phone = lead.phone,
                                    address = lead.address,
                                    contact = lead.contact,
                                    email = lead.email,
                                    serviceOffered = lead.serviceOffered,
                                    status = lead.statusEnum,
                                    followup = lead.followup,
                                    notes = lead.notes,
                                    website = lead.website,
                                    source = lead.source,
                                    rating = lead.rating,
                                    aiPitch = lead.aiPitch,
                                )
                            },
                            onQuickStatusClick = { lead, newStatus ->
                                viewModel.updateLeadStatus(lead.id, newStatus)
                            },
                            onAiPitchClick = { lead ->
                                viewModel.resetPitchState(lead.aiPitch)
                                activePitchLead = lead
                            },
                            onBackupClick = { showBackupDialog = true },
                            onSaveContactClick = { lead ->
                                val payload = buildContactPayload(
                                    businessName = lead.name,
                                    phone = lead.phone,
                                    email = lead.email,
                                    address = lead.address,
                                    website = lead.website,
                                    serviceOffered = lead.serviceOffered,
                                    contactPerson = lead.contact,
                                    notes = lead.notes,
                                )
                                if (payload != null) {
                                    syncContactsToGmail(listOf(payload), allowSingleIntentFallback = true)
                                }
                            },
                        )
                    }

                    composable(ROUTE_GMAP_SCRAPER) {
                        GMapScraperScreen(
                            scraperState = scraperState,
                            onModeChange = viewModel::setExtractorMode,
                            onNicheChange = viewModel::updateNicheQuery,
                            onCityChange = viewModel::updateCityQuery,
                            onMapsLinkChange = viewModel::updateMapsLinkInput,
                            onPasteTextChange = viewModel::updatePasteTextInput,
                            onDefaultServiceChange = viewModel::updateDefaultServiceOffered,
                            onRunDirectorySearch = viewModel::searchBusinessLeads,
                            onExtractMapsLink = { viewModel.extractFromMapsLink() },
                            onExtractPastedText = viewModel::extractFromPastedText,
                            onTogglePlace = viewModel::toggleScrapedPlaceSelection,
                            onSelectAllPlaces = viewModel::setAllScrapedSelected,
                            onClearPlaces = viewModel::clearScrapedPlaces,
                            onImportSelected = {
                                viewModel.importSelectedScrapedPlaces { importedPlaces, defaultService ->
                                    if (autoSaveGmailContacts) {
                                        val payloads = importedPlaces.mapNotNull {
                                            payloadFromScrapedPlace(it, defaultService)
                                        }
                                        syncContactsToGmail(payloads, allowSingleIntentFallback = false)
                                    }
                                    navigateToTab(ROUTE_LEADS)
                                }
                            },
                            autoSaveGmailContacts = autoSaveGmailContacts,
                            onAutoSaveGmailContactsChange = ::updateAutoSavePreference,
                        )
                    }

                    composable(ROUTE_AI_COACH) {
                        AiCoachScreen(
                            leadsState = leadsState,
                            pipelineAiState = pipelineAiState,
                            onAnalyzePipeline = viewModel::analyzePipeline,
                            onOpenAiPitch = { lead ->
                                viewModel.resetPitchState(lead.aiPitch)
                                activePitchLead = lead
                            },
                            onEditLead = { lead ->
                                formIsFromScan = false
                                activeFormDraft = LeadDraft(
                                    id = lead.id,
                                    name = lead.name,
                                    phone = lead.phone,
                                    address = lead.address,
                                    contact = lead.contact,
                                    email = lead.email,
                                    serviceOffered = lead.serviceOffered,
                                    status = lead.statusEnum,
                                    followup = lead.followup,
                                    notes = lead.notes,
                                    website = lead.website,
                                    source = lead.source,
                                    rating = lead.rating,
                                    aiPitch = lead.aiPitch,
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    val currentFormDraft = activeFormDraft
    if (currentFormDraft != null) {
        LeadFormSheet(
            initialDraft = currentFormDraft,
            isFromAiScan = formIsFromScan,
            onDismiss = { activeFormDraft = null },
            onSave = { updated ->
                viewModel.saveLead(updated) {
                    activeFormDraft = null
                    if (autoSaveGmailContacts) {
                        payloadFromDraft(updated)?.let { payload ->
                            syncContactsToGmail(listOf(payload), allowSingleIntentFallback = false)
                        }
                    }
                }
            },
            onDelete = if (!currentFormDraft.id.isNullOrBlank()) {
                { id ->
                    viewModel.deleteLead(id) {
                        activeFormDraft = null
                    }
                }
            } else null,
            onOpenScanner = {
                activeFormDraft = null
                viewModel.resetScanState()
                showScannerSheet = true
            },
            autoSaveGmailContacts = autoSaveGmailContacts,
            onAutoSaveGmailContactsChange = ::updateAutoSavePreference,
        )
    }

    if (showScannerSheet) {
        ScannerSheet(
            scanState = scanState,
            onDismiss = {
                viewModel.resetScanState()
                showScannerSheet = false
            },
            onScanBitmap = { bitmap ->
                viewModel.scanCardImage(bitmap) { extractedDraft ->
                    showScannerSheet = false
                    formIsFromScan = true
                    activeFormDraft = extractedDraft
                }
            },
        )
    }

    val pitchLead = activePitchLead
    if (pitchLead != null) {
        OutreachAiSheet(
            lead = pitchLead,
            pitchState = pitchState,
            onDismiss = {
                viewModel.resetPitchState()
                activePitchLead = null
            },
            onGenerate = { channel, specialty ->
                viewModel.generatePitch(pitchLead, channel, specialty)
            },
            onSavePitch = { text ->
                viewModel.savePitchToLead(pitchLead.id, text)
            },
            onCopiedToast = {
                scope.launch { snackbarHostState.showSnackbar("Copied pitch to clipboard") }
            },
        )
    }

    if (showBackupDialog) {
        BackupRestoreDialog(
            initialJson = viewModel.exportBackupJson(),
            onDismiss = { showBackupDialog = false },
            onRestore = { json, onSuccess, onError ->
                viewModel.restoreBackupJson(
                    jsonText = json,
                    onSuccess = { onSuccess() },
                    onError = onError,
                )
            },
            onCopied = {
                scope.launch { snackbarHostState.showSnackbar("Copied backup JSON") }
            },
        )
    }
}

@Composable
private fun BoxMenu(
    expanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    userEmail: String,
    autoSaveGmail: Boolean,
    onToggleAutoSaveGmail: () -> Unit,
    onBackupClick: () -> Unit,
    onSignOutClick: () -> Unit,
) {
    androidx.compose.foundation.layout.Box {
        IconButton(
            onClick = { onExpandChange(true) },
            modifier = Modifier.testTag("account_menu_button"),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(32.dp),
            ) {
                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = userEmail.firstOrNull()?.uppercase() ?: "F",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandChange(false) },
        ) {
            DropdownMenuItem(
                text = { Text("Auto-save Gmail Contacts") },
                trailingIcon = {
                    if (autoSaveGmail) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Enabled",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                onClick = onToggleAutoSaveGmail,
            )
            DropdownMenuItem(
                text = { Text("Backup / Restore") },
                onClick = onBackupClick,
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.sign_out)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = null,
                    )
                },
                onClick = onSignOutClick,
            )
        }
    }
}
