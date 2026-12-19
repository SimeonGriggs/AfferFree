package org.afferfree.protocol;

import java.util.function.Consumer;

/** Finds complete fixed-length status packets in a raw capture, even across dropped bytes. */
public final class StatusStream {
    private final byte[] ring;
    private final int header;
    private final boolean requireFooter;
    private int head, size;
    private long discarded;

    public StatusStream() { this(Titan.SIZE, BikeStatus.HEADER, true); }

    public static StatusStream tread(int length, boolean requireFooter) {
        if (length != Prism.SIZE && (length != Prism.LEGACY_SIZE || requireFooter)) {
            throw new IllegalArgumentException("Invalid Tread capture format");
        }
        return new StatusStream(length, TreadStatus.HEADER, requireFooter);
    }

    private StatusStream(int length, int header, boolean requireFooter) {
        ring = new byte[length];
        this.header = header;
        this.requireFooter = requireFooter;
    }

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
            if (word(0) != header || (header == BikeStatus.HEADER && word(252) != BikeStatus.TRAILER)) {
                head = (head + 1) % ring.length;
                size--;
                discarded++;
                continue;
            }
            byte[] frame = new byte[ring.length];
            System.arraycopy(ring, head, frame, 0, ring.length - head);
            System.arraycopy(ring, 0, frame, ring.length - head, head);
            if (header == TreadStatus.HEADER && requireFooter && !TreadStatus.validFooter(frame)) {
                head = (head + 1) % ring.length;
                size--;
                discarded++;
                continue;
            }
            size = 0;
            head = 0;
            sink.accept(frame);
        }
    }

    public long skippedBytes() { return discarded + size; }
}
