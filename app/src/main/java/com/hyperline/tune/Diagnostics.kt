package com.hyperline.tune

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private val Orange = Color(0xFFFF8A3D)

@Composable
fun DiagnosticsScreen(obd: ObdManager) {
    val scope = rememberCoroutineScope()
    val pal = LocalPal.current
    var report by remember { mutableStateOf<DtcReport?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var confirm by remember { mutableStateOf(false) }

    fun read() {
        if (busy) return
        scope.launch {
            busy = true; message = null
            val r = obd.readDtcs()
            report = r
            if (r.error != null) message = r.error to true
            busy = false
        }
    }

    fun clear() {
        if (busy) return
        scope.launch {
            busy = true; message = null
            val res = obd.clearDtcs()
            if (!res.ok) message = res.message to true
            else {
                val r = obd.readDtcs()
                report = r
                message = when {
                    r.error != null -> "The ECU accepted the clear command, but re-reading failed: ${r.error}" to true
                    r.items.isEmpty() -> "ECU accepted the command and now reports no fault codes." to false
                    else -> "The ECU accepted the command, but ${r.items.size} code(s) are still reported (the fault may still be present)." to true
                }
            }
            busy = false
        }
    }

    val table: @Composable (Modifier) -> Unit = { mod ->
        Column(mod.panel(16.dp).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, null, tint = Red, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                T(tr("DIAGNOSTIC TROUBLE CODES (DTC)"), 17f, bold = true, italic = true)
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().border(1.dp, Red.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                T(tr("CODE"), 13f, Modifier.weight(1.1f), color = pal.text)
                T(tr("DESCRIPTION"), 13f, Modifier.weight(4f))
                T(tr("STATUS"), 13f, Modifier.weight(1.6f))
            }
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())) {
                val r = report
                if (r == null) T(if (busy) "Reading ECU…" else "Press READ to query the ECU.", 13f, Modifier.padding(10.dp), color = pal.sub)
                else if (r.items.isEmpty() && r.error == null) T("No fault codes reported by the ECU.", 13f, Modifier.padding(10.dp), color = Green)
                else r.items.forEach { d ->
                    val c = when {
                        d.status.contains("Permanent") -> Red
                        d.status.contains("Stored") -> Amber
                        else -> Orange
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        T(d.code, 14f, Modifier.weight(1.1f), color = c, bold = true)
                        T(d.desc, 12f, Modifier.weight(4f).padding(end = 6.dp), maxLines = 3)
                        T(d.status, 12f, Modifier.weight(1.6f), color = c, maxLines = 2)
                    }
                }
            }
        }
    }

    val info: @Composable (Modifier) -> Unit = { mod ->
        val r = report
        Column(mod.panel(14.dp).padding(12.dp).verticalScroll(rememberScrollState())) {
            T(tr("ADDITIONAL INFO"), 14f, bold = true, italic = true)
            Spacer(Modifier.height(6.dp))
            InfoRow(tr("MIL Status:"), when (r?.milOn) { true -> "ON"; false -> "OFF"; null -> "N/A" },
                when (r?.milOn) { true -> Red; false -> Green; null -> pal.sub })
            InfoRow(tr("Freeze Frame:"), when (r?.freezeAvailable) { true -> "Available"; false -> "Not available"; null -> "N/A" }, pal.text)
            InfoRow(tr("DTC Count:"), r?.let { it.items.size.toString() + (if (it.ecuCount != null && it.ecuCount != it.items.size) " (ECU: ${it.ecuCount})" else "") } ?: "N/A", pal.text)
            if (r != null && r.freezeValues.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                T("Freeze frame (${r.freezeDtc ?: "?"})", 12f, color = Amber, bold = true)
                r.freezeValues.forEach { (k, v) -> InfoRow(k, v, pal.text) }
            }
            if (r != null && r.monitors.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                T("READINESS MONITORS", 12f, color = Amber, bold = true)
                r.monitors.forEach { (k, v) -> InfoRow(k, v, if (v == "Ready") Green else Amber) }
            }
            r?.notes?.forEach { T(it, 10f, Modifier.padding(top = 6.dp), color = pal.sub, maxLines = 4) }
        }
    }

    val buttons: @Composable (Modifier) -> Unit = { mod ->
        Column(mod, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HBtn(Modifier.weight(1f).fillMaxWidth(), onClick = { read() }) {
                Icon(Icons.Default.Refresh, null, tint = Color.White, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                T(tr("READ"), 22f, bold = true, italic = true)
            }
            HBtn(Modifier.weight(1f).fillMaxWidth(), onClick = { if (!busy) confirm = true }) {
                Icon(Icons.Default.Delete, null, tint = Color.White, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                T(tr("CLEAR"), 22f, bold = true, italic = true)
            }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    table(Modifier.weight(1.9f).fillMaxHeight())
                    info(Modifier.weight(1.1f).fillMaxHeight())
                    buttons(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    table(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 330.dp))
                    info(Modifier.fillMaxWidth().heightIn(max = 260.dp))
                    buttons(Modifier.fillMaxWidth().height(170.dp))
                }
            }
        }
        val m = message
        if (busy) T("Communicating with ECU…", 12f, color = Amber)
        else if (m != null) T(m.first, 12f, color = if (m.second) Red else Green, maxLines = 3)
    }

    if (confirm) {
        DlgFrame("Clear fault codes?", { confirm = false }) {
            T("This sends the OBD-II 'clear codes' request (Mode 04) to the ECU.", 13f, maxLines = 4)
            Spacer(Modifier.height(8.dp))
            T("It also erases freeze-frame data and other useful diagnostic information, and resets the readiness monitors. " +
                "The car may fail an emissions inspection until the monitors complete again. Read and note the codes first.", 12f, color = Amber, maxLines = 8)
            Spacer(Modifier.height(8.dp))
            T("If the fault is still present the code will return. If the ECU refuses, the error is shown and nothing is reported as cleared.", 12f, maxLines = 5)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HBtn(Modifier.weight(1f).height(44.dp), onClick = { confirm = false }) { T("CANCEL", 14f, bold = true) }
                HBtn(Modifier.weight(1f).height(44.dp), selected = true, onClick = { confirm = false; clear() }) { T("CLEAR CODES", 14f, bold = true, color = Red) }
            }
        }
    }
}

@Composable
private fun InfoRow(k: String, v: String, c: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        T(k, 12f, Modifier.weight(1f), italic = true, maxLines = 2)
        T(v, 13f, color = c, bold = true, italic = true, maxLines = 2)
    }
}
