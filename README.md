# AfferFree

An MIT-licensed Android service for the **Peloton Bike+ (Titan)**. AfferFree reads cadence, power, resistance, motor position and diagnostics over USB. Apps can request readings and control resistance through Binder. The same Java protocol library runs in a desktop serial reader.

**Hardware status** — Experimental. The protocol comes from local inspection of two AffernetService builds. Automated tests use synthetic data. Boot and background operation were verified on an Android 16 emulator. No physical Bike+ was available to confirm USB access, telemetry accuracy or motor response.

## Android

Build with JDK 17 or 21, Android SDK 36 and the included Gradle wrapper. Set `ANDROID_HOME` to the SDK directory or use Android Studio's `local.properties`. In PowerShell, run

```powershell
.\gradlew.bat :app:assembleDebug
adb -s DEVICE install -r app/build/outputs/apk/debug/app-debug.apk
adb -s DEVICE shell am start -n org.afferfree/.Dashboard
```

Replace `DEVICE` with the intended host's serial from `adb devices -l`. The APK supports Android 8 and newer. Launch it once after installation. That starts the foreground service and makes boot broadcasts available on subsequent restarts. Android can require another launch after a force-stop.

- **Boot** — The receiver starts a single sticky foreground service at locked boot, after unlock and after app updates. Closing the dashboard leaves the service running. The app does not launch the dashboard at boot.
- **USB** — Use a host with exclusive access to the controller. AfferFree looks for `317e:a005`, requests [Android USB Host permission](https://developer.android.com/develop/connectivity/usb/host) after unlock when needed, and reconnects after a disconnect. A new grant may be necessary after reattachment. The app does not uninstall or stop Peloton software.
- **Control** — Choose a command, enter its value if required and tap **Send**. Resistance, target power, auto-follow settings, stepper position, homing and calibration are built in. A successful write confirms transmission only. Check subsequent telemetry for the effect. Startup syncs the clock and polls status. It sends no motor commands.
- **Integration** — Clients must bind to `org.afferfree` and declare the normal permission `org.afferfree.permission.BIKE`. The wire descriptor stays `com.onepeloton.affernetservice.IBikeInterface`. See [Binder integration](docs/ANDROID.md) for transactions, callbacks and limitations.

The standard Bike tablet inspected here exposes `/dev/ttyO0` to the system account. It has no Titan USB interface. AfferFree does not implement the standard Bike V1 serial protocol. Using Peloton's package name or system UID is unnecessary.

## Desktop reader

Only the desktop tool depends on jSerialComm. Run the following from this directory with JDK 17 or newer. For macOS or Linux use `./gradlew` and the generated `bin/afferfree` script.

```powershell
.\gradlew.bat -PdesktopOnly :protocol:test :cli:test :cli:installDist
$af = ".\cli\build\install\afferfree\bin\afferfree.bat"
& $af replay examples/synthetic.bin
& $af encode resistance 45
& $af help
```

The example has four samples. The third reads 85 rpm, 218.25 W and resistance 42. Encoding resistance 45 prints `F5 64 59 F6 2D` without opening a port.

```powershell
& $af list
& $af monitor auto
New-Item -ItemType Directory -Force captures
& $af monitor COM4 captures/ride.bin
& $af replay captures/ride.bin v2
& $af inspect COM4 diagnostics
& $af send COM4 resistance 45
& $af send COM4 power 200
& $af send COM4 power-off
```

Use `auto` for one detected Titan or specify the serial port explicitly. Stop the monitor with Ctrl+C before using another command. Create the capture directory first. A capture file must be new. It contains complete status replies, including hardware identifiers. Keep real captures private. The optional `v2` replay flag selects the newer field overlay with homing V2. Live reads select the layout from the platform response.

## Verification

```powershell
.\gradlew.bat :protocol:test :cli:test :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
```

See [Android verification](docs/ANDROID.md#verification) for emulator tests and boot checks. See [Titan protocol](docs/TITAN.md) for byte order, fields, command examples, version differences and open questions.

Run `./gradlew sourceZip :cli:distZip` to package the independent source and desktop distribution. The source archive uses an explicit file list so local reference packages and private captures stay out.

Before treating the hardware path as verified, record the Bike+ model, host build, firmware, USB identifiers and interfaces. Identify the sensor connection and host and power roles separately from the accessory port. Compare with reference readings at rest, while pedaling and after manual knob changes. Test command effects, manual override, loss of communication and reconnect behavior. Check that old commands are never replayed. Record any discrepancies.

## License

Original AfferFree code is under the [MIT License](LICENSE). The Gradle wrapper and desktop serial library have their own [third-party notices](docs/THIRD_PARTY.md). No vendor APK, extracted code or native vendor library is required to build or run AfferFree.

## Reference builds

Both APKs came from a standard Peloton Bike tablet (`PLTN_RB1VO_2`, Android 11, build `RO.250111.A`) on 2026-12-19. The package is `com.onepeloton.affernetservice`.

| File in `apks/` | Source | Version code |
| --- | --- | --- |
| `Affernet-2.4.444-factory.apk` | Factory image under `/vendor/priv-app/AffernetServiceVendor/` | 2040444 |
| `Affernet-2.4.490-updated.apk` | Active update under `/data/app/` | 2040490 |

Both APK signatures verified with the same signing certificate. The SHA-256 checksums below identify the exact reference builds.

```text
62dd6c60b72dfd251bd25e7c113a310827ec6fa3cacc721d3967c6469981b3f8  Affernet-2.4.444-factory.apk
4bbc926f581e6132ad3b92cec0718920a8c3f5ab3670295b013276165117690f  Affernet-2.4.490-updated.apk
```

Keep the APKs and extracted vendor files in the ignored `apks/` directory. Share independent implementations, protocol notes and synthetic captures.
