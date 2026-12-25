package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.test.core.app.ApplicationProvider
import com.example.ai.PITCH_PRIMARY_MODEL
import com.example.auth.AuthScreen
import com.example.auth.formatGoogleSignInError
import com.example.contacts.buildContactPayload
import com.example.contacts.normalizeDialPhone
import com.example.data.Lead
import com.example.data.LeadDraft
import com.example.data.LeadFilter
import com.example.data.LeadStatus
import com.example.ocr.parseCardOcrText
import com.example.scraper.extractCoordsAndNameFromMapsUrl
import com.example.scraper.extractDetailsFromMapsHtml
import com.example.scraper.parsePastedGoogleMapsText
import com.example.ui.LeadFormSheet
import com.example.ui.LeadsScreen
import com.example.ui.LeadsUiState
import com.example.ui.theme.FreelanceCrmTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrmLogicTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun initFirebaseIfNeeded() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ensureFirebaseInitialized(context)
    }

    @Test
    fun leadStatus_deserializesSafely_andTracksOpenState() {
        assertEquals(LeadStatus.NEW, LeadStatus.fromWireValue("new"))
        assertEquals(LeadStatus.APPROACHED, LeadStatus.fromWireValue("approached"))
        assertEquals(LeadStatus.NO_REPLY, LeadStatus.fromWireValue("noreply"))
        assertEquals(LeadStatus.REJECTED, LeadStatus.fromWireValue("rejected"))
        assertEquals(LeadStatus.ACCEPTED, LeadStatus.fromWireValue("accepted"))
        assertEquals(LeadStatus.NEW, LeadStatus.fromWireValue("unexpected_value"))
        assertEquals(LeadStatus.NEW, LeadStatus.fromWireValue(null))

        assertTrue(LeadStatus.NEW.isOpen)
        assertTrue(LeadStatus.APPROACHED.isOpen)
        assertTrue(LeadStatus.NO_REPLY.isOpen)
        assertFalse(LeadStatus.REJECTED.isOpen)
        assertFalse(LeadStatus.ACCEPTED.isOpen)
    }

    @Test
    fun parseCardOcrText_extractsBusinessContactDetailsOffline() {
        val rawText = """
            Sunrise Bakery
            Maria Lopez
            Owner & Head Baker
            Tel: +1 512-555-0148
            maria@sunrisebakery.com
            www.sunrisebakery.com
            123 Oak Ave, Austin, TX 78701
        """.trimIndent()
        val sizedLines = listOf(
            "Sunrise Bakery" to 64,
            "Maria Lopez" to 38,
            "Owner & Head Baker" to 28,
        )

        val draft = parseCardOcrText(rawText, sizedLines)

        assertEquals("Sunrise Bakery", draft.name)
        assertEquals("Maria Lopez", draft.contact)
        assertEquals("Owner & Head Baker", draft.serviceOffered)
        assertEquals("+1 512-555-0148", draft.phone)
        assertEquals("maria@sunrisebakery.com", draft.email)
        assertEquals("https://www.sunrisebakery.com", draft.website)
        assertEquals("123 Oak Ave, Austin, TX 78701", draft.address)
        assertEquals("mlkit_ocr", draft.source)
        assertTrue(draft.notes.contains("Sunrise Bakery"))
    }

    @Test
    fun parsePastedGoogleMapsText_extractsContactsHoursAndMultipleListings() {
        val pasted = """
            Sunrise Bakery
            Contact: Maria Lopez
            4.8 (120) · Bakery · $$
            123 Oak St, Austin, TX 78701
            Open · Closes 6 PM
            +1 512-555-0199
            hello@sunrisebakery.com
            https://sunrisebakery.example

            Bean & Leaf Cafe
            4.6 (84) · Coffee shop
            456 Pine Rd, Austin, TX 78702
            (512) 555-0177
        """.trimIndent()

        val places = parsePastedGoogleMapsText(pasted)

        assertEquals(2, places.size)
        assertEquals("Sunrise Bakery", places[0].name)
        assertEquals("Maria Lopez", places[0].contact)
        assertEquals("Bakery", places[0].category)
        assertEquals("4.8 (120)", places[0].rating)
        assertEquals("123 Oak St, Austin, TX 78701", places[0].address)
        assertEquals("+1 512-555-0199", places[0].phone)
        assertEquals("hello@sunrisebakery.com", places[0].email)
        assertEquals("https://sunrisebakery.example", places[0].website)
        assertEquals("Open · Closes 6 PM", places[0].hours)

        assertEquals("Bean & Leaf Cafe", places[1].name)
        assertEquals("Coffee shop", places[1].category)
        assertEquals("4.6 (84)", places[1].rating)
        assertEquals("456 Pine Rd, Austin, TX 78702", places[1].address)
        assertEquals("(512) 555-0177", places[1].phone)
    }

    @Test
    fun extractDetailsFromMapsHtml_extractsPhoneWebsiteRatingAndAddress() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="Sunrise Bakery · 123 Oak St, Austin, TX 78701" />
                <meta property="og:description" content="4.8 (120) · Bakery · Open now" />
              </head>
              <body>
                <a href="tel:+15125550199">Call</a>
                <a href="mailto:hello@sunrisebakery.example">Email</a>
                <a href="https://sunrisebakery.example">Website</a>
              </body>
            </html>
        """.trimIndent()

        val parsed = extractDetailsFromMapsHtml(html)

        assertEquals("Sunrise Bakery", parsed.name)
        assertEquals("123 Oak St, Austin, TX 78701", parsed.address)
        assertEquals("4.8 (120)", parsed.rating)
        assertEquals("Bakery", parsed.category)
        assertEquals("Open now", parsed.hours)
        assertEquals("+15125550199", parsed.phone)
        assertEquals("hello@sunrisebakery.example", parsed.email)
        assertEquals("https://sunrisebakery.example", parsed.website)
    }

    @Test
    fun extractCoordsAndNameFromMapsUrl_parsesPlaceUrlWithCoordinates() {
        val url = "https://www.google.com/maps/place/Sunrise+Bakery/@30.2672,-97.7431,17z/data=!3m1!4b1"
        val info = extractCoordsAndNameFromMapsUrl(url)

        assertEquals("Sunrise Bakery", info.name)
        assertEquals(30.2672, info.lat!!, 0.0001)
        assertEquals(-97.7431, info.lon!!, 0.0001)
        assertEquals(url, info.cleanUrl)
    }

    @Test
    fun contactSyncHelpers_normalizePhoneAndBuildBusinessNamePayload() {
        assertEquals("+15125550199", normalizeDialPhone("+1 (512) 555-0199"))
        assertEquals("5125550199", normalizeDialPhone("512-555-0199"))
        assertEquals("", normalizeDialPhone("no digits"))

        val payload = buildContactPayload(
            businessName = "  Sunrise Bakery  ",
            phone = "+1 (512) 555-0199",
            email = "hello@sunrisebakery.com",
            address = "123 Oak St, Austin, TX",
            website = "https://sunrisebakery.example",
            serviceOffered = "Web Design",
            contactPerson = "Maria Lopez",
            notes = "Interested in website redesign",
        )
        assertNotNull(payload)
        assertEquals("Sunrise Bakery", payload!!.businessName)
        assertEquals("+1 (512) 555-0199", payload.phone)
        assertTrue(payload.notes.contains("Maria Lopez"))
        assertTrue(payload.notes.contains("Web Design"))
    }

    @Test
    fun authScreen_displaysGoogleSignInButton() {
        composeRule.setContent {
            FreelanceCrmTheme {
                AuthScreen(onAuthSuccess = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("google_sign_in_button")
            .assertExists()
    }

    @Test
    fun pitchModelAndAuthErrors_areConfiguredCorrectly() {
        assertEquals("gemma-4-e4b-it", PITCH_PRIMARY_MODEL)
        val noCredMsg = formatGoogleSignInError(NoCredentialException("none"))
        assertTrue(noCredMsg.contains("Google account", ignoreCase = true))
        val devErrMsg = formatGoogleSignInError(IllegalStateException("[28444] Developer console is not set up correctly"))
        assertTrue(devErrMsg.contains("SHA-1", ignoreCase = true))
        val cancelShaMismatchMsg = formatGoogleSignInError(
            GetCredentialCancellationException("activity is cancelled by the user"),
            appSha1 = "AA:BB:CC:DD",
        )
        assertTrue(cancelShaMismatchMsg.contains("AA:BB:CC:DD"))
        assertTrue(cancelShaMismatchMsg.contains("FreelanceCRM-debug.apk"))
    }

    @Test
    fun leadFormSheet_rendersRequiredInputsAndSaveButton() {
        composeRule.setContent {
            FreelanceCrmTheme {
                LeadFormSheet(
                    initialDraft = LeadDraft(name = "Sunrise Bakery"),
                    isFromAiScan = false,
                    onDismiss = {},
                    onSave = {},
                    onDelete = null,
                    onOpenScanner = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lead_form_name_input").assertIsDisplayed()
        composeRule.onNodeWithTag("lead_form_auto_save_gmail_switch").performScrollTo().assertExists()
        composeRule.onNodeWithTag("lead_form_save_button")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun leadsScreen_displaysQuickDialAndSaveGmailActions() {
        val sampleLead = Lead(
            id = "lead_1",
            name = "Sunrise Bakery",
            phone = "+1 512-555-0199",
            email = "hello@sunrisebakery.com",
            address = "123 Oak St, Austin, TX",
            status = LeadStatus.NEW.wireValue,
        )
        val uiState = LeadsUiState.Success(
            allLeads = listOf(sampleLead),
            filteredLeads = listOf(sampleLead),
            filterCounts = LeadFilter.entries.associateWith { if (it == LeadFilter.ALL || it == LeadFilter.NEW) 1 else 0 },
            overdueCount = 0,
        )
        composeRule.setContent {
            FreelanceCrmTheme {
                LeadsScreen(
                    leadsState = uiState,
                    selectedFilter = LeadFilter.ALL,
                    searchQuery = "",
                    onFilterSelected = {},
                    onSearchQueryChange = {},
                    onAddLeadClick = {},
                    onScanCardClick = {},
                    onOpenGMapScraperClick = {},
                    onEditLeadClick = {},
                    onQuickStatusClick = { _, _ -> },
                    onAiPitchClick = {},
                    onBackupClick = {},
                    onSaveContactClick = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_dial_button_lead_1").assertExists()
        composeRule.onNodeWithTag("save_gmail_contact_button_lead_1").assertExists()
    }
}
