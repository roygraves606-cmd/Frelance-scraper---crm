package com.example.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.contacts.dialBusinessPhone
import com.example.contacts.openWebsiteUrl
import com.example.data.ScrapedPlace
import com.example.ui.theme.LocalCrmColors

private val QUICK_NICHES = listOf(
    "Bakeries",
    "Coffee shops",
    "Dental clinics",
    "Hair salons",
    "Restaurants",
    "Gyms",
    "Auto repair",
    "Plumbers",
    "Florists",
)

@Composable
fun GMapScraperScreen(
    scraperState: ScraperUiState,
    onModeChange: (ExtractorMode) -> Unit,
    onNicheChange: (String) -> Unit,
    onCityChange: (String) -> Unit,
    onMapsLinkChange: (String) -> Unit,
    onPasteTextChange: (String) -> Unit,
    onDefaultServiceChange: (String) -> Unit,
    onRunDirectorySearch: () -> Unit,
    onExtractMapsLink: () -> Unit,
    onExtractPastedText: () -> Unit,
    onTogglePlace: (String) -> Unit,
    onSelectAllPlaces: (Boolean) -> Unit,
    onClearPlaces: () -> Unit,
    onImportSelected: () -> Unit,
    autoSaveGmailContacts: Boolean = true,
    onAutoSaveGmailContactsChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val crmColors = LocalCrmColors.current
    val selectedCount = scraperState.extractedPlaces.count { it.selected }
    val allSelected = scraperState.extractedPlaces.isNotEmpty() && selectedCount == scraperState.extractedPlaces.size

    fun readClipboardText(): String {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "extractor_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Business Lead Extractor",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = "Extract real business names, phones, emails & addresses from live directories or shared Google Maps listings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                item(key = "mode_selector") {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ExtractorMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = scraperState.mode == mode,
                                onClick = { onModeChange(mode) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = idx,
                                    count = ExtractorMode.entries.size,
                                ),
                                modifier = Modifier.testTag("extractor_mode_${mode.name.lowercase()}"),
                            ) {
                                Text(mode.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                item(key = "extractor_inputs") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, crmColors.cardBorder),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when (scraperState.mode) {
                                ExtractorMode.SEARCH -> {
                                    OutlinedTextField(
                                        value = scraperState.nicheQuery,
                                        onValueChange = onNicheChange,
                                        label = { Text("Business type / keyword") },
                                        placeholder = { Text("e.g. Bakeries, Dental clinics, Salons") },
                                        singleLine = true,
                                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("extractor_niche_input"),
                                    )

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        QUICK_NICHES.forEach { niche ->
                                            FilterChip(
                                                selected = scraperState.nicheQuery.equals(niche, ignoreCase = true),
                                                onClick = { onNicheChange(niche) },
                                                label = { Text(niche) },
                                                shape = RoundedCornerShape(999.dp),
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                                                ),
                                            )
                                        }
                                    }

                                    OutlinedTextField(
                                        value = scraperState.cityQuery,
                                        onValueChange = onCityChange,
                                        label = { Text("City / Area") },
                                        placeholder = { Text("e.g. Austin, TX or London") },
                                        singleLine = true,
                                        leadingIcon = { Icon(Icons.Filled.LocationOn, contentDescription = null) },
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = { onRunDirectorySearch() }),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("extractor_city_input"),
                                    )

                                    Button(
                                        onClick = onRunDirectorySearch,
                                        enabled = !scraperState.isExtracting,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                            .testTag("extractor_search_button"),
                                    ) {
                                        if (scraperState.isExtracting) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                strokeWidth = 2.dp,
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text("Extracting details…")
                                        } else {
                                            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Extract Business Details")
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            val rawQuery = listOf(scraperState.nicheQuery.trim(), scraperState.cityQuery.trim())
                                                .filter { it.isNotBlank() }
                                                .joinToString(" in ")
                                                .ifBlank { "businesses" }
                                            openWebsiteUrl(
                                                context,
                                                "https://www.google.com/maps/search/?api=1&query=${android.net.Uri.encode(rawQuery)}",
                                            )
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("open_google_maps_search_button"),
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Search on Google Maps & Share Back")
                                    }

                                    Text(
                                        text = "Directory searches OpenStreetMap + business sites. For Google-Maps-only local listings, tap \"Search on Google Maps\" and Share → Freelance CRM.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                ExtractorMode.MAPS_LINK -> {
                                    Text(
                                        text = "Share any business directly from the Google Maps app to Freelance CRM, or paste its link below to pull its details.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )

                                    OutlinedTextField(
                                        value = scraperState.mapsLinkInput,
                                        onValueChange = onMapsLinkChange,
                                        label = { Text("Google Maps URL or Share Text") },
                                        placeholder = { Text("https://maps.app.goo.gl/…") },
                                        minLines = 2,
                                        maxLines = 4,
                                        leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("extractor_link_input"),
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                val clip = readClipboardText()
                                                if (clip.isNotBlank()) onMapsLinkChange(clip)
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Paste Link")
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                val query = android.net.Uri.encode("${scraperState.nicheQuery} in ${scraperState.cityQuery}".trim())
                                                openWebsiteUrl(
                                                    context,
                                                    "https://www.google.com/maps/search/?api=1&query=$query",
                                                )
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Open GMaps")
                                        }
                                    }

                                    Button(
                                        onClick = onExtractMapsLink,
                                        enabled = !scraperState.isExtracting,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                            .testTag("extractor_link_button"),
                                    ) {
                                        if (scraperState.isExtracting) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                strokeWidth = 2.dp,
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text("Extracting link…")
                                        } else {
                                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Extract From Link")
                                        }
                                    }
                                }

                                ExtractorMode.PASTE_TEXT -> {
                                    Text(
                                        text = "Paste copied Google Maps business text (separate multiple listings with a blank line). Parsed instantly offline.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )

                                    OutlinedTextField(
                                        value = scraperState.pasteTextInput,
                                        onValueChange = onPasteTextChange,
                                        label = { Text("Copied Google Maps listing text") },
                                        placeholder = {
                                            Text("Sunrise Bakery\n4.8 (124) · Bakery\n124 Main St, Austin, TX\n+1 555-123-4567")
                                        },
                                        minLines = 4,
                                        maxLines = 8,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("extractor_paste_input"),
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                val clip = readClipboardText()
                                                if (clip.isNotBlank()) onPasteTextChange(clip)
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                        ) {
                                            Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Paste")
                                        }

                                        Button(
                                            onClick = onExtractPastedText,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("extractor_parse_text_button"),
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.TextSnippet, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Parse Listings")
                                        }
                                    }
                                }
                            }

                            if (scraperState.isExtracting) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }

                            if (scraperState.extractionMessage != null) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = scraperState.extractionMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                    )
                                }
                            }

                            if (scraperState.errorMessage != null) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = crmColors.statusRejected.copy(alpha = 0.1f),
                                    border = BorderStroke(1.dp, crmColors.statusRejected.copy(alpha = 0.5f)),
                                ) {
                                    Text(
                                        text = scraperState.errorMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = crmColors.statusRejected,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (scraperState.extractedPlaces.isNotEmpty()) {
                    item(key = "results_toolbar") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = scraperState.defaultServiceOffered,
                                onValueChange = onDefaultServiceChange,
                                label = { Text("Service / gig to pitch (optional)") },
                                placeholder = { Text("e.g. Website redesign & local SEO") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(onClick = { onSelectAllPlaces(!allSelected) }) {
                                    Icon(
                                        imageVector = if (allSelected) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (allSelected) "Deselect all" else "Select all (${scraperState.extractedPlaces.size})")
                                }

                                TextButton(onClick = onClearPlaces) {
                                    Text("Clear")
                                }
                            }
                        }
                    }

                    items(
                        items = scraperState.extractedPlaces,
                        key = { it.uid },
                    ) { place ->
                        ExtractedLeadRowCard(
                            place = place,
                            onToggle = { onTogglePlace(place.uid) },
                            onDialPhone = { phone ->
                                dialBusinessPhone(context, phone)
                            },
                            onOpenMaps = { url ->
                                openWebsiteUrl(context, url)
                            },
                        )
                    }
                }
            }

            if (scraperState.extractedPlaces.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, crmColors.cardBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Auto-save contacts to Gmail by business name",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = autoSaveGmailContacts,
                                onCheckedChange = onAutoSaveGmailContactsChange,
                                modifier = Modifier.testTag("scraper_auto_save_gmail_switch"),
                            )
                        }

                        Button(
                            onClick = onImportSelected,
                            enabled = selectedCount > 0 && !scraperState.isImporting,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("import_scraped_leads_button"),
                        ) {
                            if (scraperState.isImporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Importing to CRM…")
                            } else {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Import $selectedCount Lead(s) to CRM")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtractedLeadRowCard(
    place: ScrapedPlace,
    onToggle: () -> Unit,
    onDialPhone: (String) -> Unit,
    onOpenMaps: (String) -> Unit,
) {
    val crmColors = LocalCrmColors.current
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (place.selected) MaterialTheme.colorScheme.primary else crmColors.cardBorder,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onToggle),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(
                checked = place.selected,
                onCheckedChange = { onToggle() },
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = place.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (place.phone.isNotBlank()) {
                        FilledTonalIconButton(
                            onClick = { onDialPhone(place.phone) },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Call,
                                contentDescription = "Call ${place.name}",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                val badge = listOfNotNull(
                    place.category.takeIf { it.isNotBlank() },
                    place.rating.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (badge.isNotBlank()) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (place.contact.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = place.contact,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (place.phone.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { onDialPhone(place.phone) },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Call,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = place.phone,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (place.email.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Email,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = place.email,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (place.address.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = place.address,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (place.website.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = place.website,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (place.hours.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = place.hours,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (place.mapsUrl.isNotBlank()) {
                    TextButton(
                        onClick = { onOpenMaps(place.mapsUrl) },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Verify in Google Maps", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
