# Bike+ USB diagnostic capture

For the v0.2.1 retest, [download the diagnostic APK directly](https://github.com/doudar/AfferFree/releases/download/v0.2.1/AfferFree-0.2.1-usb-debug.apk). Other builds provide a **usb-debug** Actions artifact containing the signed debug APK, this guide and SHA256SUMS.txt. Normal release APKs omit the USB logger. The app uses direct USB only.

A v0.2.0 tester observed repeated opens with no telemetry even after confirming USB permission and isolating the controller. The one-second delay was the service retry interval. The failure stage on that Bike+ is still unknown.

## Capture one startup

Keep the Bike+ stationary, give AfferFree exclusive access to the controller and close apps that send it commands. Two owners can repeatedly interrupt each other's USB access. AfferFree does not manage other apps. Startup identifies the controller, sets its clock and requests status. No motor command or workout is needed.

1. If you downloaded a ZIP, extract it first. Replace `DEVICE` with the Bike+ entry from `adb devices -l` and `VERSION` with the version on the APK, such as `0.2.1`. Install from the folder containing the APK.

   ```sh
   adb -s DEVICE install -r AfferFree-VERSION-usb-debug.apk
   ```

   The v0.2.0 test key differs from the debug key. If Android reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, uninstall **only AfferFree** with `adb -s DEVICE uninstall org.afferfree` and repeat the install. This removes AfferFree's app data. Grant USB access again if prompted.

2. Start a fresh capture in one terminal. Leave it running.

   ```sh
   adb -s DEVICE shell am force-stop org.afferfree
   adb -s DEVICE logcat -T 1 -v threadtime -s AfferFreeUsb:I > bike-plus-usb.txt
   ```

3. In a second terminal, start AfferFree. Accept the USB prompt if shown. Let the service run for about 20 seconds after granting access.

   ```sh
   adb -s DEVICE shell am start -W -n org.afferfree/.Dashboard
   ```

4. Press Ctrl+C in the capture terminal. Closing the dashboard leaves the service running. To give up the controller after the test, run `adb -s DEVICE shell am force-stop org.afferfree` before resuming another controller app.

Share the `AfferFreeUsb` lines starting at `service=VERSION-usb-debug` through the first few summaries and retries. Include the tablet Android version and whether another controller owner was active. The trace omits serial numbers, packet contents, metric values and exception text. A full system log or USB dump is unnecessary.

## Reading the trace

| Phase or field | Expected on the reported Bike+ |
| --- | --- |
| `no-device` or `permission-required` | No supported controller selected, or waiting for an Android USB grant |
| `open`, `interfaces`, `openDevice` | `vid=0x317e pid=0xa005`, CDC-ACM, control 0, data 1, bulk IN 0x81 and OUT 0x1, 64 bytes each, `opened=true` |
| `claim-control` and `claim-data` | Both `force=true ok=true`. Android permission alone cannot establish this |
| `SET_LINE_CODING` | 115200 8N1 and `rc=7` |
| `SET_CONTROL_LINE_STATE` | DTR+RTS, value 3 and `rc=0` |
| `identify` | Four bytes out, 256 bytes in, then `platform accepted` |
| `sync-time` | One 12-byte write |
| `poll` | Four bytes out, 256 bytes in, then `first valid telemetry` and positive `samples` counts |
| `retry` | The summary retains `lastFailure`. The preceding `failed=` line gives the phase and retry delay |

During startup each bulk line reports requested bytes, the actual return code (`rc`), the remaining timeout and elapsed time. A negative result alone cannot distinguish a timeout from a disconnect. For a zero-length CDC packet, the reader continues within the same deadline. A full frame with invalid markers fails validation and the trace identifies the field, such as `field=platform-family` or `field=status-trailer`. The reader never publishes a partial frame.

The first 16 transfers per attempt are logged at most, plus transfer errors. After the first sample, use the per-second totals. `reads` and `writes` count calls, `rxBytes` and `txBytes` count transferred USB bytes, and `samples` counts validated readings. Counters reset each reporting window. After consecutive failures the service waits 1, 2, 4, then 8 seconds between attempts, with a report each second.

See Android's [USB connection API](https://developer.android.com/reference/android/hardware/usb/UsbDeviceConnection) for claim and transfer semantics.
