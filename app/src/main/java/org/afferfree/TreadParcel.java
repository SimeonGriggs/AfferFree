package org.afferfree;

import android.os.Parcel;

import org.afferfree.protocol.TreadStatus;

/** TreadData in wire order. Fields 1..40 are also ITreadInterface getter numbers. */
final class TreadParcel {
    static final int TIME = 1, STATE = 6, MAX_SPEED = 14, MAX_INCLINE = 15, SPEED = 17,
            INCLINE = 18, TARGET_SPEED = 19, TARGET_INCLINE = 20, PERSON = 21,
            DETECTION = 22, SC_STATE = 28, KEY = 31, RPM = 44, LOCK = 65, CONTROLS = 67;
    private static final int LEGACY_FIELDS = 68, FIELDS = 74;
    private final Object[] fields = new Object[FIELDS + 1];

    private TreadParcel() {}

    static TreadParcel direct(TreadStatus s, long packetTime, boolean sleepLockSupported) {
        TreadParcel result = new TreadParcel();
        Object[] values = {
                packetTime, s.boardHardware(), s.firmware, s.boardSerial(), s.chassisSerial(),
                s.state, s.motorErrors(), s.errorTimes(), s.calibration(), s.calibrationData(),
                s.boardTime(), s.speedUnit(), s.gearRatio(), s.maxSpeed, s.maxIncline,
                s.zeroInclineAdc(), s.speed, s.incline, s.targetSpeed, s.targetIncline,
                s.person, s.personDetection(), s.totalMiles(), s.passthroughTimeout(), s.scHardware(),
                s.scFirmware, s.scSerial(), s.scState, s.scErrors(), s.scErrorTime(),
                s.key, s.actionButton(), s.rightLed(), s.leftLed(), s.centerLed(),
                s.safetyLine(), s.rightButton(), s.leftButton(), s.rightEncoder(), s.leftEncoder(),
                s.bytes(), s.personTimeout(), s.classState(), s.rpm, s.speedMotorSerial(),
                s.inclineMotorSerial(), s.motorId(), 0, 0, 0, 0, 0, "", "", 0, 0, 0, 0, 0, 0,
                0, s.keyDebounce(), s.motorType(), s.processorId(),
                sleepLockSupported && s.sleepLock() == 0 ? 0 : 1,
                0, s.controls, 0, s.health, 0, 0, 0, "", sleepLockSupported ? s.sleepLock() : -1
        };
        if (values.length != FIELDS) throw new IllegalStateException("Incorrect TreadData field count");
        System.arraycopy(values, 0, result.fields, 1, FIELDS);
        return result;
    }

    static TreadParcel read(Parcel in) {
        if (in.readInt() != 1) throw new IllegalArgumentException("No TreadData");
        TreadParcel result = new TreadParcel();
        for (int i = 1; i <= FIELDS; i++) {
            if (i == LEGACY_FIELDS + 1 && in.dataAvail() == 0) {
                // 2.4.444 ends at lastInteractiveMs.
                for (int j = i; j <= FIELDS; j++) result.fields[j] = 0;
                result.fields[73] = "";
                result.fields[74] = -1;
                break;
            }
            if (in.dataAvail() < 4) throw new IllegalArgumentException("Truncated TreadData");
            result.fields[i] = switch (i) {
                case 1, 11, 23, 24, 30 -> in.readLong();
                case 2, 3, 4, 5, 8, 10, 25, 26, 27, 45, 46, 53, 54, 73 -> in.readString();
                case 7, 29 -> in.createIntArray();
                case 41 -> in.createByteArray();
                default -> in.readInt();
            };
        }
        return result;
    }

    int value(int field) { return (int) fields[field]; }
    long time() { return (long) fields[TIME]; }
    String firmware() { return (String) fields[3]; }

    void writeField(Parcel out, int i) {
        switch (i) {
            case 1, 11, 23, 24, 30 -> out.writeLong((long) fields[i]);
            case 2, 3, 4, 5, 8, 10, 25, 26, 27, 45, 46, 53, 54, 73 -> out.writeString((String) fields[i]);
            case 7, 29 -> out.writeIntArray((int[]) fields[i]);
            case 41 -> out.writeByteArray((byte[]) fields[i]);
            default -> out.writeInt(value(i));
        }
    }

    void write(Parcel out) {
        out.writeInt(1);
        for (int i = 1; i <= FIELDS; i++) writeField(out, i);
    }
}
