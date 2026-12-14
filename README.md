# RadarMitra

Live Wi-Fi + Bluetooth radar for Android — nearby routers and BLE devices on a
professional dark radar UI with estimated distance (metres) and direction
(compass bearing + confidence). Built with Flutter; scanning/compass native Kotlin.

- Website: https://radarmmitra.saptarshi0333.workers.dev
- Docs: https://radarmmitra.saptarshi0333.workers.dev/docs.html
- APK: https://radarmmitra.saptarshi0333.workers.dev/download/RadarMitra-v1.0.1.apk
- Developer: Saptarshi Ghosh

## How it works

- **Wi-Fi**: `WifiManager` scans (SSID, BSSID, frequency/channel, RSSI).
- **Bluetooth**: continuous BLE scan (`BluetoothLeScanner`, low-latency).
- **Compass**: rotation-vector sensor heading, circular-smoothed.
- **Distance**: log-distance path-loss from RSSI; TX reference −40 dBm (2.4 GHz),
  −45 dBm (5/6 GHz), advertised TX power or −59 dBm (BLE).
- **Direction**: RSSI samples tagged by heading while you rotate; bearing is the
  circular weighted mean of strongest headings, with a confidence score.
  Single-antenna phones cannot measure true angle-of-arrival — this is an estimate.

## Build

Gradle daemon cannot run in the build environment used for v1.0.0, so the APK is
packaged manually (Flutter AOT via `flutter assemble` + aapt2 + Kotlin + d8):

```bash
bash build-manual.sh   # -> dist/RadarMitra-v1.0.0.apk
```

Signing key: `android/radarmmitra.keystore` + `android/key.properties` (both gitignored).
Standard `flutter build apk --release` also works on a normal machine.

## Privacy

No account, no server, no analytics. Scan results stay in memory on the phone.
Location permission is required by Android for Wi-Fi scan results; GPS position
is never read or stored.
