package com.oleroma.gyrophone.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.oleroma.gyrophone.core.net.HostAction
import com.oleroma.gyrophone.core.net.KeyStatus
import com.oleroma.gyrophone.link.LinkState
import com.oleroma.gyrophone.link.LinkStats
import com.oleroma.gyrophone.link.TransportKind
import com.oleroma.gyrophone.runtime.GamepadRuntime
import com.oleroma.gyrophone.wifi.DiscoveredHost
import com.oleroma.gyrophone.wifi.WifiLink

/** Connect tab, Wi-Fi: the PC companion's status, paired and found PCs, and link quality. */
@Composable
internal fun WifiPanel(runtime: GamepadRuntime, reading: LinkReading, modifier: Modifier = Modifier) {
    val wifi = runtime.wifi
    val state by runtime.linkState.collectAsStateWithLifecycle()
    val paired by wifi.paired.collectAsStateWithLifecycle()
    val found by wifi.found.collectAsStateWithLifecycle()
    val nothingFound by wifi.nothingFound.collectAsStateWithLifecycle()
    val pairing by wifi.pairing.collectAsStateWithLifecycle()
    val notice by wifi.notice.collectAsStateWithLifecycle()
    val current by wifi.currentHostId.collectAsStateWithLifecycle()
    val pairedByKey by wifi.pairedByKey.collectAsStateWithLifecycle()
    val qr by wifi.qrPairing.collectAsStateWithLifecycle()
    var scanError by rememberSaveable { mutableStateOf<String?>(null) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { scanError = wifi.scanQr(it) } // null contents: the user backed out
    }
    var address by rememberSaveable { mutableStateOf("") }
    val connected = state is LinkState.Connected
    val sessionActive = state is LinkState.Connected || state is LinkState.Connecting || state is LinkState.HostSilent

    Searchable(
        "Wi-Fi", "PC connection status scan QR code pair new phone paired PCs found on this network enter PC address IP connect disconnect forget",
        *paired.map { it.name }.toTypedArray(), *found.map { it.name }.toTypedArray(),
    ) { Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val st = state) {
            is LinkState.Connected -> LinkReadout(st.name, st.detail, TransportKind.WIFI, reading)
            else -> NextStep(wifiStep(st, paired.isNotEmpty(), found, wifi))
        }
        notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (sessionActive && pairedByKey) {
            // A key session has no row under Paired PCs, so it gets its own Disconnect.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Paired by key", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { wifi.disconnect() }) { Text("Disconnect") }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "New PC? On the PC choose Pair new phone and scan its QR code.",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = {
                scanError = null
                wifi.dismissQr()
                scanner.launch(
                    ScanOptions()
                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Scan the QR code in GyroPhone Companion")
                        .setBeepEnabled(false)
                        .setOrientationLocked(false),
                )
            }) { Text("Scan QR code") }
        }
        scanError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        qr?.let { q ->
            Text(
                q.message,
                color = if (q.finished && !q.ok) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        SettingsGroupTitle("Paired PCs")
        if (paired.isEmpty()) Text("None yet. Start GyroPhone Companion on the PC; it appears below.", style = MaterialTheme.typography.bodySmall, color = GpColor.textDim)
        paired.forEach { host ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val inUse = sessionActive && current == host.hostIdHex
                // The PC forgot this phone: Connect could only fail. It is offered for pairing under Found on this network.
                val forgotten = !inUse && found.any { it.hostIdHex == host.hostIdHex && it.forgotPhone }
                Column(Modifier.weight(1f)) {
                    Text(host.name)
                    if (forgotten) Text("Forgot this phone: pair again below", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                when {
                    inUse -> OutlinedButton(onClick = { wifi.disconnect() }) { Text("Disconnect") }
                    !forgotten -> OutlinedButton(onClick = { wifi.connect(host.hostIdHex) }) { Text("Connect") }
                }
                OutlinedButton(onClick = { wifi.forget(host.hostIdHex) }) { Text("Forget") }
            }
        }

        SettingsGroupTitle("Found on this network")
        if (found.isEmpty()) {
            Text(
                if (nothingFound) {
                    "No PC found: check that the PC app is running, the network is Private, and the router has no client isolation"
                } else if (connected) {
                    "Not looking while connected."
                } else {
                    "Looking…"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        found.forEach { host ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(host.name)
                    Text(
                        host.address + (if (host.busy) " · in use by another phone" else "") +
                            (if (!host.vigemOk) " · no gamepad driver" else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    keyHint(host.name, host.keyStatus)?.takeIf { !host.paired || host.forgotPhone }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                val inUse = sessionActive && current == host.hostIdHex
                if (!inUse) when (host.action) {
                    HostAction.CONNECT_BY_KEY -> OutlinedButton(onClick = { wifi.connectByKey(host.hostIdHex) }) { Text("Connect") }
                    HostAction.CONNECT -> OutlinedButton(onClick = { wifi.connect(host.hostIdHex) }) { Text("Connect") }
                    HostAction.PAIR -> Button(onClick = { wifi.pair(host) }) { Text(if (host.forgotPhone) "Pair again" else "Connect") }
                    HostAction.OPEN_PAIRING -> Text("On the PC choose Pair new phone", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        SettingsGroupTitle("Enter PC address")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                label = { Text("e.g. 192.168.1.20") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            OutlinedButton(onClick = { wifi.connectByIp(address) }, enabled = address.isNotBlank()) { Text("Find") }
        }

    } }

    pairing?.let { view ->
        PairDialog(view, onConfirm = { wifi.confirmPair() }, onCancel = { wifi.cancelPair() }, onDismiss = { wifi.dismissPair() })
    }
}

/** Why key pairing with a PC does not work yet, or null. */
private fun keyHint(name: String, status: KeyStatus): String? = when (status) {
    KeyStatus.PC_LACKS_PHONE -> "$name doesn't know this phone yet: scan its QR code (Pair new phone on the PC)"
    KeyStatus.PHONE_LACKS_PC -> "This phone doesn't know $name yet: scan its QR code (Pair new phone on the PC)"
    KeyStatus.READY, KeyStatus.NONE -> null
}

/** What to do next in [state], not connected: the first PC in [found] that can be used now, else getting one to show up. */
private fun wifiStep(state: LinkState, paired: Boolean, found: List<DiscoveredHost>, wifi: WifiLink): LinkStep {
    val status = when (state) {
        LinkState.Off -> "Wi-Fi link is off"
        is LinkState.Failed -> "Problem: " + state.reason
        else -> "Not connected"
    }
    val problem = state is LinkState.Failed
    val known = found.firstOrNull { it.action == HostAction.CONNECT_BY_KEY || it.action == HostAction.CONNECT }
    val open = found.firstOrNull { it.action == HostAction.PAIR }
    return when {
        state is LinkState.Pairing -> LinkStep("Pairing", "Pairing with ${state.host}…")
        state is LinkState.Connecting -> LinkStep("Connecting", "Connecting to ${state.name}…")
        state is LinkState.HostSilent -> LinkStep("Reconnecting", "${state.name} is not answering. Is it awake, with GyroPhone Companion running?", problem = true)
        known != null -> LinkStep(status, "${known.name} is ready.", problem, "Connect") {
            if (known.action == HostAction.CONNECT_BY_KEY) wifi.connectByKey(known.hostIdHex) else wifi.connect(known.hostIdHex)
        }
        open != null -> LinkStep(status, "${open.name} is waiting for a phone.", problem, "Pair") { wifi.pair(open) }
        found.isNotEmpty() -> LinkStep(status, "On ${found.first().name}, choose Pair new phone.", problem)
        else -> LinkStep(status, if (paired) "Start GyroPhone Companion on the PC." else "Start GyroPhone Companion on the PC, then scan its QR code.", problem)
    }
}

/** Connect tab, Wi-Fi: how the link does (rates, loss, latency) and whether it runs over USB. */
@Composable
fun WifiLinkSection(stats: LinkStats) = Searchable(
    "Link quality", "sent loss latency RTT USB cable tethering low-latency Wi-Fi faster by cable",
) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Sent ${stats.sentPerSecond}/s" +
                (stats.hostRxPerSecond?.let { " · PC got $it/s" } ?: "") +
                (stats.lossPercent?.let { " · loss " + "%.1f".format(it) + " %" } ?: ""),
        )
        if (stats.latP50Ms != null || stats.rttMs != null) {
            Text(
                listOfNotNull(
                    stats.latP50Ms?.let { "latency p50 " + "%.1f".format(it) + " ms" },
                    stats.latP99Ms?.let { "p99 " + "%.1f".format(it) + " ms" },
                    stats.rttMs?.let { "RTT " + "%.1f".format(it) + " ms" },
                ).joinToString(" · ").replaceFirstChar { it.uppercase() },
            )
        }
        Text(
            if (stats.hotspot) "Over this phone's hotspot, with the PC joined to it (Wi-Fi takes over when the hotspot goes off)"
            else if (stats.ethernet) "Over the phone's Ethernet adapter (Wi-Fi takes over when the cable comes out)"
            else if (stats.usb) "Over " + (if (stats.usbDirect) "the USB cable" else "USB tethering") + " (Wi-Fi takes over when the cable comes out)"
            else "Low-latency Wi-Fi: " + (if (stats.lowLatencyLock == true) "on" else "off") + " (keep GyroPhone on screen)",
            style = MaterialTheme.typography.bodySmall,
        )
        if (!stats.usb) {
            Text(
                "Faster by cable: plug the phone into the PC. With USB debugging on, the PC app switches it to a " +
                    "direct link by itself (allow GyroPhone when the phone asks). USB tethering works too.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
} }
