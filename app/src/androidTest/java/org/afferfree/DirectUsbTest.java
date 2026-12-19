package org.afferfree;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.IBinder;

import androidx.test.platform.app.InstrumentationRegistry;

import org.afferfree.client.AfferFree;
import org.afferfree.client.IAfferFree;
import org.junit.Test;

import static org.junit.Assert.*;

public class DirectUsbTest {
    @Test public void newClientsRequireTheUsbActionAndOlderClientsKeepTheirBindings() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent client = AfferFree.intent();
        assertEquals("org.afferfree", client.getPackage());
        assertEquals("org.afferfree.client.USB", client.getAction());
        // Check manifest resolution and the local Binder descriptor separately.
        BikeService service = new BikeService();
        for (String action : new String[]{client.getAction(), IAfferFree.DESCRIPTOR, V1Binder.API,
                BikeBinder.API, TreadBinder.API}) {
            Intent request = new Intent(action).setPackage(client.getPackage());
            ResolveInfo resolved = context.getPackageManager().resolveService(request, 0);
            assertNotNull(action, resolved);
            assertEquals("org.afferfree", resolved.serviceInfo.packageName);
            assertEquals(BikeService.class.getName(), resolved.serviceInfo.name);
            IBinder binder = service.onBind(request);
            assertEquals(action.equals(client.getAction()) ? IAfferFree.DESCRIPTOR : action,
                    binder.getInterfaceDescriptor());
        }
    }

    @Test public void offlineServiceHasNoDataAndCannotAcceptCommands() throws Exception {
        // No onCreate, no I/O loop and no access to a real controller.
        BikeService service = new BikeService();
        IAfferFree api = IAfferFree.Stub.asInterface(service.onBind(AfferFree.intent()));
        assertEquals(Machine.NONE, service.machine());
        assertNull(api.getLatest());
        assertTrue(api.getConnectionError().contains("USB"));
        assertNull(service.snapshot());
        assertNull(service.bike());
        assertNull(service.tread());
        assertThrows(IllegalStateException.class, () -> api.setResistance(20));
        assertThrows(IllegalStateException.class, () -> api.setTargetPower(100));
        assertThrows(IllegalStateException.class, api::stopTargetPower);
        assertThrows(IllegalStateException.class, () -> api.setMotorPosition(1500));
        assertThrows(IllegalStateException.class, api::homeMotor);
        assertThrows(IllegalStateException.class, api::calibrateBike);
        assertThrows(IllegalStateException.class, () -> api.setSpeed(30));
        assertThrows(IllegalStateException.class, () -> api.setIncline(15));
        assertThrows(IllegalStateException.class, api::stopBelt);
        assertNull(api.getLatest());
    }
}
