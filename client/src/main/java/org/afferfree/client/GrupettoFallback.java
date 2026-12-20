package org.afferfree.client;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.function.Predicate;

/**
 * Opt-in discovery for clients that can also use Grupetto's shared equipment session.
 * The app must declare Grupetto package visibility and read permission (see docs/CLIENT.md).
 * The standard AfferFree intents always target the standalone app.
 */
public final class GrupettoFallback {
    private GrupettoFallback() {}

    public static final String PACKAGE = "com.spop.poverlay";
    public static final String READ_PERMISSION = PACKAGE + ".permission.AFFERFREE";
    public static final String RESISTANCE_PERMISSION = PACKAGE + ".permission.CONTROL_BIKE_RESISTANCE";
    /** Additional SOURCE value for Grupetto's native equipment readings. */
    public static final String NATIVE = "grupetto_native";

    /** Return a package-scoped equipment Intent, or null if the preferred service is inaccessible. */
    public static Intent findEquipment(Context context) {
        return find(context, false);
    }

    /** Same priority as findEquipment, restricted to direct USB readings. */
    public static Intent findUsb(Context context) {
        return find(context, true);
    }

    private static Intent find(Context context, boolean usbOnly) {
        Intent intent = select(usbOnly, candidate -> available(context, candidate));
        if (intent == null) return null;
        // A provider installed after its client may define a permission Android hasn't granted
        // to the client yet. Standalone still owns the session while it is installed.
        String permission = PACKAGE.equals(intent.getPackage()) ? READ_PERMISSION : "org.afferfree.permission.BIKE";
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED ? intent : null;
    }

    private static boolean available(Context context, Intent intent) {
        ResolveInfo info = context.getPackageManager().resolveService(intent, 0);
        return info != null && info.serviceInfo != null && info.serviceInfo.exported;
    }

    static Intent select(boolean usbOnly, Predicate<Intent> available) {
        Intent equipment = AfferFree.intent();
        Intent usb = AfferFree.usbIntent();
        if (!usbOnly && available.test(equipment)) return equipment;
        if (available.test(usb)) return usb; // Includes USB-only 0.2.1 installations.
        if (usbOnly && available.test(equipment)) return null;
        Intent fallback = (usbOnly ? usb : equipment).setPackage(PACKAGE);
        return available.test(fallback) ? fallback : null;
    }
}
