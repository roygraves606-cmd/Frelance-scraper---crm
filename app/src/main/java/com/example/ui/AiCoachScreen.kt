package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.Lead
import com.example.data.LeadStatus
import com.example.ui.theme.LocalCrmColors

@Composable
fun AiCoachScreen(
    leadsState: LeadsUiState,
    pipelineAiState: PipelineAiState,
    onAnalyzePipeline: (List<Lead>) -> Unit,
    onOpenAiPitch: (Lead) -> Unit,
    onEditLead: (Lead) -> Unit,
    modifier: Modifier = Modifier,
) {
    val crmColors = LocalCrmColors.current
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
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is LeadsUiState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = leadsState.message,
                            color = crmColors.statusRejected,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                is LeadsUiState.Success -> {
                    val leads = leadsState.allLeads
                    val dueLeads = leads.filter {
                        it.statusEnum.isOpen && it.followup.isNotBlank() && it.followup <= today
                    }.sortedBy { it.followup }

                    val coachOutput = when (pipelineAiState) {
                        is PipelineAiState.Streaming -> pipelineAiState.text
                        is PipelineAiState.Success -> pipelineAiState.text
                        else -> ""
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        item(key = "coach_hero") {
                            Card(
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, crmColors.cardBorder),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.primaryContainer),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.AutoAwesome,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        Column {
                                            Text(
                                                text = "Gemini Pipeline Coach",
                                                style = MaterialTheme.typography.titleLarge,
                                            )
                                            Text(
                                                text = "Daily follow-up priorities & conversion insights",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }

                                    // Pipeline Breakdown Bar
                                    if (leads.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(10.dp)
                                                .clip(RoundedCornerShape(999.dp)),
                                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            LeadStatus.entries.forEach { st ->
                                                val count = leads.count { it.statusEnum == st }
                                                if (count > 0) {
                                                    Box(
                                                        modifier = Modifier
                                                            .weight(count.toFloat())
                                                            .height(10.dp)
                                                            .background(statusColorFor(st))
                                                    )
                                                }
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            LeadStatus.entries.forEach { st ->
                                                val count = leads.count { it.statusEnum == st }
                                                Text(
                                                    text = "${st.label.split(" ").first()}: $count",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = statusColorFor(st),
                                                )
                                            }
                                        }
                                    }

                                    Button(
                                        onClick = { onAnalyzePipeline(leads) },
                                        enabled = pipelineAiState !is PipelineAiState.Loading,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("analyze_pipeline_button"),
                                    ) {
                                        if (pipelineAiState is PipelineAiState.Loading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                strokeWidth = 2.dp,
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text("Analyzing ${leads.size} leads…")
                                        } else {
                                            Icon(
                                                imageVector = Icons.Filled.AutoAwesome,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text("Generate Daily Action Plan")
                                        }
                                    }

                                    if (pipelineAiState is PipelineAiState.Error) {
                                        Text(
                                            text = pipelineAiState.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = crmColors.statusRejected,
                                        )
                                    }

                                    if (coachOutput.isNotBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.background,
                                            border = BorderStroke(1.dp, crmColors.cardBorder),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                text = coachOutput,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(14.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "due_header") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Follow-Up Radar (${dueLeads.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                        }

                        if (dueLeads.isEmpty()) {
                            item(key = "due_empty") {
                                Card(
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    border = BorderStroke(1.dp, crmColors.cardBorder),
                                ) {
                                    Text(
                                        text = "No overdue or today follow-ups right now. Set follow-up dates on open leads to keep momentum.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                            }
                        } else {
                            items(
                                items = dueLeads,
                                key = { it.id },
                            ) { lead ->
                                val isOverdue = lead.followup < today
                                Card(
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isOverdue) crmColors.statusRejected.copy(alpha = 0.6f) else crmColors.cardBorder
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = lead.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Text(
                                                text = if (isOverdue) "Overdue · ${lead.followup}" else "Due today · ${lead.followup}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (isOverdue) crmColors.statusRejected else MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            OutlinedButton(
                                                onClick = { onEditLead(lead) },
                                                shape = RoundedCornerShape(10.dp),
                                            ) {
                                                Text("Edit")
                                            }
                                            Button(
                                                onClick = { onOpenAiPitch(lead) },
                                                shape = RoundedCornerShape(10.dp),
                                            ) {
                                                Text("AI Pitch")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
