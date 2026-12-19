package org.afferfree.protocol;

import java.util.function.Consumer;

/** Finds complete status packets in a raw capture, even across dropped bytes. */
public final class StatusStream {
    private final byte[] ring = new byte[Titan.SIZE];
    private int head, size;
    private long discarded;

    private int word(int offset) {
        int value = 0;
        for (int i = 0; i < 4; i++) {
            value = (value << 8) | (ring[(head + offset + i) % ring.length] & 255);
        }
        return value;
    }

    public void accept(byte[] data, int count, Consumer<byte[]> sink) {
        if (count < 0 || count > data.length) throw new IllegalArgumentException("Invalid byte count");
        for (int i = 0; i < count; i++) {
            ring[(head + size++) % ring.length] = data[i];
            if (size < ring.length) continue;
            if (word(0) != BikeStatus.HEADER || word(252) != BikeStatus.TRAILER) {
                head = (head + 1) % ring.length;
                size--;
                discarded++;
                continue;
            }
            byte[] frame = new byte[ring.length];
            System.arraycopy(ring, head, frame, 0, ring.length - head);
            System.arraycopy(ring, 0, frame, ring.length - head, head);
            size = 0;
            head = 0;
            sink.accept(frame);
        }
    }

    public long skippedBytes() { return discarded + size; }
}
