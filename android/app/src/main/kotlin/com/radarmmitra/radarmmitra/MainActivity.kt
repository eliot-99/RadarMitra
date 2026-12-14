package com.radarmmitra.radarmmitra

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult as BleResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import kotlin.math.*

class MainActivity : FlutterActivity(), SensorEventListener {
    private lateinit var wifi: WifiManager
    private var bleScanner: BluetoothLeScanner? = null
    private var heading = 0.0
    private var headingAccuracy = -1
    private var lastWifiScanAt = 0L
    private var wifiScanning = false

    data class Dev(
        val id: String, val kind: String, var name: String, var rssi: Int,
        var freq: Int = 0, var txPower: Int? = null, var lastSeen: Long = 0,
        var extra: String = "", val samples: MutableList<DoubleArray> = mutableListOf()
    )
    private val devices = LinkedHashMap<String, Dev>()

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { wifiScanning = false; readWifiResults() }
    }
    private val bleCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, r: BleResult) {
            val addr = r.device.address ?: return
            val name = try { r.scanRecord?.deviceName ?: r.device.name } catch (e: SecurityException) { null }
            val tx = r.scanRecord?.txPowerLevel?.takeIf { it != Int.MIN_VALUE }
            upsert(Dev("ble:$addr", "ble", name ?: "BLE device", r.rssi, 2400, tx,
                System.currentTimeMillis(), addr))
        }
        override fun onBatchScanResults(rs: MutableList<BleResult>) { rs.forEach { onScanResult(0, it) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        // startup guarded: any optional subsystem failure must not crash launch
        try { requestPerms() } catch (e: Exception) {}
        try {
            if (Build.VERSION.SDK_INT >= 33)
                registerReceiver(wifiReceiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), Context.RECEIVER_NOT_EXPORTED)
            else
                registerReceiver(wifiReceiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
        } catch (e: Exception) {}
        try {
            val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        } catch (e: Exception) {}
    }
    override fun onDestroy() {
        try { unregisterReceiver(wifiReceiver) } catch (e: Exception) {}
        try { bleScanner?.stopScan(bleCallback) } catch (e: Exception) {}
        super.onDestroy()
    }

    private fun neededPerms(): Array<String> {
        val p = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            p += Manifest.permission.BLUETOOTH_SCAN
            p += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.NEARBY_WIFI_DEVICES
        return p.toTypedArray()
    }
    private fun hasPerms() = neededPerms().all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }
    private fun requestPerms() {
        val missing = neededPerms().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 42)
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            val m = FloatArray(9); SensorManager.getRotationMatrixFromVector(m, e.values)
            val o = FloatArray(3); SensorManager.getOrientation(m, o)
            var deg = Math.toDegrees(o[0].toDouble()); if (deg < 0) deg += 360
            var diff = deg - heading
            while (diff > 180) diff -= 360; while (diff < -180) diff += 360
            heading = (heading + diff * 0.25 + 360) % 360
            headingAccuracy = e.accuracy
        }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) { headingAccuracy = a }

    private fun angDiff(a: Double, b: Double): Double {
        var d = abs(a - b) % 360; if (d > 180) d = 360 - d; return d
    }
    private fun upsert(d: Dev) {
        val old = devices[d.id]
        if (old == null) {
            d.samples.add(doubleArrayOf(heading, d.rssi.toDouble())); devices[d.id] = d
        } else {
            old.name = d.name; old.rssi = d.rssi; old.freq = d.freq
            if (d.txPower != null) old.txPower = d.txPower
            old.lastSeen = d.lastSeen; if (d.extra.isNotEmpty()) old.extra = d.extra
            val last = old.samples.lastOrNull()
            if (last == null || angDiff(last[0], heading) >= 6) {
                old.samples.add(doubleArrayOf(heading, d.rssi.toDouble()))
                if (old.samples.size > 72) old.samples.removeAt(0)
            } else if (d.rssi > last[1]) last[1] = d.rssi.toDouble()
        }
    }

    private fun freqToChannel(f: Int) = when {
        f in 2412..2472 -> (f - 2412) / 5 + 1
        f == 2484 -> 14
        f in 5000..5900 -> (f - 5000) / 5
        f in 5955..7115 -> (f - 5950) / 5
        else -> 0
    }
    private fun readWifiResults() {
        try {
            @Suppress("DEPRECATION")
            for (r in wifi.scanResults) {
                val ssid = if (r.SSID.isNullOrBlank()) "(hidden network)" else r.SSID
                upsert(Dev("wifi:${r.BSSID}", "wifi", ssid, r.level, r.frequency, null,
                    System.currentTimeMillis(), "${r.BSSID} - ch ${freqToChannel(r.frequency)}"))
            }
        } catch (e: SecurityException) {}
    }
    private fun startWifiScan() {
        val now = System.currentTimeMillis()
        if (wifiScanning || now - lastWifiScanAt < 8000) { readWifiResults(); return }
        lastWifiScanAt = now; wifiScanning = true
        try {
            @Suppress("DEPRECATION")
            if (!wifi.startScan()) { wifiScanning = false; readWifiResults() }
        } catch (e: Exception) { wifiScanning = false; readWifiResults() }
    }
    private fun startBle() {
        try {
            val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val adapter = bm.adapter ?: return
            if (!adapter.isEnabled || bleScanner != null) return
            bleScanner = adapter.bluetoothLeScanner
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build()
            bleScanner?.startScan(null, settings, bleCallback)
        } catch (e: SecurityException) {}
    }

    private fun distance(d: Dev): Double {
        val tx = d.txPower?.toDouble() ?: when {
            d.kind == "ble" -> -59.0
            d.freq > 4900 -> -45.0
            else -> -40.0
        }
        val n = if (d.kind == "ble") 2.2 else 2.7
        return 10.0.pow((tx - d.rssi) / (10 * n)).coerceIn(0.3, 120.0)
    }
    private fun bearing(d: Dev): Pair<Double?, Double> {
        if (d.samples.size < 6) return null to 0.0
        val maxR = d.samples.maxOf { it[1] }; val minR = d.samples.minOf { it[1] }
        if (maxR - minR < 4) return null to 0.0
        var sx = 0.0; var sy = 0.0; var sw = 0.0
        for (s in d.samples) {
            val w = (s[1] - minR + 1).pow(2)
            sx += w * cos(Math.toRadians(s[0])); sy += w * sin(Math.toRadians(s[0])); sw += w
        }
        val r = sqrt(sx * sx + sy * sy) / sw
        if (r < 0.25) return null to r
        var deg = Math.toDegrees(atan2(sy, sx)); if (deg < 0) deg += 360
        val coverage = d.samples.map { (it[0] / 30).toInt() }.distinct().size / 12.0
        return deg to (r * coverage).coerceIn(0.0, 1.0)
    }

    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)
        MethodChannel(engine.dartExecutor.binaryMessenger, "radarmmitra/radar")
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "requestPermissions" -> { requestPerms(); result.success(hasPerms()) }
                    "snapshot" -> {
                        if (hasPerms()) { startWifiScan(); startBle() }
                        val now = System.currentTimeMillis()
                        devices.entries.removeIf { now - it.value.lastSeen > 45000 }
                        val list = devices.values.sortedByDescending { it.rssi }.map { d ->
                            val (b, conf) = bearing(d)
                            mapOf<String, Any?>(
                                "id" to d.id, "kind" to d.kind, "name" to d.name,
                                "rssi" to d.rssi, "freq" to d.freq,
                                "distance" to distance(d), "bearing" to b,
                                "confidence" to conf, "extra" to d.extra,
                                "ageMs" to (now - d.lastSeen), "samples" to d.samples.size
                            )
                        }
                        result.success(mapOf<String, Any?>(
                            "heading" to heading, "headingAccuracy" to headingAccuracy,
                            "hasPermissions" to hasPerms(), "wifiOn" to wifi.isWifiEnabled,
                            "devices" to list
                        ))
                    }
                    "resetBearings" -> { devices.values.forEach { it.samples.clear() }; result.success(true) }
                    else -> result.notImplemented()
                }
            }
    }
}
