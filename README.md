# RadarMitra

Live Wi-Fi + Bluetooth radar for Android — nearby routers and BLE devices on a
professional dark radar UI with estimated distance (metres) and direction
(compass bearing + confidence). Native Kotlin Android app (current v1.4.0; v1.0.x was Flutter).

- Website: https://radarmmitra.saptarshi0333.workers.dev
- Docs: https://radarmmitra.saptarshi0333.workers.dev/docs.html
- APK: https://radarmmitra.saptarshi0333.workers.dev/download/RadarMitra-v1.4.0.apk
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

Native build, manual toolchain like FormMitra/GhostMesh (aapt2 + kotlinc + d8,
no Gradle/Flutter). Same package and signing keystore as v1.0.x, so it updates
over the old install:

```bash
cd native && bash build.sh        # -> dist/RadarMitra-v1.4.0.apk
bash native/robo-test/run.sh      # Robolectric tests + screenshots
```

The old Flutter source remains in `lib/` + `android/` for reference.

Signing key: `android/radarmmitra.keystore` + `android/key.properties` (both gitignored).
Standard `flutter build apk --release` also works on a normal machine.

## Privacy

No account, no server, no analytics. Scan results stay in memory on the phone.
Location permission is required by Android for Wi-Fi scan results; GPS position
is never read or stored.
