package org.afferfree.cli;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class MainTest {
    @Test public void replaySampleAndEncode() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream old = System.out;
        try (PrintStream capture = new PrintStream(bytes)) {
            System.setOut(capture);
            Main.run(new String[]{"replay", Path.of("..", "examples", "synthetic.bin").toString()});
            Main.run(new String[]{"encode", "power", "300"});
        } finally {
            System.setOut(old);
        }
        String report = bytes.toString();
        assertEquals(5, report.lines().count());
        assertTrue(report.contains("168.50 W  resistance 35 -> 42"));
        assertTrue(report.contains("218.25 W  resistance 42 -> 42"));
        assertTrue(report.contains("F5 78 73 F6 2C 01"));
    }

    @Test public void rejectBadInputBeforeOpeningPort() {
        assertThrows(IOException.class, () -> Main.replay(new ByteArrayInputStream(new byte[255]), false));
        assertThrows(IllegalArgumentException.class,
                () -> Main.run(new String[]{"send", "auto", "resistance", "101"}));
        assertThrows(IllegalArgumentException.class,
                () -> Main.run(new String[]{"send", "auto", "home", "2"}));
    }
}
