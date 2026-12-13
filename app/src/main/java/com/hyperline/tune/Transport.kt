package com.hyperline.tune

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.*
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread

data class Target(val name: String, val address: String, val ble: Boolean)

/** Byte pipe to an ELM327. Incoming text is buffered until the '>' prompt arrives. */
abstract class Transport {
    private val buf = StringBuilder()
    private val lock = Any()
    @Volatile var broken = false

    abstract suspend fun open(address: String)
    abstract suspend fun write(data: ByteArray)
    abstract fun close()

    protected fun push(s: String) { synchronized(lock) { buf.append(s) } }
    fun clear() { synchronized(lock) { buf.setLength(0) } }

    suspend fun readPrompt(timeoutMs: Long): String {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val s = synchronized(lock) {
                val i = buf.indexOf(">")
                if (i >= 0) { val r = buf.substring(0, i); buf.delete(0, i + 1); r } else null
            }
            if (s != null) return s.replace("\u0000", "")
            if (broken) throw IOException("Bluetooth connection lost")
            if (SystemClock.elapsedRealtime() > end) throw ObdTimeout()
            delay(8)
        }
    }
}

private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

@SuppressLint("MissingPermission")
class ClassicTransport(private val ctx: Context) : Transport() {
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override suspend fun open(address: String) {
        withContext(Dispatchers.IO) {
            val ad = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                ?: throw IOException("This phone has no Bluetooth")
            if (!ad.isEnabled) throw IOException("Bluetooth is switched off")
            val dev = ad.getRemoteDevice(address)
            ad.cancelDiscovery()
            val makers = listOf<() -> BluetoothSocket>(
                { dev.createRfcommSocketToServiceRecord(SPP) },
                { dev.createInsecureRfcommSocketToServiceRecord(SPP) },
                {
                    dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                        .invoke(dev, 1) as BluetoothSocket
                },
            )
            var last: Exception? = null
            for (mk in makers) {
                var s: BluetoothSocket? = null
                try {
                    s = mk()
                    s.connect()
                    socket = s; input = s.inputStream; output = s.outputStream
                    startReader()
                    return@withContext
                } catch (e: Exception) {
                    last = e
                    try { s?.close() } catch (_: Exception) {}
                }
            }
            throw IOException("Could not open the Bluetooth link (${last?.message ?: "unknown error"}). " +
                "Is the adapter paired, powered and in range?")
        }
    }

    private fun startReader() {
        val ins = input ?: return
        thread(isDaemon = true, name = "elm-reader") {
            val b = ByteArray(512)
            try {
                while (true) {
                    val n = ins.read(b)
                    if (n < 0) break
                    push(String(b, 0, n, Charsets.ISO_8859_1))
                }
            } catch (_: IOException) {
            }
            broken = true
        }
    }

    override suspend fun write(data: ByteArray) {
        val o = output ?: throw IOException("Not connected")
        try {
            withContext(Dispatchers.IO) { o.write(data); o.flush() }
        } catch (e: IOException) { broken = true; throw e }
    }

    override fun close() {
        broken = true
        try { socket?.close() } catch (_: Exception) {}
        socket = null; input = null; output = null
    }
}

@SuppressLint("MissingPermission")
class BleTransport(private val ctx: Context) : Transport() {
    private var gatt: BluetoothGatt? = null
    private var tx: BluetoothGattCharacteristic? = null
    private val connected = CompletableDeferred<Boolean>()
    private val services = CompletableDeferred<Boolean>()
    private val descWritten = CompletableDeferred<Boolean>()

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected.complete(true)
                g.discoverServices()
            } else {
                broken = true
                connected.complete(false); services.complete(false); descWritten.complete(false)
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            services.complete(status == BluetoothGatt.GATT_SUCCESS)
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            descWritten.complete(status == BluetoothGatt.GATT_SUCCESS)
        }
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val v = c.value ?: return
            push(String(v, Charsets.ISO_8859_1))
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun open(address: String) {
        val ad = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            ?: throw IOException("This phone has no Bluetooth")
        if (!ad.isEnabled) throw IOException("Bluetooth is switched off")
        val dev = ad.getRemoteDevice(address)
        gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        if (withTimeoutOrNull(12000) { connected.await() } != true) throw IOException("BLE connection failed")
        if (withTimeoutOrNull(12000) { services.await() } != true) throw IOException("BLE service discovery failed")
        val g = gatt ?: throw IOException("BLE connection failed")
        var rx: BluetoothGattCharacteristic? = null
        var wr: BluetoothGattCharacteristic? = null
        for (s in g.services) {
            val u = s.uuid.toString().lowercase()
            if (u.startsWith("00001800") || u.startsWith("00001801") || u.startsWith("0000180a")) continue
            for (c in s.characteristics) {
                val p = c.properties
                if (rx == null && (p and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0) rx = c
                if (wr == null && (p and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) wr = c
            }
            if (rx != null && wr != null) break
        }
        if (rx == null || wr == null) throw IOException("No serial (UART) characteristic found on this BLE device")
        tx = wr
        g.setCharacteristicNotification(rx, true)
        val d = rx.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
        if (d != null) {
            val indicate = (rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0
            d.value = if (indicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            g.writeDescriptor(d)
            withTimeoutOrNull(5000) { descWritten.await() }
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun write(data: ByteArray) {
        val g = gatt; val c = tx ?: throw IOException("BLE not ready")
        val p = c.properties
        c.writeType = if ((p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 &&
            (p and BluetoothGattCharacteristic.PROPERTY_WRITE) == 0
        ) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        c.value = data
        for (i in 0 until 6) {
            if (g != null && g.writeCharacteristic(c)) return
            delay(30)
        }
        broken = true
        throw IOException("BLE write failed")
    }

    override fun close() {
        broken = true
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null
    }
}
