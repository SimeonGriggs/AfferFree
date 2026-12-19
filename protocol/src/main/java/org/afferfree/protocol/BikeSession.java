package org.afferfree.protocol;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Serializes transactions on one connection. Reconnect with a fresh session after I/O failure. */
public final class BikeSession implements AutoCloseable {
    private final Transport port;
    private final LongSupplier now;
    private long received;
    private BikeStatus current;
    private Titan platform;
    private boolean closed;

    public BikeSession(Transport port) { this(port, System::nanoTime); }

    BikeSession(Transport port, LongSupplier now) {
        this.port = port;
        this.now = now;
    }

    public synchronized Titan connect() throws IOException {
        if (closed) throw new IOException("Port closed");
        platform = null;
        current = null;
        try {
            platform = new Titan(exchange(Titan.identify(), Titan.SIZE, Titan.TIMEOUT_MS));
            return platform;
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    public synchronized BikeStatus poll() throws IOException {
        requireConnected();
        current = null;
        byte[] frame = exchange(Titan.poll(), Titan.SIZE, Titan.TIMEOUT_MS);
        try {
            current = new BikeStatus(frame, platform.supports(Titan.FORMAT_V2),
                    platform.supports(Titan.HOMING_V2));
            received = now.getAsLong();
            return current;
        } catch (IllegalArgumentException e) {
            platform = null;
            throw new IOException(e.getMessage(), e);
        }
    }

    public synchronized BikeStatus snapshot() {
        if (now.getAsLong() - received > TimeUnit.MILLISECONDS.toNanos(500)) current = null;
        return current;
    }

    public synchronized void send(Control command, Integer value) throws IOException {
        requireConnected();
        byte[] packet = command.encode(value);
        if (command == Control.SET_ERROR && platform.supports(Titan.HOMING_V2) && value > 5) {
            throw new IllegalArgumentException("Homing V2 supports error codes 1..5");
        }
        if ((command == Control.IMMERSIVE || command == Control.BASELINE)
                && !platform.supports(Titan.IMMERSIVE)) {
            throw new IllegalArgumentException("Firmware does not advertise immersive resistance");
        }
        exchange(packet, 0, Titan.TIMEOUT_MS);
    }

    public synchronized byte[] query(Diagnostics.Query query) throws IOException {
        requireConnected();
        return exchange(query.command(), query.size(), query.size() > 256 ? 5000 : Titan.TIMEOUT_MS);
    }

    /** Execute a single maintenance transaction without inferring an unobserved response size. */
    public synchronized byte[] maintenance(Maintenance operation, byte[] payload, int replyBytes)
            throws IOException {
        requireConnected();
        if (replyBytes < 0 || replyBytes > Titan.SIZE) throw new IllegalArgumentException("Invalid reply size");
        byte[] reply = exchange(operation.encode(payload), replyBytes, Titan.TIMEOUT_MS);
        if (operation == Maintenance.ENTER_DFU || operation == Maintenance.APPLICATION
                || operation == Maintenance.DYNO || operation == Maintenance.OTA_START) {
            platform = null;
            current = null;
        }
        return reply;
    }

    public synchronized byte[] diagnostics() throws IOException {
        byte[] header = query(Diagnostics.section(0));
        int words = java.nio.ByteBuffer.wrap(header).getInt(4);
        if (words < 0 || words > 248) throw new IOException("Invalid diagnostic size");
        byte[][] parts = new byte[(words + 61) / 62][];
        for (int i = 0; i < parts.length; i++) parts[i] = query(Diagnostics.section(i + 1));
        return Diagnostics.assemble(header, parts);
    }

    private void requireConnected() throws IOException {
        if (platform == null || closed) throw new IOException("No identified Titan controller");
    }

    private byte[] exchange(byte[] command, int size, int timeoutMs) throws IOException {
        try {
            port.write(command);
            byte[] response = new byte[size];
            if (size == 0) return response;
            byte[] part = new byte[Titan.SIZE];
            long until = now.getAsLong() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            int done = 0;
            while (done < size) {
                long left = until - now.getAsLong();
                int n = left <= 0 ? 0 : port.read(part, (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(left)));
                if (n <= 0) throw new SocketTimeoutException("Read " + done + " of " + size + " bytes");
                if (n > part.length || n > size - done) throw new IOException("Oversized controller reply");
                System.arraycopy(part, 0, response, done, n);
                done += n;
            }
            return response;
        } catch (IOException e) {
            current = null;
            platform = null;
            throw e;
        }
    }

    @Override public synchronized void close() throws IOException {
        current = null;
        platform = null;
        if (!closed) {
            closed = true;
            port.close();
        }
    }
}
