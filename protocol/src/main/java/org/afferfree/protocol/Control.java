package org.afferfree.protocol;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.LocalDateTime;

/** A single, validated controller write. Never retried on reconnect. */
public enum Control {
    RESISTANCE(0x6459, 0, 100),
    POSITION(0x5045, 0, 8000),
    HOME(0x786d),
    CALIBRATE(0x6257),
    STALL(0x7166, 0, 255),
    POWER(0x7873, 0, 32767),
    POWER_OFF(0x7772),
    RAMP_UP(0x7974, 5, 100),
    RAMP_DOWN(0x7a75, 5, 100),
    MAX_RESISTANCE(0x7b76, 30, 100),
    MIN_RPM(0x7c77, 30, 120),
    IMMERSIVE(0x7d78, 0, 1),
    BASELINE(0x7e79, 0, 100),
    CLEAR_ERRORS(0x796e),
    SET_ERROR(0x7a6f, 1, 15),
    SLEEP(0x6156),
    WAKE(0x6055),
    SYNC_TIME(0x6d62);

    private final int pair;
    public final int min, max;

    Control(int pair) { this(pair, 0, -1); }

    Control(int pair, int min, int max) {
        this.pair = pair;
        this.min = min;
        this.max = max;
    }

    public boolean takesValue() { return max >= min; }

    public byte[] encode(Integer value) {
        if (!takesValue()) {
            if (value != null) throw new IllegalArgumentException(name() + " takes no value");
            return this == SYNC_TIME ? clock(LocalDateTime.now()) : Titan.packet(pair);
        }
        if (value == null || value < min || value > max) {
            throw new IllegalArgumentException(name() + " requires " + min + ".." + max);
        }
        return switch (this) {
            case POSITION -> Titan.packet(pair, BigInteger.valueOf(value).toByteArray());
            case POWER -> Titan.packet(pair, value.byteValue(), (byte) (value >>> 8));
            default -> Titan.packet(pair, value.byteValue());
        };
    }

    public static byte[] clock(LocalDateTime time) {
        byte[] data = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte) (time.getYear() % 100)).put((byte) time.getMonthValue())
                .put((byte) time.getDayOfMonth()).put((byte) time.getHour())
                .put((byte) time.getMinute()).put((byte) time.getSecond())
                .putShort((short) (time.getNano() / 1_000_000)).array();
        return Titan.packet(SYNC_TIME.pair, data);
    }
}
