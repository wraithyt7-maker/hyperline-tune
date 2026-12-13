package com.hyperline.tune

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun DlgFrame(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.94f).widthIn(max = 560.dp).panel(16.dp).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(title, 18f, Modifier.weight(1f), bold = true, italic = true)
                T("✕", 20f, Modifier.clickable(onClick = onClose).padding(6.dp), color = Red, bold = true)
            }
            Spacer(Modifier.height(6.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
        }
    }
}

@Composable
fun SegRow(label: String, options: List<String>, selected: Int, onSel: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        T(label, 12f, color = LocalPal.current.sub)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o ->
                HBtn(Modifier.weight(1f).height(36.dp), selected = i == selected, onClick = { onSel(i) }) { T(o, 12f, bold = i == selected) }
            }
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, 13f, Modifier.weight(1f), maxLines = 2)
        Switch(checked, onChange, colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = Red,
            uncheckedThumbColor = Color(0xFFBBBBBB), uncheckedTrackColor = Color(0xFF333333)))
    }
}

@Composable
fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        T(label, 12f, color = LocalPal.current.sub, maxLines = 2)
        Slider(value, onChange, valueRange = range, steps = steps, colors = SliderDefaults.colors(
            thumbColor = Red, activeTrackColor = Red, inactiveTrackColor = Color(0xFF444444)))
    }
}

@Composable
fun SettingsDialog(onClose: () -> Unit) {
    val pal = LocalPal.current
    DlgFrame(tr("SETTINGS"), onClose) {
        SegRow("Language", listOf("English", "Bosanski"), if (S.lang.value == "bs") 1 else 0) { S.lang.value = if (it == 1) "bs" else "en" }
        SegRow("Pressure unit", listOf("bar", "psi"), if (S.psi.value) 1 else 0) { S.psi.value = it == 1 }
        SegRow("Temperature unit", listOf("Celsius °C", "Fahrenheit °F"), if (S.fahrenheit.value) 1 else 0) { S.fahrenheit.value = it == 1 }
        SwitchRow("Dark interface", S.dark.value) { S.dark.value = it }
        Spacer(Modifier.height(6.dp))
        T("BOOST ALARM", 13f, bold = true, italic = true)
        SwitchRow("Alarm enabled (flashing panel + vibration)", S.alarmOn.value) { S.alarmOn.value = it }
        SliderRow("Alarm threshold: ${fmtP(S.alarmBar.value.toDouble())} ${unitP()} (gauge)", S.alarmBar.value, 0.5f..3.0f, 24) {
            S.alarmBar.value = (it * 10).roundToInt() / 10f
        }
        Spacer(Modifier.height(6.dp))
        T("BLUETOOTH ADAPTER", 13f, bold = true, italic = true)
        T(if (S.adapterAddr.value.isBlank()) "No adapter selected. Use CONNECT BLUETOOTH to pick one." else
            "${S.adapterName.value} (${S.adapterAddr.value}) – ${if (S.adapterBle.value) "BLE" else "Classic"}", 12f, color = pal.sub, maxLines = 3)
        if (S.adapterAddr.value.isNotBlank()) {
            HBtn(Modifier.padding(vertical = 6.dp).height(34.dp), onClick = { S.adapterAddr.value = ""; S.adapterName.value = "" }) { T("FORGET ADAPTER", 12f) }
        }
        SwitchRow("Reconnect automatically after a lost connection", S.autoReconnect.value) { S.autoReconnect.value = it }
        Spacer(Modifier.height(6.dp))
        T("DATA", 13f, bold = true, italic = true)
        SliderRow("Pause between request cycles: ${S.refreshMs.value} ms (lower = faster refresh, more ECU traffic)", S.refreshMs.value.toFloat(), 0f..1000f, 19) {
            S.refreshMs.value = (it / 50f).roundToInt() * 50
        }
        val opts = listOf(100, 250, 500, 1000)
        SegRow("Log recording interval", opts.map { "$it ms" }, opts.indexOf(S.logIntervalMs.value).coerceAtLeast(0)) { S.logIntervalMs.value = opts[it] }
        SwitchRow("Start recording automatically when connected", S.autoRecord.value) { S.autoRecord.value = it }
        Spacer(Modifier.height(8.dp))
        T("APPLICATION INFO", 13f, bold = true, italic = true)
        T("HyperLine TUNE 1.1.0 – free, open-source components only (Kotlin, Jetpack Compose). Vehicle: ${Vehicles.selected.title}.\n" +
            "Values the ECU or adapter cannot provide are shown as N/A; nothing is simulated. Manufacturer-specific Audi/VAG data " +
            "(knock retard, injector duty, …) is not read because no verified protocol is implemented.", 11f, color = pal.sub, maxLines = 12)
    }
}

@Composable
fun VinDialog(obd: ObdManager, onClose: () -> Unit) {
    val pal = LocalPal.current
    val vin by obd.vin.collectAsState()
    val st by obd.status.collectAsState()
    val scope = rememberCoroutineScope()
    var manual by remember { mutableStateOf(S.vinManual.value) }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    DlgFrame(tr("VIN"), onClose) {
        T("Vehicle: " + Vehicles.selected.title, 12f, color = pal.sub, maxLines = 3)
        if (Vehicles.selected.ecu.isNotEmpty()) T("ECU: " + Vehicles.selected.ecu, 11f, color = pal.sub, maxLines = 3)
        Spacer(Modifier.height(8.dp))
        T("VIN read from ECU", 12f, color = pal.sub)
        T(vin ?: "N/A", 20f, bold = true, color = if (vin == null) pal.sub else pal.text)
        val shown = vin ?: manual.takeIf { it.length == 17 }
        if (shown != null) {
            val audi = shown.startsWith("WAU") || shown.startsWith("WA1") || shown.startsWith("TRU")
            T(if (audi) "VIN prefix matches Audi." else "VIN prefix does not look like an Audi (WAU / WA1 / TRU) – double-check it.", 11f,
                color = if (audi) Green else Amber, maxLines = 2)
            val y = shown[9]
            if (y in '1'..'9') {
                val yr = 2000 + (y - '0')
                T("Model-year character '$y' = $yr " + if (yr == Vehicles.selected.year) "(matches ${Vehicles.selected.year})" else "(profile is ${Vehicles.selected.year})", 11f, color = pal.sub, maxLines = 2)
            }
        }
        Spacer(Modifier.height(8.dp))
        HBtn(Modifier.fillMaxWidth().height(42.dp), onClick = {
            if (!busy) scope.launch {
                busy = true; msg = "Reading VIN…"
                val r = obd.readVin()
                msg = r.error ?: "VIN read from the ECU."
                busy = false
            }
        }) { T(if (st.state == ConnState.CONNECTED) "READ VIN FROM ECU" else "READ VIN FROM ECU (connect first)", 13f, bold = true) }
        if (msg.isNotEmpty()) T(msg, 11f, Modifier.padding(top = 4.dp), color = Amber, maxLines = 3)
        Spacer(Modifier.height(12.dp))
        T("Manual VIN entry (if the ECU does not report it)", 12f, color = pal.sub, maxLines = 2)
        BasicTextField(
            value = manual,
            onValueChange = { manual = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(17) },
            singleLine = true,
            textStyle = TextStyle(color = pal.text, fontSize = 17.sp),
            cursorBrush = SolidColor(Red),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).panel(10.dp).padding(10.dp),
        )
        val valid = manual.length == 17 && manual.none { it == 'I' || it == 'O' || it == 'Q' }
        T(if (manual.isEmpty()) "" else if (valid) "Format OK (17 characters)." else "A VIN has 17 characters and never contains I, O or Q.", 11f,
            color = if (valid) Green else Amber, maxLines = 2)
        HBtn(Modifier.fillMaxWidth().padding(top = 6.dp).height(42.dp), onClick = { if (valid || manual.isEmpty()) { S.vinManual.value = manual; msg = "Saved." } }) {
            T(tr("SAVE"), 13f, bold = true)
        }
    }
}

class Found(val name: String, val address: String, val ble: Boolean, val bonded: Boolean)

@Suppress("DEPRECATION")
private fun Intent.btDevice(): BluetoothDevice? =
    if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    else getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

@SuppressLint("MissingPermission")
@Composable
fun ConnectDialog(obd: ObdManager, hasPerms: Boolean, requestPerms: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val scope = rememberCoroutineScope()
    val st by obd.status.collectAsState()
    val found = remember { mutableStateListOf<Found>() }
    var paired by remember { mutableStateOf(listOf<Found>()) }
    var scanning by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val bt = remember { (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter }

    fun refreshPaired() {
        paired = if (hasPerms && bt != null) bt.bondedDevices.map {
            Found(it.name ?: it.address, it.address, it.type == BluetoothDevice.DEVICE_TYPE_LE, true)
        } else emptyList()
    }

    val bleCb = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val d = result.device
                if (found.none { it.address == d.address }) {
                    found.add(Found(d.name ?: result.scanRecord?.deviceName ?: "BLE device", d.address, true, false))
                }
            }
        }
    }

    fun stopScan() {
        try { bt?.cancelDiscovery() } catch (_: Exception) {}
        try { bt?.bluetoothLeScanner?.stopScan(bleCb) } catch (_: Exception) {}
        scanning = false
    }

    fun startScan() {
        if (bt == null || !hasPerms) return
        found.clear(); scanning = true; note = ""
        try { bt.startDiscovery() } catch (_: Exception) {}
        try { bt.bluetoothLeScanner?.startScan(bleCb) } catch (_: Exception) {}
        scope.launch { delay(12000); if (scanning) stopScan() }
    }

    DisposableEffect(hasPerms) {
        if (!hasPerms || bt == null) {
            onDispose { }
        } else {
            val rcv = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    when (i.action) {
                        BluetoothDevice.ACTION_FOUND -> {
                            val d = i.btDevice()
                            if (d != null && found.none { it.address == d.address }) {
                                found.add(Found(d.name ?: "Unknown device", d.address, d.type == BluetoothDevice.DEVICE_TYPE_LE, d.bondState == BluetoothDevice.BOND_BONDED))
                            }
                        }
                        BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> scanning = false
                        BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                            refreshPaired()
                            val d = i.btDevice()
                            if (d != null && d.bondState == BluetoothDevice.BOND_BONDED) note = "Paired with ${d.name ?: d.address}. Tap it again to connect."
                            else if (d != null && d.bondState == BluetoothDevice.BOND_NONE) note = "Pairing failed or was cancelled."
                        }
                    }
                }
            }
            val f = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(ctx, rcv, f, ContextCompat.RECEIVER_EXPORTED)
            refreshPaired()
            onDispose {
                try { ctx.unregisterReceiver(rcv) } catch (_: Exception) {}
                stopScan()
            }
        }
    }

    fun pick(f: Found) {
        stopScan()
        if (!f.ble && !f.bonded) {
            note = "Pairing with ${f.name}… enter the PIN if asked (commonly 1234 or 0000)."
            val ok = try { bt?.getRemoteDevice(f.address)?.createBond() ?: false } catch (_: Exception) { false }
            if (!ok) note = "Pairing could not be started."
            return
        }
        S.adapterName.value = f.name; S.adapterAddr.value = f.address; S.adapterBle.value = f.ble
        obd.connect(Target(f.name, f.address, f.ble))
        onClose()
    }

    DlgFrame("Bluetooth adapter", onClose) {
        val sc = when (st.state) {
            ConnState.CONNECTED -> Green
            ConnState.DISCONNECTED -> pal.sub
            ConnState.ERROR -> Red
            else -> Amber
        }
        T(st.state.name.replace('_', ' ') + (if (st.text.isNotBlank()) " – " + st.text else ""), 12f, color = sc, maxLines = 4)
        Spacer(Modifier.height(8.dp))
        if (!hasPerms) {
            T("Bluetooth permission needed", 14f, bold = true, color = Amber)
            T("Android requires your permission before an app can find and talk to nearby Bluetooth devices. HyperLine TUNE uses it only to pair with and read " +
                "the OBD-II adapter you choose. " + (if (Build.VERSION.SDK_INT < 31) "On Android 11 and older the system groups Bluetooth scanning under Location; the app does not read your location. " else "") +
                "Nothing is sent over the internet.", 12f, maxLines = 10)
            HBtn(Modifier.fillMaxWidth().padding(top = 10.dp).height(44.dp), onClick = requestPerms) { T("GRANT PERMISSION", 14f, bold = true) }
        } else if (bt == null) {
            T("This phone has no Bluetooth.", 13f, color = Red)
        } else {
            if (!bt.isEnabled) {
                T("Bluetooth is switched off.", 13f, color = Amber)
                HBtn(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(40.dp), onClick = {
                    ctx.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { T("TURN ON BLUETOOTH", 13f, bold = true) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HBtn(Modifier.weight(1f).height(40.dp), onClick = { if (scanning) stopScan() else startScan() }) { T(if (scanning) "STOP SCAN" else "SCAN FOR ADAPTERS", 12f, bold = true) }
                if (st.state != ConnState.DISCONNECTED) {
                    HBtn(Modifier.weight(1f).height(40.dp), selected = true, onClick = { obd.disconnect(); onClose() }) { T(tr("DISCONNECT"), 12f, bold = true, color = Red) }
                }
            }
            if (S.adapterAddr.value.isNotBlank() && st.state == ConnState.DISCONNECTED) {
                HBtn(Modifier.fillMaxWidth().padding(top = 8.dp).height(42.dp), onClick = {
                    obd.connect(Target(S.adapterName.value, S.adapterAddr.value, S.adapterBle.value)); onClose()
                }) { T("RECONNECT TO ${S.adapterName.value.ifBlank { S.adapterAddr.value }}", 12f, bold = true, maxLines = 1) }
            }
            if (note.isNotEmpty()) T(note, 11f, Modifier.padding(top = 6.dp), color = Amber, maxLines = 4)
            Spacer(Modifier.height(10.dp))
            T("PAIRED DEVICES", 12f, bold = true, italic = true)
            if (paired.isEmpty()) T("None. Pair the adapter in Android settings or scan above (PIN is usually 1234 or 0000).", 11f, color = pal.sub, maxLines = 3)
            paired.forEach { DeviceRow(it, ::pick) }
            Spacer(Modifier.height(8.dp))
            T("FOUND" + if (scanning) " (scanning…)" else "", 12f, bold = true, italic = true)
            val fresh = found.filter { f -> paired.none { it.address == f.address } }
            if (fresh.isEmpty()) T(if (scanning) "Searching…" else "Nothing found yet.", 11f, color = pal.sub)
            fresh.forEach { DeviceRow(it, ::pick) }
        }
    }
}

@Composable
private fun DeviceRow(f: Found, onPick: (Found) -> Unit) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().clickable { onPick(f) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(f.name, 14f, bold = true)
            T(f.address + " · " + (if (f.ble) "BLE" else "Classic"), 10f, color = pal.sub)
        }
        T(if (f.bonded || f.ble) "CONNECT" else "PAIR", 11f, color = Red, bold = true)
    }
}
