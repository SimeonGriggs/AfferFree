# AfferFree

AfferFree is an MIT-licensed Android service for Peloton Bike, Bike+ and Tread. It starts on boot and shares live metrics and supported motor commands with other Android apps over Binder. It works offline.

**Original Bike** uses the tablet's SensorData service to read its built-in serial port. On tablets with Affernet, AfferFree holds a [passive binding](docs/EQUIPMENT.md#built-in-serial-port) to reduce interference from Peloton's home app. All internal serial readings still come from SensorData.

| Machine | Live metrics | Motor commands | Connections |
| --- | --- | --- | --- |
| Original Bike (V1) | Cadence, watts, resistance, sensor ADC when available | Manual resistance knob | Built-in serial via SensorData on RB1VO/RB1VQ tablets, or dedicated FTDI USB serial |
| Bike+ (Titan) | Cadence, watts, resistance, targets, motor position | Resistance, target power, position, homing and calibration | USB `317e:a005` |
| Tread (Prism) | Speed, incline, targets, safety key, presence, lock status when known | Speed and incline targets, belt stop | USB `317e:a004` |

**Hardware status** — Experimental. A separate Android app received [live SensorData readings on a stationary original Bike](docs/EQUIPMENT.md#hardware-verification). A [Bike+ tester](https://github.com/doudar/AfferFree/issues/1) reported working USB telemetry. Original Bike readings under load, the FTDI adapter and physical Tread operation still need verification. Tread+ (Aurora) uses a different controller.

## Tread fork: physical controls, Tread Lock and screen lights

This fork is tuned for a dedicated Peloton Tread (`PLTN-TTR01`, Prism USB controller). It keeps the
upstream metrics and motor-command API and adds everything needed to use the Tread's own controls
alongside another Android app without the stock Peloton stack running. What differs from upstream:

- **Dials work locally.** Right dial rotation changes the speed target by 0.1 mph per detent; left
  dial rotation changes the incline target by 0.5 % per detent. The encoders report a 2-bit
  quadrature state, so one detent is a full four-quarter-step cycle. Only physical dial input may
  start a stopped belt, and only with the safety key in and the runner detected; incline works
  without runner detection. Software commands (Binder 45/46) still never start a stopped belt.
- **Jump buttons are left to the firmware.** The controller itself advances speed to the next
  whole mph and incline to the next whole percent when the dial button is pressed. The fork only
  records the button press as user activity and does not add a second software step, so one press
  is one jump instead of a double increment.
- **Tread Lock is recreated, not removed.** After 45 seconds without input (`LOCK_IDLE_MS`, the
  stock Peloton timeout) the fork sends the controller's lock request. A full-screen passcode pad
  (`Enter Tread Lock Passcode`) is shown whenever the controller reports locked. The default
  passcode is `1843`; override it with the `pin` string in the `tread_lock` SharedPreferences file
  (`adb shell` or a first-run preference). Only a correct passcode arms an unlock. The fork never
  unlocks automatically: the user must enter the PIN. Unlock requests are retried while the
  controller's smartcard wakes (lock requests are ignored while it is asleep) for up to 6 seconds.
- **Screen and control lights follow the Android display.** Screen-on and screen-off broadcasts
  are forwarded with Peloton's screen notification (`0xF72834F4`, 1 = on, 0 = off), so the
  smartcard and the stop/dial LEDs sleep when the Tread display is turned off and wake with it.
  While the display is on, a controller that has fallen asleep is woken again. This replaces the
  upstream behaviour where nothing told the controller the screen had gone dark.
- **Activity polls reset the controller's lock timer.** The poll request (`0xF7F602F4`) carries
  activity flag 1 on physical dial/button input, keypad taps, belt motion, software adjustments
  and unlock requests, and 0 otherwise.
- **1-byte motor frames and no-runner incline.** Speed/incline commands use the Tread's one-byte
  data area, and incline targets are accepted without runner detection (matching the machine's
  own incline dial).
- **Tread test/diagnostics UI.** The Dashboard has `−` / `+` buttons beside the speed and grade
  readings (speed in 1 mph steps, grade in 0.5 % steps) for testing software control. The fork
  logs status-byte changes as `AfferFreeTread: changed <offset>:<old>-><new>` and prints the state
  transitions it acts on. This debug build reports version `0.4.0-usb-debug`.
- **Overlay permission.** The passcode pad is a `TYPE_APPLICATION_OVERLAY` window, so grant
  "Display over other apps" once (`adb shell appops set org.afferfree SYSTEM_ALERT_WINDOW allow`,
  or the Android app settings). The foreground service starts at boot and after package updates.
- **Keeps the in-class state alive.** Like Peloton's stack, the fork sends the in-class control
  request every 3 seconds while connected.

Build and install the fork the same way as upstream:

```powershell
.\gradlew.bat :protocol:test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```


## Install and start

Download the service APK and the client AAR from the same [GitHub release](https://github.com/doudar/AfferFree/releases) or [CI build](https://github.com/doudar/AfferFree/actions/workflows/build-release.yml). A build labeled `test-key` uses a temporary signing certificate. An installed APK with a different signature must be uninstalled before installing that build.

For a local build use JDK 17 or 21, Android SDK 36 and the included Gradle wrapper. Set `ANDROID_HOME` or use Android Studio's `local.properties`. In PowerShell, replace `DEVICE` with the intended host from `adb devices -l`.

```powershell
.\gradlew.bat :app:assembleDebug :client:assembleRelease
adb -s DEVICE install -r app/build/outputs/apk/debug/app-debug.apk
adb -s DEVICE shell am start -n org.afferfree/.Dashboard
```

Launch once after installation so Android can deliver boot broadcasts. Closing the dashboard leaves the sticky foreground service running. Boot, unlock and package updates reuse the same service. After a force-stop, launch it again. Startup polls for metrics and sends no motor commands.

On an original Bike tablet, leave SensorData installed and unlock the tablet. AfferFree selects it automatically when there is no selected USB controller. **Only one reader can hold the built-in serial port.** Close other apps using the sensors. If two consecutive reads fail while AfferFree holds the passive binding, it releases the binding and asks Android once to stop the Affernet service. Other clients can keep it running.

For USB, attach one supported controller and grant access when prompted. For a dedicated original Bike FTDI adapter, choose AfferFree from Android's USB chooser. A selected USB controller takes priority. Access may need to be granted again after unplugging.

**Bike+ opens and closes without readings?** Use the separate [USB debug build and capture guide](docs/BIKE_PLUS_USB.md). It records interface claims, CDC setup, initial transfers and per-second byte and sample counts. Give AfferFree exclusive access to the controller during the test. A second reader can lose its connection when Android claims the USB interfaces.

## Connect another Android service

The [client library](client) provides one binding for all three machines. Copy `client/build/outputs/aar/client-release.aar` into your app's `libs` folder and add `implementation(files("libs/client-release.aar"))` to the app dependencies. The AAR declares the normal install-time permission `org.afferfree.permission.BIKE` and package visibility.

```kotlin
context.bindService(AfferFree.intent(), connection, Context.BIND_AUTO_CREATE)
```

Use `IAfferFree.Stub.asInterface(binder)` in `onServiceConnected`. Subscribe to updates, read a snapshot or send a command from a worker thread. A successful binding connects you to the Android service. Check `api.latest` for a live reading. When it is null, `api.connectionError` explains why. Use `AfferFree.isFresh(sample)` to expire cached readings after 500 ms for USB or 1 second for SensorData. Commands are never replayed on reconnect.

Use the matching APK and AAR from 0.3.0 or later for SensorData. Existing 0.2.1 clients and new clients using `AfferFree.usbIntent()` receive USB readings only.

- [Optional Grupetto fallback](docs/CLIENT.md#optional-grupetto-fallback) lets an app use Grupetto's live measurements when standalone AfferFree is unavailable.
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

[Android verification](docs/ANDROID.md#verification) includes the cross-app emulator test and boot check. The [GitHub Actions workflow](.github/workflows/build-release.yml) builds and tests pull requests. Each merge or direct push to `main` automatically increments the patch version and Android version code, then publishes a standard [GitHub release](https://github.com/doudar/AfferFree/releases) after verification. See [release setup](docs/RELEASING.md) for signing, versioning and artifact verification.

## License

Original AfferFree code is under the [MIT License](LICENSE). See [third-party notices](docs/THIRD_PARTY.md) for the Gradle wrapper and desktop library. No vendor APK or extracted vendor code is distributed. Only the built-in serial connection requires SensorData on the tablet.
