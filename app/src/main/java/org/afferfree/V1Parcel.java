package org.afferfree;

import android.os.Parcel;

import org.afferfree.protocol.V1Status;

/** BikeData fields used by the original Bike, with neutral values for Bike+ extensions. */
final class V1Parcel {
    final V1Status status;
    private final String time, serial, hardware;
    private final int system, calibration, source;
    private final int[] errors;

    V1Parcel(V1Status status) {
        this(status, Long.toString(System.currentTimeMillis()), "", "V1", 0, 0, 1, new int[5]);
    }

    private V1Parcel(V1Status status, String time, String serial, String hardware, int system,
                     int calibration, int source, int[] errors) {
        this.status = status;
        this.time = time;
        this.serial = serial;
        this.hardware = hardware;
        this.system = system;
        this.calibration = calibration;
        this.source = source;
        this.errors = errors;
    }

    static V1Parcel read(Parcel p) {
        if (p.readInt() != 1 || p.dataAvail() < 40) throw new IllegalArgumentException("No BikeData");
        int rpm = Math.toIntExact(p.readLong());
        int power = Math.toIntExact(p.readLong());
        p.readLong(); // stepper
        p.readLong(); // load cell
        int level = p.readInt();
        p.readInt(); // target
        String firmware = p.readString();
        byte[] packet = p.createByteArray();
        String time = p.readString();
        p.readInt();
        p.readInt();
        int calibration = p.readInt();
        p.readInt();
        int system = p.readInt();
        p.readInt();
        for (int i = 0; i < 5; i++) {
            p.readInt();
            p.readString();
        }
        int[] errors = p.createIntArray();
        p.readString(); // load table
        p.readInt();
        p.readString();
        p.readString();
        String serial = p.readString();
        p.readString();
        p.readFloat();
        p.readInt();
        p.readString();
        p.readString();
        for (int i = 0; i < 7; i++) p.readInt(); // zero through V1 resistance (32-bit slots)
        p.readString();
        p.readInt();
        p.readInt();
        String hardware = p.readString();
        if (p.dataAvail() < 40) throw new IllegalArgumentException("Truncated BikeData");
        int adc = p.readInt();
        for (int i = 0; i < 8; i++) p.readInt(); // power mode through min RPM
        if (p.readString() != null) throw new IllegalArgumentException("Unexpected V3 extension");
        int source = p.dataAvail() >= 4 ? p.readInt() : 1;
        return new V1Parcel(new V1Status(rpm, power, level, adc, firmware, packet),
                time, serial, hardware, system, calibration, source, errors);
    }

    void write(Parcel p) {
        p.writeInt(1);
        p.writeLong(status.rpm);
        p.writeLong(status.powerRaw);
        p.writeLong(0);
        p.writeLong(0);
        p.writeInt(status.resistance);
        p.writeInt(status.resistance);
        p.writeString(status.firmware);
        p.writeByteArray(status.bytes());
        p.writeString(time);
        p.writeInt(0);
        p.writeInt(0);
        p.writeInt(calibration);
        p.writeInt(0);
        p.writeInt(system);
        p.writeInt(0);
        for (int i = 0; i < 5; i++) {
            p.writeInt(0);
            p.writeString("");
        }
        p.writeIntArray(errors);
        p.writeString("");
        p.writeInt(0);
        p.writeString("");
        p.writeString("");
        p.writeString(serial);
        p.writeString("");
        p.writeFloat(0);
        p.writeInt(0);
        p.writeString("");
        p.writeString("");
        for (int i = 0; i < 6; i++) p.writeInt(0);
        p.writeFloat(status.resistance);
        p.writeString("");
        p.writeInt(0);
        p.writeInt(0);
        p.writeString(hardware);
        p.writeInt(status.adc);
        for (int i = 0; i < 8; i++) p.writeInt(0);
        p.writeParcelable(null, 0);
        p.writeInt(source);
        p.writeInt(0);
        p.writeInt(0);
        p.writeInt(0);
        p.writeIntArray(new int[0]);
    }
}
