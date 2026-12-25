package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.LeadBounds
import com.example.data.LeadDraft
import com.example.data.LeadStatus
import com.example.ui.theme.LocalCrmColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeadFormSheet(
    initialDraft: LeadDraft,
    isFromAiScan: Boolean,
    onDismiss: () -> Unit,
    onSave: (LeadDraft) -> Unit,
    onDelete: ((String) -> Unit)?,
    onOpenScanner: () -> Unit,
    autoSaveGmailContacts: Boolean = true,
    onAutoSaveGmailContactsChange: (Boolean) -> Unit = {},
) {
    val isEditing = !initialDraft.id.isNullOrBlank()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val crmColors = LocalCrmColors.current

    var name by remember(initialDraft) { mutableStateOf(initialDraft.name) }
    var phone by remember(initialDraft) { mutableStateOf(initialDraft.phone) }
    var address by remember(initialDraft) { mutableStateOf(initialDraft.address) }
    var contact by remember(initialDraft) { mutableStateOf(initialDraft.contact) }
    var email by remember(initialDraft) { mutableStateOf(initialDraft.email) }
    var serviceOffered by remember(initialDraft) { mutableStateOf(initialDraft.serviceOffered) }
    var website by remember(initialDraft) { mutableStateOf(initialDraft.website) }
    var status by remember(initialDraft) { mutableStateOf(initialDraft.status) }
    var followup by remember(initialDraft) { mutableStateOf(initialDraft.followup) }
    var notes by remember(initialDraft) { mutableStateOf(initialDraft.notes) }

    var nameError by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isEditing) "Edit lead" else "Add lead",
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (!isEditing) {
                    OutlinedButton(
                        onClick = onOpenScanner,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DocumentScanner,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("OCR Scan")
                    }
                }
            }

            if (isFromAiScan) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                ) {
                    Text(
                        text = "Scanned offline with ML Kit OCR. Please review the details before saving.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it.take(LeadBounds.MAX_NAME)
                    if (nameError && it.isNotBlank()) nameError = false
                },
                label = { Text("Business name *") },
                placeholder = { Text("e.g. Sunrise Bakery") },
                isError = nameError,
                supportingText = if (nameError) {
                    { Text("Please enter a business name") }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lead_form_name_input"),
            )

            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it.take(LeadBounds.MAX_PHONE) },
                label = { Text("Contact number") },
                placeholder = { Text("+1 555 123 4567") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lead_form_phone_input"),
            )

            OutlinedTextField(
                value = address,
                onValueChange = { address = it.take(LeadBounds.MAX_ADDRESS) },
                label = { Text("Address") },
                placeholder = { Text("Street, city") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = contact,
                    onValueChange = { contact = it.take(LeadBounds.MAX_CONTACT) },
                    label = { Text("Contact person") },
                    placeholder = { Text("Person to ask for") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it.take(LeadBounds.MAX_EMAIL) },
                    label = { Text("Email") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = serviceOffered,
                onValueChange = { serviceOffered = it.take(LeadBounds.MAX_SERVICE) },
                label = { Text("Service / gig") },
                placeholder = { Text("What you'd offer") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = website,
                onValueChange = { website = it.take(LeadBounds.MAX_WEBSITE) },
                label = { Text("Website") },
                placeholder = { Text("https://...") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = "Pipeline Status",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LeadStatus.entries.forEach { option ->
                    val selected = status == option
                    val color = statusColorFor(option)
                    FilterChip(
                        selected = selected,
                        onClick = { status = option },
                        label = { Text(option.label) },
                        shape = RoundedCornerShape(999.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = color,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }

            OutlinedTextField(
                value = followup,
                onValueChange = { followup = it.take(LeadBounds.MAX_FOLLOWUP) },
                label = { Text("Follow-up date (YYYY-MM-DD)") },
                placeholder = { Text("2026-12-30") },
                singleLine = true,
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (followup.isNotEmpty()) {
                            IconButton(onClick = { followup = "" }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear date")
                            }
                        }
                        IconButton(onClick = { showDatePicker = true }) {
                            Icon(Icons.Filled.CalendarMonth, contentDescription = "Pick follow-up date")
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(LeadBounds.MAX_NOTES) },
                label = { Text("Notes") },
                placeholder = { Text("Call log, what they said, pricing…") },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, crmColors.cardBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Auto-save contact to Gmail",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            text = "Saves under Business Name in Google Contacts",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoSaveGmailContacts,
                        onCheckedChange = onAutoSaveGmailContactsChange,
                        modifier = Modifier.testTag("lead_form_auto_save_gmail_switch"),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val deleteId = initialDraft.id
                if (isEditing && onDelete != null && deleteId != null) {
                    OutlinedButton(
                        onClick = {
                            if (!confirmDelete) {
                                confirmDelete = true
                            } else {
                                onDelete(deleteId)
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, crmColors.statusRejected),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = crmColors.statusRejected,
                        ),
                        modifier = Modifier.testTag("lead_form_delete_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(
                                if (confirmDelete) R.string.delete_confirm else R.string.delete
                            )
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }

                Button(
                    onClick = {
                        val trimmed = name.trim()
                        if (trimmed.isEmpty()) {
                            nameError = true
                            return@Button
                        }
                        onSave(
                            initialDraft.copy(
                                name = trimmed,
                                phone = phone.trim(),
                                address = address.trim(),
                                contact = contact.trim(),
                                email = email.trim(),
                                serviceOffered = serviceOffered.trim(),
                                website = website.trim(),
                                status = status,
                                followup = followup.trim(),
                                notes = notes.trim(),
                            )
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("lead_form_save_button"),
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val millis = datePickerState.selectedDateMillis
                        if (millis != null) {
                            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                                timeZone = TimeZone.getTimeZone("UTC")
                            }
                            followup = fmt.format(Date(millis))
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("Set date")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }
}
