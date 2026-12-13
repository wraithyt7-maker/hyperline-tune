package com.hyperline.tune

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class HyperApp : Application() {
    lateinit var obd: ObdManager
    override fun onCreate() {
        super.onCreate()
        S = Settings(this)
        obd = ObdManager(this, S)
    }
}

class MainActivity : ComponentActivity() {
    private var granted by mutableStateOf(false)
    private val launcher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = hasPerms() }

    private fun perms(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPerms() = perms().all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        granted = hasPerms()
        val obd = (application as HyperApp).obd
        setContent { AppRoot(obd, granted) { launcher.launch(perms()) } }
    }

    override fun onResume() { super.onResume(); granted = hasPerms() }
}

enum class Dlg { CONNECT, VIN, SETTINGS }

@Composable
fun AppRoot(obd: ObdManager, hasPerms: Boolean, requestPerms: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(0) } // 0 dashboard, 1 diagnostics, 2 tuning analysis
    var dlg by remember { mutableStateOf<Dlg?>(null) }
    val pal = if (S.dark.value) DarkPal else LightPal
    val st by obd.status.collectAsState()
    CompositionLocalProvider(LocalPal provides pal) {
        Column(Modifier.fillMaxSize().carbon().safeDrawingPadding().padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HeaderBar(screen, st, { screen = if (screen == it) 0 else it }, { dlg = it })
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (screen) {
                    1 -> DiagnosticsScreen(obd)
                    2 -> TuningScreen(obd)
                    else -> DashboardHost(obd)
                }
            }
        }
        when (dlg) {
            Dlg.CONNECT -> ConnectDialog(obd, hasPerms, requestPerms) { dlg = null }
            Dlg.VIN -> VinDialog(obd) { dlg = null }
            Dlg.SETTINGS -> SettingsDialog { dlg = null }
            null -> {}
        }
    }
}

@Composable
private fun DashboardHost(obd: ObdManager) {
    val v by obd.values.collectAsState()
    val hist by obd.history.collectAsState()
    val max by obd.maxBoost.collectAsState()
    DashboardScreen(v, hist, max) { obd.resetMax() }
}

@Composable
fun HeaderBar(screen: Int, st: Status, onNav: (Int) -> Unit, onDlg: (Dlg) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val dot = when (st.state) {
        ConnState.CONNECTED -> Green
        ConnState.DISCONNECTED -> Color(0xFF888888)
        ConnState.ERROR -> Red
        else -> Amber
    }
    val logo: @Composable () -> Unit = {
        Row(Modifier.clickable { onNav(0) }, verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.hyperline_logo), "HyperLine", Modifier.height(34.dp), contentScale = ContentScale.Fit)
            Spacer(Modifier.width(4.dp))
            T("TUNE", 24f, color = Red, bold = true, italic = true)
        }
    }
    val connect: @Composable (Modifier) -> Unit = { m ->
        HBtn(m, selected = st.state == ConnState.CONNECTED, onClick = { onDlg(Dlg.CONNECT) }) {
            BtIcon(20.dp, dot)
            Spacer(Modifier.width(8.dp))
            Column {
                T(if (st.state == ConnState.DISCONNECTED) tr("CONNECT BLUETOOTH") else st.state.name.replace('_', ' '), 13f, bold = true, italic = true)
                if (st.state != ConnState.DISCONNECTED) T(st.text, 8f, color = LocalPal.current.sub)
            }
        }
    }
    val nav: @Composable RowScope.() -> Unit = {
        HBtn(Modifier.height(44.dp), onClick = { onDlg(Dlg.VIN) }) { BarcodeIcon(); Spacer(Modifier.width(8.dp)); T(tr("VIN"), 13f, bold = true, italic = true) }
        Spacer(Modifier.width(6.dp))
        HBtn(Modifier.height(44.dp), selected = screen == 2, onClick = { onNav(2) }) { T(tr("ANALYSIS"), 13f, bold = true, italic = true) }
        Spacer(Modifier.width(6.dp))
        HBtn(Modifier.height(44.dp), selected = screen == 1, onClick = { onNav(1) }) { PulseIcon(); Spacer(Modifier.width(8.dp)); T(tr("DIAGNOSTICS"), 13f, bold = true, italic = true) }
        Spacer(Modifier.width(6.dp))
        Box {
            HBtn(Modifier.height(44.dp), onClick = { menu = true }) { T(Vehicles.selected.brand, 13f, bold = true, italic = true); T(" ▾", 13f, color = Red) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                Vehicles.all.forEach { DropdownMenuItem(text = { Text(it.title) }, onClick = { menu = false }) }
            }
        }
        Spacer(Modifier.width(6.dp))
        HBtn(Modifier.size(44.dp), onClick = { onDlg(Dlg.SETTINGS) }) {
            Icon(Icons.Default.Settings, "Settings", tint = LocalPal.current.text, modifier = Modifier.size(26.dp))
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth > 760.dp) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                logo()
                Spacer(Modifier.width(10.dp))
                connect(Modifier.weight(1f).height(44.dp))
                Spacer(Modifier.width(8.dp))
                nav()
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    logo()
                    Spacer(Modifier.width(8.dp))
                    connect(Modifier.weight(1f).height(44.dp))
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp)) { nav() }
            }
        }
    }
}
