package org.afferfree;

import org.afferfree.protocol.BikeStatus;
import org.afferfree.protocol.TreadStatus;
import org.afferfree.protocol.V1Status;

import java.nio.ByteBuffer;

final class Samples {
    private Samples() {}

    static V1Status original() { return new V1Status(83, 21850, 42, 654, "3.1", new byte[12]); }

    static BikeStatus plus() {
        return new BikeStatus(ByteBuffer.allocate(256).putInt(0xdeadbeef)
                .putInt(32, 80).putInt(36, 43).putInt(40, 46).putInt(48, 2301)
                .putInt(68, 22025).putInt(252, 0xccddeeff).array(), false, false);
    }

    static TreadParcel treadmill(long time, int key, int lock) {
        return treadmill(time, key, lock, 61, 63);
    }

    static TreadParcel treadmill(long time, int key, int lock, int speed, int target) {
        byte[] data = ByteBuffer.allocate(256).putInt(0xc0eeffc0)
                .put(16, (byte) 2).put(17, (byte) 3).put(52, (byte) 0xaa)
                .put(89, (byte) 125).put(90, (byte) 125).put(92, (byte) speed)
                .put(93, (byte) 35).put(94, (byte) target).put(95, (byte) 40)
                .put(96, (byte) 1).put(97, (byte) 1).put(128, (byte) 0xaa)
                .put(134, (byte) key).put(153, (byte) 143).put(195, (byte) 3)
                .putInt(202, lock).array();
        return TreadParcel.direct(new TreadStatus(data, false), time, true);
    }
}
