# Android service and Binder integration

AfferFree has its own application ID, `org.afferfree`. An existing app that explicitly selects the stock package needs a small binding change. This project does not modify other apps, use `android.uid.system`, or require `SERIAL_PORT`.

## Bind a client

Add the following to the client manifest under `<manifest>`.

```xml
<uses-permission android:name="org.afferfree.permission.BIKE" />
<queries>
    <package android:name="org.afferfree" />
</queries>
```

The permission has normal protection level. Android grants it at install time. Any installed app declaring it can access the service, including motor commands. It is not an allowlist or an interactive consent dialog.

In a client with a `ServiceConnection` named `connection`, bind with

```kotlin
val descriptor = "com.onepeloton.affernetservice.IBikeInterface"
val intent = Intent(descriptor).setPackage("org.afferfree")
context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
```

Unbind when done. Read snapshots off the UI thread. The first six fields of a present snapshot give the core metrics. The power long is in hundredths of a watt.

```kotlin
data class Reading(val rpm: Long, val watts: Double, val position: Long,
                   val load: Long, val resistance: Int, val target: Int)

fun readBike(remote: IBinder): Reading? {
    val request = Parcel.obtain()
    val reply = Parcel.obtain()
    try {
        request.writeInterfaceToken("com.onepeloton.affernetservice.IBikeInterface")
        check(remote.transact(14, request, reply, 0))
        reply.readException()
        if (reply.readInt() == 0) return null
        return Reading(reply.readLong(), reply.readLong() / 100.0,
            reply.readLong(), reply.readLong(), reply.readInt(), reply.readInt())
    } finally {
        reply.recycle()
        request.recycle()
    }
}
```

Resistance uses transaction 7. A one-way write has no reply. Read back the reported target and current resistance separately.

```kotlin
fun setResistance(remote: IBinder, value: Int) {
    require(value in 0..100)
    val request = Parcel.obtain()
    try {
        request.writeInterfaceToken("com.onepeloton.affernetservice.IBikeInterface")
        request.writeInt(value)
        check(remote.transact(7, request, null, IBinder.FLAG_ONEWAY))
    } finally {
        request.recycle()
    }
}
```

## Compatibility surface

The target is the 2.4.490 Bike+ API. The service returns a nullable snapshot and expires readings after 500 ms without an update. Individual metric getters throw when offline. The raw 256-byte packet, frame time, error history, load-cell fields and extension data follow the six core fields in [BikeParcel](../app/src/main/java/org/afferfree/BikeParcel.java). Hardware version, legacy ADC and V3 extensions have no corresponding Titan reading and use empty, zero and null respectively.

| Transaction | Operation |
| --- | --- |
| 1–6 | RPM, raw power, stepper position, load, resistance, target |
| 7 | Set resistance, one-way or synchronous |
| 8–13 | Firmware, packet bytes, packet time, motor start and end, calibration |
| 14 | Nullable BikeData snapshot |
| 15, 16 | Register or remove a callback using a strong binder followed by a client name string |
| 19, 21, 41 | Stepper position, calibration, homing |
| 23–27 | Sleep indication, latest error code, reset local error, sensor state, global report interval in ms |
| 29–34 | Encoder, system state, error index, code, time and error array |
| 35–39 | P, Q, frame and load-cell serials, load offset |
| 42, 47, 49 | Request diagnostics, main-board serial or controller log via callbacks |
| 50–52 | Stall threshold, power target, disable power auto-follow |
| 53–56 | Ramp up, ramp down, maximum resistance, minimum RPM |
| 57–61 | Immersive resistance, baseline, clear firmware errors, set error, test feature bit 0–4 |

Callback descriptor `com.onepeloton.affernetservice.IBikeCallback` uses one-way transactions. Code 1 carries the same presence word and BikeData body as a snapshot. Code 2 carries a long error code, including 15 on connection loss. Code 3 reports estimated calibration progress, success as an int and a long error code. Codes 5 and 7 carry a presence word, size and byte array. Code 6 carries a serial string.

The bridge does not claim complete stock parity. It does not export stock fake modes, destructive provisioning, firmware updates, bootloader transitions or OTA callbacks. The sensor state, sleep indicator, calibration progress and error handling are approximations derived from controller status. Unknown transactions return false. Clients that depend on other interfaces, a signature check, or a fixed package need changes.

## Startup

The non-exported receiver handles locked boot, completed boot and package replacement. Repeated starts reuse the polling loop. Android 14 and newer use a declared special-use foreground service while the Binder endpoint waits for USB. A successful connection switches to connected-device mode. No network permission is needed. See [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) and [background start conditions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start).

The service asks for USB access after the user unlocks the host. If permission is denied, reconnect the controller and grant access. Local USB policy, competing owners and OEM boot restrictions can prevent operation. The service starts independently of the USB grant.

## Verification

Run these on a dedicated emulator after building both APKs. Replace `emulator-5554` with its actual identifier.

```powershell
$serial = "emulator-5554"
adb -s $serial install -r app/build/outputs/apk/debug/app-debug.apk
adb -s $serial install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s $serial shell am instrument -w org.afferfree.test/androidx.test.runner.AndroidJUnitRunner
adb -s $serial shell am start -W -n org.afferfree/.Dashboard
adb -s $serial shell input keyevent KEYCODE_BACK
adb -s $serial shell dumpsys activity services org.afferfree
adb -s $serial reboot
adb -s $serial wait-for-device
adb -s $serial shell getprop sys.boot_completed
adb -s $serial shell dumpsys activity services org.afferfree
```

Wait for the boot property to reach 1 before checking the service. An Android 16 emulator showed a single BikeService with `isForeground=true`, `startRequested=true`, and start reason `LOCKED_BOOT_COMPLETED` across two reboot checks. The dashboard was closed before each reboot. The tests exercise real Parcel and Binder transactions using an in-process test controller. External client compatibility and a physical USB grant are separate checks.
