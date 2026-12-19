package org.afferfree.protocol;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Service-mode requests use several different reply formats. */
public final class Diagnostics {
    private Diagnostics() {}

    public static final class Query {
        private final byte[] command;
        private final int size;

        private Query(int size, int pair, byte... args) {
            this.command = Titan.packet(pair, args);
            this.size = size;
        }

        public byte[] command() { return command.clone(); }
        public int size() { return size; }
    }

    public static final Query MAIN_BOARD = new Query(37, 0x07fc);
    public static final Query LOG_HEAD = new Query(80, 0x8570, (byte) 64, (byte) 0, (byte) 0, (byte) 0);
    public static final Query LOG = new Query(8204, 0x7570);

    public static String boardSerial(byte[] response) {
        String text = new String(response, StandardCharsets.US_ASCII);
        int marker = text.indexOf("SN:");
        int end = text.indexOf("\r\n", marker);
        if (response.length != 37 || marker < 0 || end < marker + 3) {
            throw new IllegalArgumentException("Malformed board serial");
        }
        return text.substring(marker + 3, end);
    }

    public static Query section(int number) {
        if (number < 0 || number > 4) throw new IllegalArgumentException("Section must be 0..4");
        return new Query(number == 0 ? 12 : 256, 0x7065, (byte) number);
    }

    /** Section zero gives the number of 32-bit words. Remaining sections hold 62 words each. */
    public static byte[] assemble(byte[] header, byte[]... sections) {
        if (header.length != 12) throw new IllegalArgumentException("Bad diagnostic header length");
        ByteBuffer h = ByteBuffer.wrap(header);
        int words = h.getInt(4);
        if (h.getInt(0) != 0 || h.getInt(8) != words || words < 0 || words > 248
                || sections.length != (words + 61) / 62) {
            throw new IllegalArgumentException("Bad diagnostic header or section count");
        }
        byte[] result = new byte[words * 4];
        for (int i = 0; i < sections.length; i++) {
            ByteBuffer b = ByteBuffer.wrap(sections[i]);
            if (b.capacity() != 256 || b.getInt() != i + 1) {
                throw new IllegalArgumentException("Wrong diagnostic section");
            }
            int sum = 0;
            for (int j = 0; j < 62; j++) sum += b.getInt();
            if (sum != b.getInt()) throw new IllegalArgumentException("Diagnostic checksum mismatch");
            int offset = i * 248;
            System.arraycopy(sections[i], 4, result, offset, Math.min(248, result.length - offset));
        }
        return result;
    }

    public static byte[] logPayload(byte[] response) {
        ByteBuffer b = ByteBuffer.wrap(response).order(ByteOrder.LITTLE_ENDIAN);
        boolean head = response.length == 80;
        if (!head && response.length != 8204) throw new IllegalArgumentException("Bad log length");
        int offset = head ? 12 : 8;
        int size = b.getInt(offset - 4);
        if (b.getInt(0) != 0xc0ffeec1 || b.getInt(4) != (head ? 64 : 8192)
                || size < 0 || size > response.length - offset - 4
                || b.getInt(offset + size) != 0xdeadbeef) {
            throw new IllegalArgumentException("Bad log frame");
        }
        return Arrays.copyOfRange(response, offset, offset + size);
    }

    public enum Crash { UID, PART, RELEASE }

    public static Query crash(Crash operation, int uid, int step) {
        if ((uid & ~65535) != 0 || (step & ~65535) != 0) {
            throw new IllegalArgumentException("UID and step are unsigned 16-bit values");
        }
        return new Query(24, 0x8080 + operation.ordinal(),
                ByteBuffer.allocate(4).putShort((short) uid).putShort((short) step).array());
    }

    public static byte[] crashPart(byte[] reply, int uid, int step) {
        ByteBuffer b = ByteBuffer.wrap(reply);
        if (reply.length != 24 || Short.toUnsignedInt(b.getShort()) != uid
                || Short.toUnsignedInt(b.getShort()) != step) {
            throw new IllegalArgumentException("Wrong crash log reply");
        }
        return Arrays.copyOfRange(reply, 4, 22);
    }
}
