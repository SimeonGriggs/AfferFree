package org.afferfree.cli;

import org.afferfree.protocol.BikeSession;
import org.afferfree.protocol.BikeStatus;
import org.afferfree.protocol.Control;
import org.afferfree.protocol.Diagnostics;
import org.afferfree.protocol.StatusStream;
import org.afferfree.protocol.Titan;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HexFormat;
import java.util.Locale;

public final class Main {
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ").withUpperCase();

    public static void main(String[] args) {
        try {
            run(args);
        } catch (IOException | IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void run(String[] args) throws IOException, InterruptedException {
        if (args.length == 0 || args[0].equals("help")) {
            System.out.println("""
                    afferfree list
                    afferfree monitor PORT [NEW_CAPTURE.bin]
                    afferfree send PORT COMMAND [VALUE]
                    afferfree encode COMMAND [VALUE]
                    afferfree inspect PORT board|diagnostics|log|head
                    afferfree replay CAPTURE.bin [v2]
                    Use auto for a single detected Titan or specify a serial port.
                    Commands:""");
            for (Control c : Control.values()) {
                System.out.println("  " + c.name().toLowerCase(Locale.ROOT).replace('_', '-')
                        + (c.takesValue() ? " " + c.min + ".." + c.max : ""));
            }
            return;
        }
        switch (args[0]) {
            case "list" -> {
                check(args.length == 1);
                SerialPortTransport.detected().forEach(p -> System.out.println(p.getSystemPortPath()));
            }
            case "replay" -> {
                check(args.length == 2 || (args.length == 3 && args[2].equals("v2")));
                try (InputStream in = Files.newInputStream(Path.of(args[1]))) {
                    replay(in, args.length == 3);
                }
            }
            case "monitor" -> {
                check(args.length == 2 || args.length == 3);
                try (OutputStream out = args.length == 2 ? OutputStream.nullOutputStream()
                        : Files.newOutputStream(Path.of(args[2]), StandardOpenOption.CREATE_NEW)) {
                    monitor(args[1], out);
                }
            }
            case "send", "encode" -> {
                boolean live = args[0].equals("send");
                int i = live ? 2 : 1;
                check(args.length == i + 1 || args.length == i + 2);
                Control c = Control.valueOf(args[i].toUpperCase(Locale.ROOT).replace('-', '_'));
                Integer value = args.length == i + 2 ? Integer.valueOf(args[i + 1]) : null;
                byte[] bytes = c.encode(value);
                if (!live) {
                    System.out.println(HEX.formatHex(bytes));
                    return;
                }
                try (BikeSession session = open(args[1])) {
                    session.send(c, value);
                    System.err.println("Wrote " + c + " once. No acknowledgement expected.");
                    if (c != Control.SLEEP) {
                        Thread.sleep(Titan.INTERVAL_MS);
                        print(session.poll());
                    }
                }
            }
            case "inspect" -> {
                check(args.length == 3);
                try (BikeSession session = open(args[1])) {
                    inspect(session, args[2]);
                }
            }
            default -> check(false);
        }
    }

    private static void check(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid arguments. Run afferfree help.");
    }

    private static BikeSession open(String name) throws IOException {
        BikeSession session = new BikeSession(new SerialPortTransport(name));
        try {
            Titan bike = session.connect();
            System.err.printf("Titan %d.%d, status layout %s%n", bike.major, bike.minor,
                    bike.supports(Titan.FORMAT_V2) ? "v2" : "legacy");
            return session;
        } catch (IOException | RuntimeException e) {
            session.close();
            throw e;
        }
    }

    private static void inspect(BikeSession session, String kind) throws IOException {
        switch (kind) {
            case "board" -> System.out.println(Diagnostics.boardSerial(session.query(Diagnostics.MAIN_BOARD)));
            case "head", "log" -> System.out.println(HEX.formatHex(Diagnostics.logPayload(
                    session.query(kind.equals("head") ? Diagnostics.LOG_HEAD : Diagnostics.LOG))));
            case "diagnostics" -> System.out.println(HEX.formatHex(session.diagnostics()));
            default -> check(false);
        }
    }

    private static void monitor(String name, OutputStream out) throws IOException, InterruptedException {
        while (!Thread.currentThread().isInterrupted()) {
            BikeSession session;
            try {
                session = open(name);
            } catch (IOException e) {
                System.err.println("Offline: " + e.getMessage());
                Thread.sleep(1000);
                continue;
            }
            try (session) {
                while (!Thread.currentThread().isInterrupted()) {
                    BikeStatus sample;
                    try {
                        sample = session.poll();
                    } catch (IOException e) {
                        System.err.println("Offline: " + e.getMessage());
                        break;
                    }
                    print(sample);
                    out.write(sample.bytes());
                    Thread.sleep(Titan.INTERVAL_MS);
                }
            }
            Thread.sleep(1000);
        }
    }

    static void replay(InputStream in, boolean v2) throws IOException {
        StatusStream stream = new StatusStream();
        byte[] chunk = new byte[4096];
        int count;
        int[] frames = {0};
        while ((count = in.read(chunk)) >= 0) {
            stream.accept(chunk, count, bytes -> {
                print(new BikeStatus(bytes, v2, v2));
                frames[0]++;
            });
        }
        if (frames[0] == 0) throw new IOException("No complete Titan frames");
        System.err.printf("%d samples, %d bytes skipped%n", frames[0], stream.skippedBytes());
    }

    private static void print(BikeStatus s) {
        System.out.printf(Locale.ROOT, "%s  %3d rpm  %7.2f W  resistance %d -> %d  step %d  "
                        + "power mode %d / %d  state %d  errors %08x%n",
                s.packetTime(), s.rpm, s.watts(), s.resistance, s.target, s.position,
                s.powerMode, s.setPoint, s.system, s.errors);
    }
}
