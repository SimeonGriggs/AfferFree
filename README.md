# AfferFree

AfferFree is an MIT-licensed Android service for Peloton Bike, Bike+ and Tread. It starts on boot, connects directly to one USB controller and shares metrics and motor commands with other Android services over Binder. It works offline.

**USB only since 0.2.1.** AfferFree never looks up, binds to or forwards commands to Affernet. If USB hardware is missing or inaccessible, readings are unavailable and commands fail. Use the matching APK and client AAR. The earlier 0.2.0 prerelease could use Affernet on Bike and Tread tablets.

| Machine | Live metrics | Motor commands | Connections |
| --- | --- | --- | --- |
| Original Bike (V1) | Cadence, watts, resistance, sensor ADC | The resistance knob is manual | Dedicated FTDI USB serial adapter at 19,200 baud |
| Bike+ (Titan) | Cadence, watts, resistance, targets, motor position | Resistance, target power, position, homing and calibration | USB `317e:a005` |
| Tread (Prism) | Speed, incline, targets, safety key, presence, lock status when known | Speed and incline targets, belt stop | USB `317e:a004` |

**Hardware status** — Experimental. Direct Bike, Bike+ and Tread operation and motor response still require physical verification. The original Bike tablet we checked restricted the built-in serial port to the system account. That port alone cannot supply readings to this app. Tread+ (Aurora) uses a different controller.

## Install and start

Download the service APK and the client AAR from the same [GitHub release](https://github.com/doudar/AfferFree/releases) or [CI build](https://github.com/doudar/AfferFree/actions/workflows/build-release.yml). A build labeled `test-key` uses a temporary signing certificate. An installed APK with a different signature must be uninstalled before installing that build.

For a local build use JDK 17 or 21, Android SDK 36 and the included Gradle wrapper. Set `ANDROID_HOME` or use Android Studio's `local.properties`. In PowerShell, replace `DEVICE` with the intended host from `adb devices -l`.

```powershell
.\gradlew.bat :app:assembleDebug :client:assembleRelease
adb -s DEVICE install -r app/build/outputs/apk/debug/app-debug.apk
adb -s DEVICE shell am start -n org.afferfree/.Dashboard
```

Launch once after installation so Android can deliver boot broadcasts. Closing the dashboard leaves the sticky foreground service running. Boot, unlock and package updates reuse the same service. After a force-stop, launch it again. Startup polls for metrics and sends no motor commands.

Attach one supported USB controller and grant access when prompted. For the original Bike, connect a dedicated FTDI adapter to the sensor and choose AfferFree from Android's USB chooser. Access may need to be granted again after unplugging.

**Bike+ opens and closes without readings?** Use the separate [USB debug build and capture guide](docs/BIKE_PLUS_USB.md). It records interface claims, CDC setup, initial transfers and per-second byte and sample counts. Give AfferFree exclusive access to the controller during the test. A second reader can lose its connection when Android claims the USB interfaces.

## Connect another Android service

The [client library](client) provides one binding for all three machines. Copy `client/build/outputs/aar/client-release.aar` into your app's `libs` folder and add `implementation(files("libs/client-release.aar"))` to the app dependencies. The AAR declares the normal install-time permission `org.afferfree.permission.BIKE` and package visibility.

```kotlin
context.bindService(AfferFree.intent(), connection, Context.BIND_AUTO_CREATE)
```

Use `IAfferFree.Stub.asInterface(binder)` in `onServiceConnected`. Subscribe to updates, read a snapshot or send a command from a worker thread. A successful binding connects you to the Android service. Check `api.latest` for a live reading. When it is null, `api.connectionError` explains why. Snapshots expire after 500 ms. Commands are never replayed on reconnect.

- [Client integration](docs/CLIENT.md) covers the complete subscription lifecycle, units, commands and error handling.
- [Legacy Binder compatibility](docs/ANDROID.md) covers `IV1Interface`, `IBikeInterface` and `ITreadInterface` for existing clients. Bind to the AfferFree package.
- [Bike and Tread protocols](docs/EQUIPMENT.md) and [Bike+ protocol](docs/TITAN.md) document the serial formats and hardware limits.

## Desktop reader

The desktop CLI shares the Java protocol implementation and uses jSerialComm. With JDK 17 or newer, the desktop-only build works without the Android SDK. On macOS or Linux use `./gradlew` and the generated `bin/afferfree` script.

```powershell
.\gradlew.bat -PdesktopOnly :protocol:test :cli:test :cli:installDist
$af = ".\cli\build\install\afferfree\bin\afferfree.bat"
& $af replay examples/bike.bin bike
& $af replay examples/synthetic.bin
& $af replay examples/tread.bin tread
& $af encode resistance 45
& $af encode incline 3.5
& $af help
```

Each sample file contains four synthetic readings. The third Bike sample reports 86 rpm, 219.5 W and resistance 44. The third Tread sample reports 6.5 mph at 3.0% grade. The `encode` command only prints bytes.

```powershell
& $af list
& $af monitor auto
& $af monitor bike COM4
& $af monitor tread COM5
New-Item -ItemType Directory -Force captures
& $af monitor plus COM6 captures/ride.bin
& $af replay captures/ride.bin v2
& $af inspect COM6 diagnostics
```

Stop a monitor with Ctrl+C before opening the same port again. Automatic selection looks for exactly one Bike+ or Tread. Select `bike` explicitly for generic USB serial adapters. Captures require a new filename and may include equipment identifiers. Keep them private. The monitor prints the replay format for the connected controller.

## Build and release

```powershell
.\gradlew.bat :protocol:test :cli:test :app:lintDebug :client:lintDebug
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :client:assembleDebugAndroidTest
.\gradlew.bat :app:assembleRelease :client:assembleRelease :cli:distZip sourceZip
```

[Android verification](docs/ANDROID.md#verification) includes the cross-app emulator test and boot check. The [GitHub Actions workflow](.github/workflows/build-release.yml) builds and tests changes, and publishes versioned releases on a tag or manual request. See [release setup](docs/RELEASING.md) for signing, versioning and artifact verification.

## License

Original AfferFree code is under the [MIT License](LICENSE). See [third-party notices](docs/THIRD_PARTY.md) for the Gradle wrapper and desktop library. No vendor APK or extracted vendor code is distributed or required.
