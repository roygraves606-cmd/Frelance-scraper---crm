package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.auth.AuthScreen
import com.example.data.LeadDraft
import com.example.data.LeadStatus
import com.example.ocr.parseCardOcrText
import com.example.scraper.extractCoordsAndNameFromMapsUrl
import com.example.scraper.parsePastedGoogleMapsText
import com.example.ui.LeadFormSheet
import com.example.ui.theme.FreelanceCrmTheme
import com.google.firebase.FirebaseApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrmLogicTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun initFirebaseIfNeeded() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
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
    fun parsePastedGoogleMapsText_extractsSingleAndMultipleListings() {
        val pasted = """
            Sunrise Bakery
            4.8 (120) · Bakery · $$
            123 Oak St, Austin, TX 78701
            +1 512-555-0199
            hello@sunrisebakery.com
            https://sunrisebakery.example

            Bean & Leaf Cafe
            4.6 (84) · Coffee shop
            456 Pine Rd, Austin, TX 78702
        """.trimIndent()

        val places = parsePastedGoogleMapsText(pasted)

        assertEquals(2, places.size)
        assertEquals("Sunrise Bakery", places[0].name)
        assertEquals("Bakery", places[0].category)
        assertEquals("4.8 (120)", places[0].rating)
        assertEquals("123 Oak St, Austin, TX 78701", places[0].address)
        assertEquals("+1 512-555-0199", places[0].phone)
        assertEquals("hello@sunrisebakery.com", places[0].email)
        assertEquals("https://sunrisebakery.example", places[0].website)

        assertEquals("Bean & Leaf Cafe", places[1].name)
        assertEquals("Coffee shop", places[1].category)
        assertEquals("4.6 (84)", places[1].rating)
        assertEquals("456 Pine Rd, Austin, TX 78702", places[1].address)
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
    fun authScreen_displaysGoogleSignInButton() {
        composeRule.setContent {
            FreelanceCrmTheme {
                AuthScreen(onAuthSuccess = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("google_sign_in_button")
            .performScrollTo()
            .assertIsDisplayed()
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
        composeRule.onNodeWithTag("lead_form_save_button")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
