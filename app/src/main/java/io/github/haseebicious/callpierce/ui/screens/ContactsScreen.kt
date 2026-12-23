package io.github.haseebicious.callpierce.ui.screens

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haseebicious.callpierce.model.CallSource
import io.github.haseebicious.callpierce.model.EmergencyContact
import io.github.haseebicious.callpierce.ui.viewmodel.MainViewModel
import java.util.UUID
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContactsScreen(
    viewModel: MainViewModel,
    onOpenQrExport: () -> Unit,
    onOpenQrImport: () -> Unit,
) {
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    var editingContact by remember { mutableStateOf<EmergencyContact?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingContact = null
                    showEditor = true
                }
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add emergency contact")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "qr_actions") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onOpenQrExport,
                        enabled = contacts.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export QR")
                    }
                    FilledTonalButton(
                        onClick = onOpenQrImport,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import QR / JSON")
                    }
                }
            }

            if (contacts.isEmpty()) {
                item(key = "empty") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Text(
                                text = "No Emergency Contacts Yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Add family members with their phone numbers AND VoIP display names/aliases (e.g., legal name on Google Meet + nickname on WhatsApp), or scan a family QR code to provision this device in 5 seconds.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(contacts, key = { it.id }) { contact ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = contact.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "Volume ${contact.volumePercent}%" +
                                            if (contact.overrideToneUri != null) " • Custom tone" else " • Default siren",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = contact.enabled,
                                    onCheckedChange = { viewModel.toggleContactEnabled(contact.id, it) },
                                )
                            }

                            if (contact.phoneNumbers.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Phones: ${contact.phoneNumbers.joinToString(", ")}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }

                            if (contact.aliases.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Aliases: ${contact.aliases.joinToString(", ")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                contact.enabledSources.forEach { src ->
                                    AssistChip(
                                        onClick = {},
                                        label = { Text(src.label, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(
                                    onClick = {
                                        editingContact = contact
                                        showEditor = true
                                    }
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Edit")
                                }
                                TextButton(onClick = { viewModel.deleteContact(contact.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Delete")
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }

    if (showEditor) {
        ContactEditorDialog(
            initial = editingContact,
            onDismiss = { showEditor = false },
            onSave = { saved ->
                viewModel.upsertContact(saved)
                showEditor = false
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContactEditorDialog(
    initial: EmergencyContact?,
    onDismiss: () -> Unit,
    onSave: (EmergencyContact) -> Unit,
) {
    val context = LocalContext.current
    var displayName by remember { mutableStateOf(initial?.displayName.orEmpty()) }
    var phoneInput by remember { mutableStateOf("") }
    var aliasInput by remember { mutableStateOf("") }
    val phones = remember { mutableStateListOf<String>().apply { addAll(initial?.phoneNumbers.orEmpty()) } }
    val aliases = remember { mutableStateListOf<String>().apply { addAll(initial?.aliases.orEmpty()) } }
    val selectedSources = remember {
        mutableStateListOf<CallSource>().apply {
            addAll(initial?.enabledSources ?: CallSource.ALL)
        }
    }
    var volume by remember { mutableFloatStateOf((initial?.volumePercent ?: 100).toFloat()) }
    var toneUri by remember { mutableStateOf(initial?.overrideToneUri) }

    // Zero-permission single-contact picker (Android grants temporary read access to chosen row URI)
    val contactPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data ?: return@rememberLauncherForActivityResult
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)?.trim().orEmpty()
                        val number = cursor.getString(1)?.trim().orEmpty()
                        if (displayName.isBlank() && name.isNotEmpty()) {
                            displayName = name
                        }
                        if (number.isNotEmpty() && number !in phones) {
                            phones.add(number)
                        }
                    }
                }
            }
        }
    }

    val ringtonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val picked: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            toneUri = picked?.toString()
        }
    }

    val audioFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            toneUri = uri.toString()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Emergency Contact" else "Edit Emergency Contact") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val pickIntent = Intent(
                            Intent.ACTION_PICK,
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        )
                        runCatching { contactPicker.launch(pickIntent) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Contacts, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Pick from Phonebook (No Permission)")
                }

                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Display Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Phone Numbers
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = { phoneInput = it },
                        label = { Text("Phone Number (e.g. +971 50...)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val trimmed = phoneInput.trim()
                            if (trimmed.isNotEmpty() && trimmed !in phones) {
                                phones.add(trimmed)
                                phoneInput = ""
                            }
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add phone")
                    }
                }
                if (phones.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        phones.forEach { num ->
                            InputChip(
                                selected = false,
                                onClick = { phones.remove(num) },
                                label = { Text(num) },
                                trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) },
                            )
                        }
                    }
                }

                // Aliases
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = aliasInput,
                        onValueChange = { aliasInput = it },
                        label = { Text("Alias / Meet Legal Name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val trimmed = aliasInput.trim()
                            if (trimmed.length >= 2 && trimmed !in aliases) {
                                aliases.add(trimmed)
                                aliasInput = ""
                            }
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add alias")
                    }
                }
                Text(
                    text = "Tip: Add aliases if Google Meet shows a full legal name while WhatsApp shows a nickname.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (aliases.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        aliases.forEach { alias ->
                            InputChip(
                                selected = false,
                                onClick = { aliases.remove(alias) },
                                label = { Text(alias) },
                                trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) },
                            )
                        }
                    }
                }

                // Sources
                Text("Allowed Call Sources", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CallSource.entries.forEach { src ->
                        val checked = src in selectedSources
                        FilterChip(
                            selected = checked,
                            onClick = {
                                if (checked && selectedSources.size > 1) {
                                    selectedSources.remove(src)
                                } else if (!checked) {
                                    selectedSources.add(src)
                                }
                            },
                            label = { Text(src.label) },
                        )
                    }
                }

                // Volume Slider
                Text(
                    text = "Alarm Siren Volume: ${volume.roundToInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(
                    value = volume,
                    onValueChange = { volume = it },
                    valueRange = 30f..100f,
                    steps = 13,
                )

                // Override Tone
                Text(
                    text = if (toneUri == null) "Tone: App Default Siren" else "Tone: Custom Override Set",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            }
                            runCatching { ringtonePicker.launch(intent) }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Alarm")
                    }
                    OutlinedButton(
                        onClick = { audioFilePicker.launch(arrayOf("audio/*")) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Audio File")
                    }
                }
                if (toneUri != null) {
                    TextButton(onClick = { toneUri = null }) {
                        Text("Reset to App Default Tone")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = displayName.isNotBlank(),
                onClick = {
                    val finalPhones = phones.toMutableList().apply {
                        val pending = phoneInput.trim()
                        if (pending.isNotEmpty() && pending !in this) add(pending)
                    }
                    val finalAliases = aliases.toMutableList().apply {
                        val pending = aliasInput.trim()
                        if (pending.length >= 2 && pending !in this) add(pending)
                    }
                    onSave(
                        EmergencyContact(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            displayName = displayName.trim(),
                            phoneNumbers = finalPhones,
                            aliases = finalAliases,
                            enabledSources = selectedSources.toSet().ifEmpty { CallSource.ALL },
                            enabled = initial?.enabled ?: true,
                            volumePercent = volume.roundToInt().coerceIn(30, 100),
                            overrideToneUri = toneUri,
                        )
                    )
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
