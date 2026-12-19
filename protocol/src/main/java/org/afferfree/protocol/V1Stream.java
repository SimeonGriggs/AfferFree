package org.afferfree.protocol;

import java.util.Arrays;
import java.util.function.Consumer;

/** Reassembles complete Bike polling rounds from unaligned or padded serial captures. */
public final class V1Stream {
    private final byte[] pending = new byte[11];
    private int used;
    private long bytes, emitted;
    private byte[] rpm, power, adc;

    public void accept(byte[] input, int count, Consumer<V1Status> sink) {
        if (count < 0 || count > input.length) throw new IllegalArgumentException("Invalid byte count");
        for (int i = 0; i < count; i++) {
            bytes++;
            pending[used++] = input[i];
            while (used > 0) {
                int first = pending[0] & 255;
                if (first == 0xf1 || first == 0xe1) {
                    if (used < 3) break;
                    int size = (pending[2] & 255) + 5;
                    if (size <= pending.length) {
                        if (used < size) break;
                        V1Status status;
                        try {
                            status = consume(Arrays.copyOf(pending, size));
                        } catch (IllegalArgumentException e) {
                            reset();
                            discard(1);
                            continue;
                        }
                        discard(size);
                        if (status != null) {
                            emitted += status.bytes().length;
                            sink.accept(status);
                        }
                        continue;
                    }
                    reset();
                }
                // Stock BikeData packets can be zero-padded to 12 bytes.
                if (pending[0] != 0) reset();
                discard(1);
            }
        }
    }

    private V1Status consume(byte[] frame) {
        if ((frame[0] & 255) == 0xe1) {
            reset();
            return V1.combined(frame);
        }
        if (frame[1] == V1.Query.RPM.id) {
            reset();
            V1.Query.RPM.decode(frame);
            rpm = frame;
        } else if (rpm != null && power == null && frame[1] == V1.Query.POWER.id) {
            V1.Query.POWER.decode(frame);
            power = frame;
        } else if (power != null && adc == null && frame[1] == V1.Query.ADC.id) {
            V1.Query.ADC.decode(frame);
            adc = frame;
        } else if (power != null && frame[1] == V1.Query.RESISTANCE.id) {
            V1Status result = V1.sample(rpm, power, adc, frame);
            reset();
            return result;
        } else {
            reset();
        }
        return null;
    }

    private void reset() { rpm = power = adc = null; }

    private void discard(int count) {
        used -= count;
        System.arraycopy(pending, count, pending, 0, used);
    }

    public long skippedBytes() { return bytes - emitted; }
}
