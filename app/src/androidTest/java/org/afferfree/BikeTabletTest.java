package org.afferfree;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.provider.Settings;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.afferfree.protocol.V1;
import org.afferfree.protocol.V1Status;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Explicit, read-only integration check on a stock original Bike. No writes to sensor settings. */
@RunWith(AndroidJUnit4.class)
public class BikeTabletTest {
    @Test public void originalBikeReadings() throws Exception {
        Assume.assumeTrue("v1".equals(InstrumentationRegistry.getArguments().getString("hardware")));
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("v1", Settings.Global.getString(app.getContentResolver(), "peloton_platform"));
        assertTrue("System sensor service not found", StockLink.available(app));
        ArrayBlockingQueue<IBinder> binding = new ArrayBlockingQueue<>(1);
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder b) { binding.offer(b); }
            @Override public void onServiceDisconnected(ComponentName n) {}
        };
        CountDownLatch samples = new CountDownLatch(48);
        EnumMap<V1.Query, Integer> decodedValues = new EnumMap<>(V1.Query.class);
        AtomicReference<V1Status> last = new AtomicReference<>();
        AtomicReference<String> error = new AtomicReference<>("none");
        Binder listener = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                data.enforceInterface(V1Binder.CALLBACK);
                if (code == 1) {
                    V1Status sample = V1Parcel.read(data).status;
                    last.set(sample);
                    byte[] raw = sample.bytes();
                    if (raw.length >= 5 && (raw[0] & 255) == 0xf1) {
                        int length = 5 + (raw[2] & 255);
                        for (V1.Query query : V1.Query.values()) {
                            if (query.request()[1] != raw[1] || length > raw.length) continue;
                            try {
                                int value = query.decode(Arrays.copyOf(raw, length));
                                synchronized (decodedValues) {
                                    decodedValues.put(query, value);
                                }
                            } catch (IllegalArgumentException ignored) {
                                // A tablet can expose a different raw format. Do not log device bytes.
                            }
                        }
                    }
                    samples.countDown();
                } else if (code == 2) {
                    error.set(Long.toString(data.readLong()));
                }
                return true;
            }
        };
        Intent intent = new Intent(V1Binder.API).setClass(app, BikeService.class);
        assertTrue(app.bindService(intent, connection, Context.BIND_AUTO_CREATE));
        try {
            IBinder service = binding.poll(5, TimeUnit.SECONDS);
            assertNotNull("AfferFree bind timed out", service);
            assertEquals(V1Binder.API, service.getInterfaceDescriptor());
            subscribe(service, listener, 1);
            try {
                boolean ready = samples.await(12, TimeUnit.SECONDS);
                assertTrue("Missing sensor callbacks. Last error " + error.get(), ready);
                V1Status sample = last.get();
                assertNotNull(sample);
                int[] points = table(service);
                assertEquals(31, points.length);
                Bundle result = new Bundle();
                String decoded;
                synchronized (decodedValues) { decoded = decodedValues.toString(); }
                result.putString("stream", "48 Bike callbacks, " + sample.rpm + " rpm, "
                        + sample.watts() + " W, resistance " + sample.resistance + ", ADC "
                        + sample.adc + ", calibration points " + points.length
                        + ", packet size " + sample.bytes().length + ", decoded frames " + decoded + "\n");
                InstrumentationRegistry.getInstrumentation().sendStatus(0, result);
            } finally {
                subscribe(service, listener, 2);
            }
        } finally {
            app.unbindService(connection);
        }
    }

    private static void subscribe(IBinder service, IBinder listener, int code) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(V1Binder.API);
            data.writeStrongBinder(listener);
            data.writeString("org.afferfree.test");
            assertTrue(service.transact(code, data, reply, 0));
            reply.readException();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static int[] table(IBinder service) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(V1Binder.API);
            data.writeInt(31);
            assertTrue(service.transact(11, data, reply, 0));
            reply.readException();
            return reply.createIntArray();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
