# Original Bike and Tread protocols

The Android service and desktop CLI use the same parsers. All offsets below are zero-based. The live transports are exclusive. Do not connect a second serial reader to a port in use by another service.

## Source selection

AfferFree checks the tablet's `peloton_platform` setting. On a `v1`, `prism`, `prism-l` or `prism-b` installation with the system sensor service, it registers for the corresponding Binder callbacks after unlock. It uses its own package name. There is no need to stop or replace the installed package or change serial device permissions. The original Bike tablet tested here restricted its internal serial port to the system account.

For independent operation, use a supported USB controller or dedicated serial adapter with a host that has permission to open it. AfferFree checks the controller identity before using the Bike+ or Tread protocol. It does not select a machine based on tablet model or the mere presence of a Binder action. A generic FTDI adapter is considered on Android only after a USB grant. Unplugging a controller discards its readings and its outstanding commands.

## Original Bike

Use a dedicated port at **19,200 baud, 8N1**, with no flow control. Android supports the FT232R and FT231X identifiers `0403:6001` and `0403:6015`. Each FTDI bulk input packet has a two-byte status prefix. The 19,200 baud divisor is 156.25, encoded as `809C`. See the [FTDI USB protocol definitions](https://github.com/torvalds/linux/blob/master/drivers/usb/serial/ftdi_sio.h).

| Measurement | Request in hex | Reply digits | Reading |
| --- | --- | --- | --- |
| Cadence | `F5 41 36 F6` | 3 | rpm |
| Power | `F5 44 39 F6` | 5 | tenths of a watt |
| ADC | `F5 4A 3F F6` | 4 | raw sensor value |
| Resistance | `F5 49 3E F6` | 3 or 4 | manual knob level 0–100 |

Requests contain a start byte, measurement ID, sum of the first two bytes modulo 256 and terminator. Replies use `F1 ID LENGTH DIGITS SUM F6`. The ASCII digits are least significant first. The sum covers the header, length and digits modulo 256. For example, the power digits `59120` represent 2,195 tenths or 219.5 W. Binder BikeData uses hundredths of a watt. The unified AAR reports watts directly.

A complete round yields one reading. The live reader rejects a mismatched measurement, bad length, non-decimal digit, checksum failure, timeout or incomplete round. The capture reader also accepts a missing ADC field and the tablet's 12-byte zero-padded fields. Some controllers return an 11-byte combined `E1` reply with a six-byte binary payload and XOR checksum. AfferFree reports the sensor's own watt value on that path. Its low-cadence behavior has not been checked on hardware.

An explicit calibration-table read requests indices 0 through 30 using `F7 INDEX SUM F6`. The direct path expects a four-digit `F1 F7` reply for each. It never writes the table. Tablet clients receive the active table from the system service. Calibration corrections or power estimates maintained by other apps can differ from direct sensor readings.

### Hardware verification

On an Android 11 original Bike tablet, the integration test received 48 callback frames at rest, read all 31 calibration points and independently decoded the embedded raw cadence, power, resistance and ADC fields. The four values matched the tablet in that check. The temporary apps were removed afterward. Moving tests, independent FTDI access and the direct calibration-table request still need hardware confirmation.

## Tread

This implementation targets **Prism**, USB `317e:a004` at 115,200 baud. Tread+ (Aurora) has a different protocol.

### Discovery and polling

1. Send `F5 00 26 F6`. The 256-byte reply starts with `DE AD FE ED C0 FF EE C0`. Little-endian firmware minor and major shorts are at 24 and 26.
2. From version 2.30, read the feature bitmap at 32. Bit 3 advertises checked footers. Bit 7 advertises the sleep and lock field. A checked platform reply has an eight-bit sum over bytes 0–250 at 251 and `FE ED DE AD` at 252.
3. Send an 88-byte little-endian request. Offsets 0, 4, 8 and 12 hold the 32-bit magic `C0DEFEED`, operation, data length and command type 2. The 64-byte data area starts at 16. Offset 80 holds the sum of bytes 0–79 modulo 65536. Bytes 82–83 are zero. The final word is `DEADBEEF`.
4. Poll operation `F7F602F4` has one zero byte of data. It leaves the inactivity timer alone. Firmware before 2.22 returns 206 bytes. Newer firmware returns 256 bytes. Every report begins with `C0 EE FF C0`. For checked reports, require `EF BE AD DE` at 250 and the big-endian sum of bytes 0–249 at 254.

| Offset | Status value |
| --- | --- |
| 16–19 | Motor board firmware |
| 52 | Motor board state. `AA` is normal |
| 54–57 | Error flags |
| 87–91 | Speed unit, ratio, maximum speed, maximum grade, zero-incline ADC |
| 92–95 | Actual speed, actual grade, target speed, target grade in tenths |
| 96–97 | Person present and detection enabled |
| 108–111 | Smartcard firmware |
| 128 | Smartcard state. `AA` is awake |
| 134–135 | Emergency key and action button |
| 139 | Safety line |
| 152–153 | Motor rpm field. The compatibility reader uses the low byte |
| 195 | Control flags in the low nibble |
| 201 | Health in the low seven bits |
| 202–205 | Sleep and lock state when bit 7 is present. Zero is awake and unlocked |

### Motor requests

The speed operation is `F70915F4` and incline is `F70A16F4`. Both carry the target in byte 16 and a zero-padded data length of 64. An 84-byte reply must match the command and header. For checked replies, require a little-endian sum at 76 and final word at 80. A failed request invalidates the direct session. Control requests are never retried automatically.

On a tablet, AfferFree forwards transactions 45 and 46 to the Tread service. It checks a recent sensor report, the safety key, lock events and controller state. Direct USB adjustments require a checked report with the advertised lock field. Firmware without it can still provide readings and accept a stop request. The software never changes the PIN, overrides the key, enables a locked belt or starts a stopped belt remotely.

On both transports, a stop request blocks further positive speed requests on that connection until the Tread reports both actual and target speed at zero and then reports a local restart. A delayed tablet callback from before the stop cannot satisfy this check. A second stop request can always pass.

Speed and grade requests use the [published Tread ranges and increments](https://www.onepeloton.com/en-GB/tread/specs), bounded by the reported maxima. See [Peloton's Tread Lock description](https://support.onepeloton.com/s/article/360060884531-Tread-Lock?language=en_US). Use the physical controls for emergency stopping. A Binder or USB acknowledgement cannot confirm a physical stop.

The CLI accepts decimal mph and percent for `encode speed 6.5` and `encode incline 3.5`. The corresponding live forms are `send PORT speed 6.5`, `send PORT incline 3.5` and `send PORT stop-belt`. Replay checked 256-byte captures with `tread`, unverified 256-byte captures with `tread256`, and 206-byte captures with `tread206`. Capture files can contain device identifiers.

**Verification limits** — All Tread packets, commands, responses and interlock transitions were tested with synthetic fixtures. Physical USB access, measurement scaling across regional firmware, and controller behavior remain unverified.
