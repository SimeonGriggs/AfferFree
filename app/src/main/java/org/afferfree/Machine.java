package org.afferfree;

import java.util.Locale;

import org.afferfree.protocol.Prism;
import org.afferfree.protocol.Titan;

/** Select by controller identity. Tablet model names span multiple machines. */
enum Machine {
    NONE("equipment"), BIKE("Bike"), PLUS("Bike+"), TREAD("Tread");

    final String label;
    Machine(String label) { this.label = label; }

    static Machine installed(String platform) {
        if (platform == null) return NONE;
        return switch (platform.trim().toLowerCase(Locale.ROOT)) {
            case "v1" -> BIKE;
            case "prism", "prism-l", "prism-b" -> TREAD;
            default -> NONE;
        };
    }

    static Machine usb(int vendor, int product) {
        if (vendor == Titan.VENDOR && product == Titan.PRODUCT) return PLUS;
        if (vendor == Prism.VENDOR && product == Prism.PRODUCT) return TREAD;
        if (vendor == 0x0403 && (product == 0x6001 || product == 0x6015)) return BIKE;
        return NONE;
    }
}
