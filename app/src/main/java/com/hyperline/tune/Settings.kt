package com.hyperline.tune

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf

/** One persisted setting backed by Compose state, so the UI recomposes when it changes. */
@Suppress("UNCHECKED_CAST")
class Pref<T : Any>(private val sp: SharedPreferences, private val key: String, private val def: T) {
    private val state = mutableStateOf(load())

    private fun load(): T {
        val r: Any = when (def) {
            is Boolean -> sp.getBoolean(key, def)
            is Int -> sp.getInt(key, def)
            is Float -> sp.getFloat(key, def)
            else -> sp.getString(key, def as String) ?: def
        }
        return r as T
    }

    var value: T
        get() = state.value
        set(v) {
            state.value = v
            val e = sp.edit()
            when (v) {
                is Boolean -> e.putBoolean(key, v)
                is Int -> e.putInt(key, v)
                is Float -> e.putFloat(key, v)
                else -> e.putString(key, v as String)
            }
            e.apply()
        }
}

class Settings(ctx: Context) {
    private val sp = ctx.getSharedPreferences("hyperline_tune", Context.MODE_PRIVATE)
    val lang = Pref(sp, "lang", "en")
    val psi = Pref(sp, "psi", false)
    val fahrenheit = Pref(sp, "fahrenheit", false)
    val dark = Pref(sp, "dark", true)
    val alarmOn = Pref(sp, "alarm_on", true)
    val alarmBar = Pref(sp, "alarm_bar", 1.5f)
    val refreshMs = Pref(sp, "refresh_ms", 100)
    val autoReconnect = Pref(sp, "auto_reconnect", true)
    val logIntervalMs = Pref(sp, "log_ms", 250)
    val autoRecord = Pref(sp, "auto_record", false)
    val adapterName = Pref(sp, "adapter_name", "")
    val adapterAddr = Pref(sp, "adapter_addr", "")
    val adapterBle = Pref(sp, "adapter_ble", false)
    val vinManual = Pref(sp, "vin_manual", "")
    val vinDetected = Pref(sp, "vin_detected", "")
    val targetCurve = Pref(sp, "target_curve", "")
}

lateinit var S: Settings

data class Vehicle(
    val brand: String, val model: String, val gen: String, val year: Int,
    val engine: String, val power: String, val trans: String, val ecu: String = "",
) {
    val title get() = "$brand $model ($gen) $engine $power $year, $trans"
}

object Vehicles {
    val all = listOf(
        Vehicle("AUDI", "A5 Coupe", "8T", 2008, "1.8 TFSI turbo petrol", "170 hp", "6-speed manual",
            "Bosch MEDC17, part no. 8T0907115A, engine code CABD (read from your ECU file)")
    )
    val selected get() = all[0]
}

private val BS = mapOf(
    "CONNECT BLUETOOTH" to "POVEŽI BLUETOOTH", "DISCONNECT" to "PREKINI VEZU", "DIAGNOSTICS" to "DIJAGNOSTIKA",
    "ANALYSIS" to "ANALIZA", "BOOST PRESSURE" to "PRITISAK TURBINE", "REQUESTED" to "ZAHTIJEVANO",
    "ACTUAL" to "STVARNO", "MAX" to "MAKS", "TURBO PRESSURE" to "PRITISAK TURBINE",
    "INTAKE TEMP" to "TEMP. USISA", "COOLANT TEMP" to "TEMP. VODE", "OIL TEMP" to "TEMP. ULJA",
    "EXHAUST TEMP" to "TEMP. IZDUVA", "ENGINE LOAD" to "OPTEREĆENJE", "ENGINE RPM" to "OBRTAJI MOTORA",
    "THROTTLE POSITION" to "POLOŽAJ LEPTIRA", "MAP PRESSURE" to "MAP PRITISAK",
    "REQUESTED BOOST" to "ZAHTIJEVANI BOOST", "IGNITION TIMING" to "PREDPALJENJE",
    "KNOCK RETARD" to "KASNJENJE (KLOPANJE)", "FUEL PRESSURE" to "PRITISAK GORIVA",
    "INJECTOR DUTY" to "RAD INJEKTORA", "AIR/FUEL RATIO" to "SMJESA ZRAK/GORIVO",
    "BATTERY VOLTAGE" to "NAPON BATERIJE", "INTAKE PRESSURE" to "PRITISAK USISA",
    "EGT (if available)" to "EGT (ako postoji)", "READ" to "ČITAJ", "CLEAR" to "BRIŠI", "CODE" to "KOD",
    "DESCRIPTION" to "OPIS", "STATUS" to "STATUS", "DIAGNOSTIC TROUBLE CODES (DTC)" to "KODOVI GREŠAKA (DTC)",
    "ADDITIONAL INFO" to "DODATNE INFORMACIJE", "MIL Status:" to "MIL lampica:", "Freeze Frame:" to "Freeze frame:",
    "DTC Count:" to "Broj kodova:", "SETTINGS" to "POSTAVKE", "TUNING ANALYSIS" to "ANALIZA TUNINGA",
    "START RECORDING" to "POČNI SNIMANJE", "STOP RECORDING" to "ZAUSTAVI SNIMANJE", "CLOSE" to "ZATVORI",
    "SAVE" to "SPREMI", "VIN" to "VIN", "N/A" to "N/A",
)

fun tr(s: String): String = if (S.lang.value == "bs") (BS[s] ?: s) else s
