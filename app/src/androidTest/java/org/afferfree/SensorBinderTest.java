package org.afferfree;

import android.content.ComponentName;
import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import org.afferfree.client.AfferFree;
import org.afferfree.client.IMetricsListener;
import org.afferfree.protocol.Prism;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class SensorBinderTest {
    private static void transact(IBinder service, int code, Consumer<Parcel> input, Consumer<Parcel> output)
            throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(service.getInterfaceDescriptor());
            input.accept(data);
            assertTrue(service.transact(code, data, reply, 0));
            reply.readException();
            output.accept(reply);
            assertEquals(0, reply.dataAvail());
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    @Test public void selectByControllerNotTabletModel() {
        assertEquals(Machine.TREAD, Machine.installed("prism"));
        assertEquals(Machine.TREAD, Machine.installed("prism-l"));
        assertEquals(Machine.BIKE, Machine.installed("v1"));
        for (String value : new String[]{null, "caesar", "prism-bootloader", "aurora", "PLTN-TTR01"}) {
            assertEquals(Machine.NONE, Machine.installed(value));
        }
        assertEquals(Machine.PLUS, Machine.usb(0x317e, 0xa005));
        assertEquals(Machine.TREAD, Machine.usb(0x317e, 0xa004));
        assertEquals(Machine.BIKE, Machine.usb(0x0403, 0x6001));
        assertEquals(Machine.NONE, Machine.usb(0x317e, 0xa009));
    }

    @Test public void originalBikeCallbackRegistrationRateAndTable() throws Exception {
        int[] points = new int[31];
        points[30] = 995;
        V1Binder binder = new V1Binder(() -> points);
        AtomicInteger count = new AtomicInteger();
        Binder callback = new Binder() {
            @Override protected boolean onTransact(int code, Parcel in, Parcel out, int flags) {
                in.enforceInterface("com.onepeloton.affernetservice.IV1Callback");
                assertEquals(1, code);
                assertEquals(1, in.readInt());
                assertEquals(83, in.readLong());
                assertEquals(21850, in.readLong());
                assertEquals(0, in.readLong());
                assertEquals(0, in.readLong());
                assertEquals(42, in.readInt());
                assertEquals(42, in.readInt());
                count.incrementAndGet();
                return true;
            }
        };
        Consumer<Parcel> client = p -> {
            p.writeStrongBinder(callback);
            p.writeString("test");
        };
        V1Parcel sample = new V1Parcel(Samples.original());
        try {
            transact(binder, 1, client, p -> {});
            transact(binder, 4, p -> p.writeInt(10000), p -> assertEquals(0, p.readInt()));
            binder.publish(sample::write);
            binder.publish(sample::write);
            assertEquals(1, count.get());
            transact(binder, 11, p -> p.writeInt(31), p -> assertArrayEquals(points, p.createIntArray()));
            transact(binder, 2, client, p -> {});
            transact(binder, 4, p -> p.writeInt(0), p -> assertEquals(0, p.readInt()));
            binder.publish(sample::write);
            assertEquals(1, count.get());
        } finally {
            binder.close();
        }
    }

    // An independently populated 2.4.444 TreadData, ending at lastInteractiveMs.
    private static void legacyTread(Parcel p, long time, int key, int lock) {
        p.writeInt(1);
        p.writeLong(time);
        for (String s : new String[]{"board", "2.4.1", "serial", "frame"}) p.writeString(s);
        p.writeInt(0);
        p.writeIntArray(new int[4]);
        p.writeString("");
        p.writeInt(0);
        p.writeString("");
        p.writeLong(1234L);
        for (int i : new int[]{1, 10, 125, 125, 23, 67, 30, 70, 35, 1, 1}) p.writeInt(i);
        p.writeLong(100);
        p.writeLong(500);
        p.writeString("hw");
        p.writeString("2.23");
        p.writeString("sc");
        p.writeInt(2);
        p.writeIntArray(new int[1]);
        p.writeLong(0);
        p.writeInt(key);
        for (int i = 0; i < 9; i++) p.writeInt(0);
        p.writeByteArray(new byte[206]);
        p.writeInt(16);
        p.writeInt(0);
        p.writeInt(143);
        p.writeString("speed");
        p.writeString("incline");
        for (int i = 0; i < 6; i++) p.writeInt(0);
        p.writeString("");
        p.writeString("");
        for (int i = 0; i < 10; i++) p.writeInt(0);
        p.writeInt(lock);
        p.writeInt(0);
        p.writeInt(3);
        p.writeInt(10);
    }

    private static TreadParcel legacy(long time, int key, int lock) {
        Parcel p = Parcel.obtain();
        try {
            legacyTread(p, time, key, lock);
            p.setDataPosition(0);
            TreadParcel result = TreadParcel.read(p);
            assertEquals(0, p.dataAvail());
            return result;
        } finally {
            p.recycle();
        }
    }

    @Test public void tabletGateChecksBothTimesAndLockEvents() {
        TreadGate gate = new TreadGate();
        gate.observe(legacy(10000, 1, 0), 200);
        gate.check(Prism.Control.INCLINE, 35, 210, 10010);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.SPEED, 65, 701, 10010));
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.SPEED, 65, 210, 10501));
        gate.lock(1);
        gate.observe(legacy(10001, 1, 0), 212);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.INCLINE, 35, 213, 10011));
        gate.lock(0);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.INCLINE, 35, 214, 10012));
        gate.observe(legacy(10002, 0, 0), 215);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.INCLINE, 35, 215, 10012));
        gate.observe(legacy(10003, 1, 1), 216);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.INCLINE, 35, 216, 10013));
        gate.observe(legacy(10004, 1, 0), 220);
        gate.check(Prism.Control.SPEED, 65, 220, 10014);
        gate.observe(legacy(10004, 1, 0), 230);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.SPEED, 65, 231, 10015));
        gate.check(Prism.Control.SPEED, 0, 232, 10016);
    }

    @Test public void speedCannotUndoAStopEvenWithDelayedTabletCallbacks() {
        TreadGate gate = new TreadGate();
        gate.observe(legacy(10000, 1, 0), 200);
        gate.check(Prism.Control.SPEED, 0, 210, 10010);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.SPEED, 60, 211, 10011));
        // A delayed report from before the request cannot confirm a stop.
        gate.observe(Samples.treadmill(10005, 1, 0, 0, 0), 212);
        gate.observe(legacy(10013, 1, 0), 213);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.SPEED, 60, 214, 10014));
        gate.observe(Samples.treadmill(10015, 1, 0, 20, 0), 215);
        gate.observe(legacy(10016, 1, 0), 216);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.SPEED, 60, 217, 10017));
        gate.check(Prism.Control.SPEED, 0, 218, 10018);
        gate.observe(Samples.treadmill(10019, 1, 0, 0, 0), 219);
        assertThrows(IllegalStateException.class, () -> gate.check(Prism.Control.SPEED, 60, 220, 10020));
        gate.observe(legacy(10021, 1, 0), 221);
        gate.check(Prism.Control.SPEED, 60, 222, 10022);
    }

    static final class TreadController implements TreadBinder.Controller {
        TreadParcel sample;
        StockLink tablet;
        @Override public TreadParcel tread() { return sample; }
        @Override public boolean supports(int bit) { return false; }
        @Override public void adjust(Prism.Control command, int value) { tablet.adjust(command, value); }
    }

    /** A simulated tablet service. It only accepts subscription and the two expected motor operations. */
    static final class Tablet extends Binder {
        IBinder listener;
        final List<Integer> writes = new ArrayList<>();
        Tablet() { attachInterface(null, TreadBinder.API); }

        @Override protected boolean onTransact(int code, Parcel in, Parcel out, int flags) {
            in.enforceInterface(TreadBinder.API);
            switch (code) {
                case 48 -> {
                    listener = in.readStrongBinder();
                    assertNull(in.readString());
                    assertEquals("org.afferfree", in.readString());
                    out.writeNoException();
                }
                case 49 -> {
                    assertEquals(listener, in.readStrongBinder());
                    assertEquals("org.afferfree", in.readString());
                    listener = null;
                    out.writeNoException();
                }
                case 45, 46 -> {
                    assertEquals(IBinder.FLAG_ONEWAY, flags);
                    writes.add(code);
                    writes.add(in.readInt());
                }
                default -> fail("Unexpected tablet transaction " + code);
            }
            return true;
        }

        void push(int code, Consumer<Parcel> event) throws RemoteException {
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(TreadBinder.CALLBACK);
                event.accept(data);
                assertTrue(listener.transact(code, data, null, IBinder.FLAG_ONEWAY));
            } finally {
                data.recycle();
            }
        }
    }

    @Test public void treadTabletBridgeSupportsLegacyFramesGettersCallbacksAndMotorCalls() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        TreadController controller = new TreadController();
        TreadBinder bridge = new TreadBinder(controller);
        Tablet tablet = new Tablet();
        AtomicInteger events = new AtomicInteger();
        Binder callback = new Binder() {
            @Override protected boolean onTransact(int code, Parcel in, Parcel out, int flags) {
                in.enforceInterface(TreadBinder.CALLBACK);
                if (code == 1) {
                    TreadParcel t = TreadParcel.read(in);
                    assertEquals(0, in.dataAvail());
                    assertEquals(67, t.value(TreadParcel.SPEED));
                    assertEquals(30, t.value(TreadParcel.INCLINE));
                    assertEquals(1, t.value(TreadParcel.KEY));
                    assertEquals(0, t.value(TreadParcel.LOCK));
                    assertEquals(-1, t.value(74));
                } else if (code == 8) {
                    assertEquals(1, in.readInt());
                    assertEquals(3, in.readInt());
                } else {
                    fail("Unexpected callback " + code);
                }
                events.incrementAndGet();
                return true;
            }
        };
        StockLink link = new StockLink(app, Runnable::run, Machine.TREAD, bridge, new StockLink.Sink() {
            @Override public void original(V1Parcel s, long time) { fail("Wrong platform"); }
            @Override public void treadmill(TreadParcel s, long time) {
                controller.sample = s;
                bridge.publish(s::write);
            }
            @Override public void failed(String reason) { fail(reason); }
        });
        controller.tablet = link;
        try {
            link.onServiceConnected(new ComponentName(app, BikeService.class), tablet);
            transact(bridge, 48, p -> {
                p.writeStrongBinder(callback);
                p.writeString(null);
                p.writeString("client");
            }, p -> {});
            tablet.push(1, p -> legacyTread(p, System.currentTimeMillis(), 1, 0));
            transact(bridge, 17, p -> {}, p -> assertEquals(67, p.readInt()));
            transact(bridge, 18, p -> {}, p -> assertEquals(30, p.readInt()));
            transact(bridge, 31, p -> {}, p -> assertEquals(1, p.readInt()));
            transact(bridge, 61, p -> {}, p -> assertEquals(143, p.readInt()));
            transact(bridge, 62, p -> {}, p -> assertEquals("speed", p.readString()));
            transact(bridge, 82, p -> {}, p -> assertEquals(3, p.readByte()));
            transact(bridge, 45, p -> p.writeInt(65), p -> {});
            transact(bridge, 46, p -> p.writeInt(35), p -> {});
            tablet.push(8, p -> { p.writeInt(1); p.writeInt(3); });
            assertThrows(IllegalStateException.class, () -> link.adjust(Prism.Control.SPEED, 70));
            link.adjust(Prism.Control.SPEED, 0);
            assertEquals(Arrays.asList(45, 65, 46, 35, 45, 0), tablet.writes);
            assertEquals(2, events.get());
            transact(bridge, 49, p -> {
                p.writeStrongBinder(callback);
                p.writeString("client");
            }, p -> {});
            bridge.lock(1, 3);
            assertEquals(2, events.get());
        } finally {
            link.close();
            bridge.close();
        }
        assertNull(tablet.listener);
        assertThrows(IllegalStateException.class, () -> link.adjust(Prism.Control.SPEED, 0));
    }

    @Test public void unifiedMetricsAreDefensiveFreshAndScoped() {
        ServiceApi api = new ServiceApi(null, null);
        AtomicInteger deliveries = new AtomicInteger();
        IMetricsListener listener = new IMetricsListener.Stub() {
            @Override public void onMetrics(android.os.Bundle sample) {
                deliveries.incrementAndGet();
                sample.clear();
            }
            @Override public void onDisconnected() { deliveries.incrementAndGet(); }
        };
        try {
            api.subscribe(listener);
            api.original(Samples.original(), true, SystemClock.elapsedRealtime());
            assertEquals(83, api.getLatest().getInt(AfferFree.RPM));
            api.getLatest().clear();
            assertEquals(218.5, api.getLatest().getDouble(AfferFree.WATTS), 0);
            api.offline();
            api.offline();
            assertEquals(2, deliveries.get());
            api.unsubscribe(listener);
            api.plus(Samples.plus(), SystemClock.elapsedRealtime() - 501);
            assertNull(api.getLatest());
            api.treadmill(Samples.treadmill(99, 1, 1), false, false, SystemClock.elapsedRealtime());
            assertFalse(api.getLatest().containsKey(AfferFree.TREAD_LOCKED));
            assertFalse(api.getLatest().containsKey(AfferFree.RPM));
            assertEquals(2, deliveries.get());
        } finally {
            api.close();
        }
    }
}
