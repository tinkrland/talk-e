package com.talke.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.talke.euicc.EuiccProfile
import com.talke.telephony.ForwardService
import com.talke.telephony.MmiCodes
import com.talke.telephony.VoWifiState

private fun Modifier.screen(): Modifier = this.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)

@Composable
fun StatusScreen(state: UiState, model: TalkeViewModel, modifier: Modifier = Modifier) {
    Column(modifier.screen().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Header(
            title = "talk-e",
            subtitle = "a real +1/+44 number on the sim you already have",
        )

        val card = state.card
        InfoCard(title = "card") {
            if (card == null) {
                Text("no card answered. plug the talk-e card into this phone's slot 2, or use a usb-c reader.")
            } else {
                KeyValue("eid", card.eid)
                KeyValue("profiles", state.profiles.size.toString())
                KeyValue("free memory", "${card.freeNvramKb} kb")
                KeyValue("apps on card", card.installedApplications.toString())
                KeyValue("lpac", model.readersBackendName())
            }
        }

        InfoCard(title = "line") {
            if (state.subId < 0) {
                Text("no talk-e subscription found. put the card in and reopen this screen.")
            } else {
                KeyValue("carrier", state.carrier.ifBlank { "unknown" })
                KeyValue("number", state.number.ifBlank { "not reported by the carrier" })
                KeyValue(
                    "wifi calling",
                    when (state.wifiCalling) {
                        VoWifiState.OVER_WIFI -> "active over wifi"
                        VoWifiState.OVER_CELLULAR -> "mobile network only"
                        VoWifiState.OFFLINE -> "no service"
                        VoWifiState.UNKNOWN -> "unknown"
                    },
                )
            }
        }

        InfoCard(title = "phone link") {
            KeyValue("service", if (state.linkRunning) "running" else "stopped")
            KeyValue("desktop", state.pairedDesktop ?: "not paired")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { model.startLink() }) { Text("start") }
                OutlinedButton(onClick = { model.stopLink() }) { Text("stop") }
            }
        }

        OutlinedButton(onClick = { model.refresh() }, modifier = Modifier.fillMaxWidth()) {
            Text(state.busy ?: "refresh")
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun ProfilesScreen(state: UiState, model: TalkeViewModel, modifier: Modifier = Modifier) {
    var showDownload by remember { mutableStateOf(false) }

    Column(modifier.screen(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(title = "esims", subtitle = "profiles live on the card, not in the app")

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.readers.forEach { reader ->
                val selected = reader.id == state.selectedReader
                if (selected) {
                    Button(onClick = { model.selectReader(reader.id) }) { Text(reader.label) }
                } else {
                    OutlinedButton(onClick = { model.selectReader(reader.id) }) { Text(reader.label) }
                }
            }
        }

        Button(onClick = { showDownload = true }, modifier = Modifier.fillMaxWidth()) {
            Text("load an esim")
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(state.profiles, key = { it.iccid }) { profile ->
                ProfileCard(profile, model)
            }
        }
    }

    if (showDownload) {
        DownloadDialog(
            onDismiss = { showDownload = false },
            onConfirm = { code, nickname ->
                showDownload = false
                model.downloadProfile(code, nickname)
            },
        )
    }
}

@Composable
private fun ProfileCard(profile: EuiccProfile, model: TalkeViewModel) {
    var renaming by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(profile.nickname.orEmpty()) }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(profile.label, fontWeight = FontWeight.Medium)
                Text(
                    if (profile.enabled) "enabled" else "disabled",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (profile.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            KeyValue("carrier", profile.serviceProvider ?: "unknown")
            KeyValue("iccid", profile.iccid, mono = true)
            if (profile.isTest) {
                Text("test profile", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { model.setProfileEnabled(profile, !profile.enabled) }) {
                    Text(if (profile.enabled) "disable" else "enable")
                }
                OutlinedButton(onClick = { renaming = true }) { Text("rename") }
                OutlinedButton(onClick = { model.deleteProfile(profile) }) { Text("delete") }
            }

            if (renaming) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("nickname") },
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        model.renameProfile(profile, draft.trim())
                        renaming = false
                    }) { Text("save") }
                    TextButton(onClick = { renaming = false }) { Text("cancel") }
                }
            }
        }
    }
}

@Composable
private fun DownloadDialog(onDismiss: () -> Unit, onConfirm: (String, String?) -> Unit) {
    var code by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("load an esim") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("paste the activation code from your carrier. it looks like LPA:1\$sm-dp.example.com\$ABC-123")
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("activation code") },
                    minLines = 2,
                )
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text("nickname (optional)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = code.isNotBlank(),
                onClick = { onConfirm(code, nickname.trim().ifBlank { null }) },
            ) { Text("download") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("cancel") } },
    )
}

@Composable
fun ForwardingScreen(state: UiState, model: TalkeViewModel, modifier: Modifier = Modifier) {
    var preset by remember(state.carrierPreset) { mutableStateOf(state.carrierPreset) }
    var voicemail by remember(state.voicemailNumber) { mutableStateOf(state.voicemailNumber) }
    var iccid by remember(state.talkeIccid) { mutableStateOf(state.talkeIccid) }
    var number by remember(state.talkeNumber) { mutableStateOf(state.talkeNumber) }

    Column(modifier.screen().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(
            title = "forwarding",
            subtitle = "these codes go out on the talk-e subscription only, so your local sim is untouched",
        )

        InfoCard(title = "which sim") {
            KeyValue("subscription", if (state.subId < 0) "not found" else state.subId.toString())
            KeyValue("carrier", state.carrier.ifBlank { "unknown" })
            KeyValue("number", state.number.ifBlank { "unknown" })
        }

        ForwardService.entries.forEach { service ->
            InfoCard(title = service.label) {
                KeyValue("code", MmiCodes.enable(service, voicemail.ifBlank { "+1..." }), mono = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.sendForward(service, true) }) { Text("forward") }
                    OutlinedButton(onClick = { model.sendForward(service, false) }) { Text("stop") }
                    TextButton(onClick = { model.queryForwarding(service) }) { Text("ask") }
                }
            }
        }

        InfoCard(title = "carrier") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                model.carriers().forEach { entry ->
                    if (entry.id == preset) {
                        Button(onClick = { preset = entry.id }) { Text(entry.name) }
                    } else {
                        OutlinedButton(onClick = { preset = entry.id }) { Text(entry.name) }
                    }
                }
            }
            Text(
                "the voicemail deposit number is carrier and region specific, so it is not guessed here. " +
                    "check your carrier's help page and paste it below.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = voicemail,
                onValueChange = { voicemail = it },
                label = { Text("voicemail number") },
                singleLine = true,
            )
        }

        InfoCard(title = "this sim") {
            OutlinedTextField(
                value = iccid,
                onValueChange = { iccid = it },
                label = { Text("iccid (leave blank to auto detect)") },
                singleLine = true,
            )
            OutlinedTextField(
                value = number,
                onValueChange = { number = it },
                label = { Text("the talk-e number") },
                singleLine = true,
            )
            Button(onClick = { model.saveForwardingSettings(preset, voicemail, iccid, number) }) {
                Text("save")
            }
        }
    }
}

@Composable
fun LinkScreen(state: UiState, model: TalkeViewModel, modifier: Modifier = Modifier) {
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    Column(modifier.screen().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(
            title = "phone link",
            subtitle = "sms and call alerts go to your laptop over your own wifi, sealed with a key only the two devices hold",
        )

        InfoCard(title = "paired desktop") {
            Text(state.pairedDesktop ?: "nothing paired yet")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { model.discoverDesktops() }) { Text("look for a desktop") }
                if (state.pairedDesktop != null) {
                    OutlinedButton(onClick = { model.forgetDesktop() }) { Text("forget") }
                }
            }
        }

        if (state.nearby.isNotEmpty()) {
            InfoCard(title = "on this network") {
                state.nearby.forEach { found ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("${found.deviceName ?: found.serviceName} · ${found.host}:${found.port}")
                        TextButton(onClick = { model.pairWith(found) }) { Text("pair") }
                    }
                }
            }
        }

        InfoCard(title = "pair by code") {
            Text(
                "on the desktop open phone link and press show pairing code. type its address and the eight " +
                    "characters it shows.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text("desktop address (192.168.1.x)") },
                singleLine = true,
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                label = { Text("code (XXXX-XXXX)") },
                singleLine = true,
            )
            Button(onClick = { model.pairByCode(address, code) }) { Text("pair") }
        }
    }
}

@Composable
private fun Header(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            content()
        }
    }
}

@Composable
private fun KeyValue(label: String, value: String, mono: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(
            value,
            style = if (mono) {
                MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            },
        )
    }
}
