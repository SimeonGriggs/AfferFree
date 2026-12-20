package org.afferfree.client;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageManager;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import static org.junit.Assert.*;

public class GrupettoFallbackTest {
    @Test public void standaloneWinsAndExistingClientsStayPinned() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(AfferFree.intent().filterEquals(GrupettoFallback.findEquipment(context)));
        assertTrue(AfferFree.usbIntent().filterEquals(GrupettoFallback.findUsb(context)));
        assertEquals("org.afferfree", AfferFree.intent().getPackage());
        assertEquals("org.afferfree", AfferFree.usbIntent().getPackage());
    }

    @Test public void missingInstallTimeGrantDoesNotRouteAroundStandalone() {
        Context client = new ContextWrapper(InstrumentationRegistry.getInstrumentation().getTargetContext()) {
            @Override public int checkSelfPermission(String permission) {
                assertEquals("org.afferfree.permission.BIKE", permission);
                return PackageManager.PERMISSION_DENIED;
            }
        };
        assertNull(GrupettoFallback.findEquipment(client));
        assertNull(GrupettoFallback.findUsb(client));
    }

    @Test public void noStandaloneSelectsOnlyTheMatchingGrupettoAction() {
        for (boolean usb : new boolean[]{false, true}) {
            Intent result = GrupettoFallback.select(usb, i -> "com.spop.poverlay".equals(i.getPackage()));
            assertEquals("com.spop.poverlay", result.getPackage());
            assertEquals(usb ? AfferFree.ACTION_USB : AfferFree.ACTION_EQUIPMENT, result.getAction());
            assertNull(GrupettoFallback.select(usb, i -> false));
        }
        assertNull(GrupettoFallback.select(true, i -> AfferFree.ACTION_EQUIPMENT.equals(i.getAction())));
    }

    @Test public void earlierUsbOnlyServiceStillTakesPriority() {
        Intent selected = GrupettoFallback.select(false, i ->
                AfferFree.ACTION_USB.equals(i.getAction()) || GrupettoFallback.PACKAGE.equals(i.getPackage()));
        assertTrue(AfferFree.usbIntent().filterEquals(selected));
    }
}
