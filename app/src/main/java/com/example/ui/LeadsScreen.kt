package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContactPhone
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.contacts.dialBusinessPhone
import com.example.contacts.openAddressInMaps
import com.example.contacts.openWebsiteUrl
import com.example.contacts.sendBusinessEmail
import com.example.data.Lead
import com.example.data.LeadFilter
import com.example.data.LeadStatus
import com.example.ui.theme.LocalCrmColors

@Composable
fun LeadsScreen(
    leadsState: LeadsUiState,
    selectedFilter: LeadFilter,
    searchQuery: String,
    onFilterSelected: (LeadFilter) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onAddLeadClick: () -> Unit,
    onScanCardClick: () -> Unit,
    onOpenGMapScraperClick: () -> Unit,
    onEditLeadClick: (Lead) -> Unit,
    onQuickStatusClick: (Lead, LeadStatus) -> Unit,
    onAiPitchClick: (Lead) -> Unit,
    onBackupClick: () -> Unit,
    onSaveContactClick: (Lead) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val today = CrmViewModel.todayIsoDate()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
        ) {
            when (leadsState) {
                is LeadsUiState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = "Syncing your leads…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                is LeadsUiState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            border = BorderStroke(1.dp, LocalCrmColors.current.statusRejected),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Unable to sync leads",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = LocalCrmColors.current.statusRejected,
                                )
                                Text(
                                    text = leadsState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                is LeadsUiState.Success -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "pipeline_summary") {
                            PipelineSummaryBanner(
                                totalCount = leadsState.allLeads.size,
                                acceptedCount = leadsState.filterCounts[LeadFilter.ACCEPTED] ?: 0,
                                overdueCount = leadsState.overdueCount,
                                onScanClick = onScanCardClick,
                                onMapFinderClick = onOpenGMapScraperClick,
                            )
                        }

                        item(key = "filter_chips") {
                            FilterChipsRow(
                                selectedFilter = selectedFilter,
                                filterCounts = leadsState.filterCounts,
                                onFilterSelected = onFilterSelected,
                            )
                        }

                        item(key = "search_field") {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = onSearchQueryChange,
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.search_hint),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = "Search leads",
                                    )
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { onSearchQueryChange("") }) {
                                            Icon(
                                                imageVector = Icons.Filled.Clear,
                                                contentDescription = "Clear search",
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = LocalCrmColors.current.cardBorder,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("leads_search_input"),
                            )
                        }

                        if (leadsState.filteredLeads.isEmpty()) {
                            item(key = "empty_state") {
                                EmptyLeadsCard(
                                    hasAnyLeads = leadsState.allLeads.isNotEmpty(),
                                    onAddLeadClick = onAddLeadClick,
                                    onScanCardClick = onScanCardClick,
                                    onOpenGMapScraperClick = onOpenGMapScraperClick,
                                )
                            }
                        } else {
                            items(
                                items = leadsState.filteredLeads,
                                key = { it.id.ifBlank { "${it.name}_${it.hashCode()}" } },
                            ) { lead ->
                                LeadCard(
                                    lead = lead,
                                    todayIso = today,
                                    onDialPhone = { phone ->
                                        dialBusinessPhone(context, phone)
                                    },
                                    onSendEmail = { email ->
                                        sendBusinessEmail(context, email)
                                    },
                                    onOpenAddress = { address ->
                                        openAddressInMaps(context, address)
                                    },
                                    onOpenWebsite = { website ->
                                        openWebsiteUrl(context, website)
                                    },
                                    onQuickStatusClick = { newStatus ->
                                        onQuickStatusClick(lead, newStatus)
                                    },
                                    onAiPitchClick = { onAiPitchClick(lead) },
                                    onSaveContactClick = { onSaveContactClick(lead) },
                                    onEditClick = { onEditLeadClick(lead) },
                                )
                            }
                        }

                        item(key = "backup_footer") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, bottom = 84.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                OutlinedButton(
                                    onClick = onBackupClick,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, LocalCrmColors.current.cardBorder),
                                    modifier = Modifier.testTag("backup_restore_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Backup,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.backup_restore))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PipelineSummaryBanner(
    totalCount: Int,
    acceptedCount: Int,
    overdueCount: Int,
    onScanClick: () -> Unit,
    onMapFinderClick: () -> Unit,
) {
    val crmColors = LocalCrmColors.current
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(1.dp, crmColors.cardBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "Total Leads",
                    value = totalCount.toString(),
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "Won / Accepted",
                    value = acceptedCount.toString(),
                    accent = crmColors.statusAccepted,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "Overdue",
                    value = overdueCount.toString(),
                    accent = if (overdueCount > 0) crmColors.statusRejected else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onScanClick,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, crmColors.cardBorder),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_scan_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.DocumentScanner,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("OCR Scan", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onMapFinderClick,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, crmColors.cardBorder),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_gmap_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Map,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Lead Finder", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = accent,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FilterChipsRow(
    selectedFilter: LeadFilter,
    filterCounts: Map<LeadFilter, Int>,
    onFilterSelected: (LeadFilter) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LeadFilter.entries.forEach { filter ->
            val count = filterCounts[filter] ?: 0
            val selected = selectedFilter == filter
            FilterChip(
                selected = selected,
                onClick = { onFilterSelected(filter) },
                label = { Text("${filter.label} · $count") },
                shape = RoundedCornerShape(999.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    containerColor = MaterialTheme.colorScheme.surface,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = selected,
                    borderColor = LocalCrmColors.current.cardBorder,
                ),
                modifier = Modifier.testTag("filter_chip_${filter.key}"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LeadCard(
    lead: Lead,
    todayIso: String,
    onDialPhone: (String) -> Unit,
    onSendEmail: (String) -> Unit,
    onOpenAddress: (String) -> Unit,
    onOpenWebsite: (String) -> Unit,
    onQuickStatusClick: (LeadStatus) -> Unit,
    onAiPitchClick: () -> Unit,
    onSaveContactClick: () -> Unit,
    onEditClick: () -> Unit,
) {
    val crmColors = LocalCrmColors.current
    val status = lead.statusEnum
    val statusColor = statusColorFor(status)
    val isOverdue = status.isOpen && lead.followup.isNotBlank() && lead.followup < todayIso

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, crmColors.cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lead_card_${lead.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = lead.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (lead.source == "gmap_scraper" || lead.source == "ai_scan" || lead.source == "mlkit_ocr") {
                        Text(
                            text = when (lead.source) {
                                "gmap_scraper" -> "Maps Extractor Lead"
                                "mlkit_ocr" -> "ML Kit OCR Scan"
                                else -> "AI Card Scan"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (lead.phone.isNotBlank()) {
                        FilledTonalIconButton(
                            onClick = { onDialPhone(lead.phone) },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("quick_dial_button_${lead.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Call,
                                contentDescription = "Call ${lead.name}",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = statusColor.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, statusColor),
                    ) {
                        Text(
                            text = status.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            if (lead.phone.isNotBlank()) {
                MetaClickableRow(
                    icon = Icons.Filled.Call,
                    text = lead.phone,
                    tint = MaterialTheme.colorScheme.primary,
                    isBold = true,
                    onClick = { onDialPhone(lead.phone) },
                )
            }

            if (lead.contact.isNotBlank() || lead.serviceOffered.isNotBlank()) {
                val summary = listOfNotNull(
                    lead.contact.takeIf { it.isNotBlank() },
                    lead.serviceOffered.takeIf { it.isNotBlank() },
                ).joinToString("  ·  ")
                MetaStaticRow(
                    icon = if (lead.contact.isNotBlank()) Icons.Filled.Person else Icons.Filled.Build,
                    text = summary,
                )
            }

            if (lead.email.isNotBlank()) {
                MetaClickableRow(
                    icon = Icons.Filled.Email,
                    text = lead.email,
                    tint = MaterialTheme.colorScheme.primary,
                    isBold = false,
                    onClick = { onSendEmail(lead.email) },
                )
            }

            if (lead.address.isNotBlank()) {
                MetaClickableRow(
                    icon = Icons.Filled.LocationOn,
                    text = lead.address,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    isBold = false,
                    onClick = { onOpenAddress(lead.address) },
                )
            }

            if (lead.website.isNotBlank()) {
                MetaClickableRow(
                    icon = Icons.Filled.Language,
                    text = lead.website,
                    tint = MaterialTheme.colorScheme.tertiary,
                    isBold = false,
                    onClick = { onOpenWebsite(lead.website) },
                )
            }

            if (lead.followup.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = if (isOverdue) crmColors.statusRejected else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (isOverdue) {
                            "Follow up: ${lead.followup} (overdue)"
                        } else {
                            "Follow up: ${lead.followup}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (isOverdue) FontWeight.Bold else FontWeight.Medium,
                        color = if (isOverdue) crmColors.statusRejected else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (lead.notes.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = lead.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                LeadStatus.entries.drop(1).forEach { targetStatus ->
                    if (targetStatus != status) {
                        val btnColor = statusColorFor(targetStatus)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = btnColor,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onQuickStatusClick(targetStatus) },
                        ) {
                            Text(
                                text = "Mark ${targetStatus.label.lowercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onAiPitchClick)
                        .testTag("ai_pitch_button_${lead.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "AI Pitch",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, crmColors.cardBorder),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onEditClick)
                        .testTag("edit_lead_button_${lead.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Edit",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                if (lead.phone.isNotBlank() || lead.email.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, crmColors.cardBorder),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onSaveContactClick)
                            .testTag("save_gmail_contact_button_${lead.id}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContactPhone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Save Gmail",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetaClickableRow(
    icon: ImageVector,
    text: String,
    tint: Color,
    isBold: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal,
            color = tint,
        )
    }
}

@Composable
private fun MetaStaticRow(
    icon: ImageVector,
    text: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyLeadsCard(
    hasAnyLeads: Boolean,
    onAddLeadClick: () -> Unit,
    onScanCardClick: () -> Unit,
    onOpenGMapScraperClick: () -> Unit,
) {
    val crmColors = LocalCrmColors.current
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, crmColors.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!hasAnyLeads) {
                val previewPainter = if (LocalInspectionMode.current) {
                    painterResource(R.drawable.img_empty_leads)
                } else {
                    null
                }
                AsyncImage(
                    model = R.drawable.img_empty_leads,
                    contentDescription = "Empty leads illustration",
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .aspectRatio(4f / 3f)
                        .clip(RoundedCornerShape(16.dp)),
                )
            }

            Text(
                text = stringResource(if (hasAnyLeads) R.string.empty_search_title else R.string.empty_leads_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Text(
                text = stringResource(if (hasAnyLeads) R.string.empty_search_subtitle else R.string.empty_leads_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!hasAnyLeads) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onAddLeadClick,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add lead")
                    }
                    OutlinedButton(
                        onClick = onOpenGMapScraperClick,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Lead Finder")
                    }
                }
                OutlinedButton(
                    onClick = onScanCardClick,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scan Business Card (ML Kit OCR)")
                }
            }
        }
    }
}

@Composable
fun statusColorFor(status: LeadStatus): Color {
    val crmColors = LocalCrmColors.current
    return when (status) {
        LeadStatus.NEW -> crmColors.statusNew
        LeadStatus.APPROACHED -> crmColors.statusApproached
        LeadStatus.NO_REPLY -> crmColors.statusNoReply
        LeadStatus.REJECTED -> crmColors.statusRejected
        LeadStatus.ACCEPTED -> crmColors.statusAccepted
    }
}
