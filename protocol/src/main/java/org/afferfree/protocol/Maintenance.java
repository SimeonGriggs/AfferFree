package org.afferfree.protocol;

import java.nio.charset.StandardCharsets;

/**
 * Service and factory commands outside the riding API. No implicit erase, provisioning
 * sequence, or firmware transfer. For commands only found in the constant table, the
 * caller supplies the payload and expected reply size from their controller trace.
 */
public enum Maintenance {
    READ_RPM(0x655a), READ_LOAD(0x665b), READ_POSITION(0x675c),
    READ_START(0x685d), READ_END(0x695e), READ_CALIBRATION(0x6a5f),
    READ_ERROR(0x6b60), READ_BOARD_TYPE(0x6c61),
    WRITE_START(0x6e63), WRITE_END(0x6f64),
    READ_Q_SERIAL(0x08fd), READ_P_SERIAL(0x09fe),
    WRITE_BOARD_SERIAL(0x0aff), WRITE_P_SERIAL(0x0c01),
    WRITE_FRAME_SERIAL(0x1409), WRITE_Q_SERIAL(0x0b00),
    ERASE_SERIALS(0x0e03),
    ENTER_DFU(0x0d02), APPLICATION(0xaa9f), DYNO(0xddd2), OTA_START(0x6358);

    private final int pair;

    Maintenance(int pair) { this.pair = pair; }

    public byte[] encode(byte... payload) { return Titan.packet(pair, payload); }

    public byte[] serial(String value) {
        if (this != WRITE_BOARD_SERIAL && this != WRITE_P_SERIAL
                && this != WRITE_FRAME_SERIAL && this != WRITE_Q_SERIAL) {
            throw new IllegalArgumentException("Not a serial write");
        }
        if (value.isEmpty() || !StandardCharsets.US_ASCII.newEncoder().canEncode(value)) {
            throw new IllegalArgumentException("Expected a non-empty ASCII serial");
        }
        return encode(value.getBytes(StandardCharsets.US_ASCII));
    }
}
