package org.afferfree;

import android.os.Parcel;

import org.afferfree.protocol.V1Status;

/** BikeData fields used by the original Bike, with neutral values for Bike+ extensions. */
final class V1Parcel {
    private final V1Status status;
    private final String time = Long.toString(System.currentTimeMillis());

    V1Parcel(V1Status status) { this.status = status; }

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
        p.writeInt(0); // calibration
        p.writeInt(0);
        p.writeInt(0); // system
        p.writeInt(0);
        for (int i = 0; i < 5; i++) {
            p.writeInt(0);
            p.writeString("");
        }
        p.writeIntArray(new int[5]);
        p.writeString("");
        p.writeInt(0);
        p.writeString("");
        p.writeString("");
        p.writeString(""); // frame serial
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
        p.writeString("V1");
        p.writeInt(status.adc);
        for (int i = 0; i < 8; i++) p.writeInt(0);
        p.writeParcelable(null, 0);
        p.writeInt(1); // original Bike
        p.writeInt(0);
        p.writeInt(0);
        p.writeInt(0);
        p.writeIntArray(new int[0]);
    }
}
