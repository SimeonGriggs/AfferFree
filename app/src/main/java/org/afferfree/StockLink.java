package org.afferfree;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import org.afferfree.client.AfferFree;
import org.afferfree.protocol.Prism;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** Optional connection to the system owner of an inaccessible controller on a stock tablet. */
final class StockLink implements ServiceConnection, AutoCloseable {
    interface Sink {
        void original(V1Parcel sample, long received);
        void treadmill(TreadParcel sample, long received);
        void failed(String reason);
    }

    final Machine machine;
    final long opened = SystemClock.elapsedRealtime();
    private final Context context;
    private final Executor io;
    private final Sink sink;
    private final SensorBinder bridge;
    private final TreadGate gate = new TreadGate();
    private final String api, callback;
    private final int register;
    private volatile IBinder remote;
    private volatile boolean closed;
    private boolean bound;

    StockLink(Context context, Executor io, Machine machine, SensorBinder bridge, Sink sink) {
        this.context = context;
        this.io = io;
        this.machine = machine;
        this.bridge = bridge;
        this.sink = sink;
        boolean bike = machine == Machine.BIKE;
        api = bike ? V1Binder.API : TreadBinder.API;
        callback = bike ? V1Binder.CALLBACK : TreadBinder.CALLBACK;
        register = bike ? 1 : 48;
        listener.attachInterface(null, callback);
    }

    static boolean available(Context context) {
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(SensorBinder.PACKAGE, 0);
            return info.enabled && (info.flags & (ApplicationInfo.FLAG_SYSTEM
                    | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        } catch (PackageManager.NameNotFoundException | SecurityException e) {
            return false;
        }
    }

    boolean bind() {
        Intent intent = new Intent(api).setClassName(SensorBinder.PACKAGE,
                SensorBinder.PACKAGE + ".AffernetService");
        bound = context.bindService(intent, this, Context.BIND_AUTO_CREATE);
        return bound;
    }

    private void post(Runnable task) {
        if (closed) return;
        try {
            io.execute(() -> {
                if (!closed) task.run();
            });
        } catch (RejectedExecutionException ignored) {
            // Service has stopped.
        }
    }

    @Override public void onServiceConnected(ComponentName name, IBinder service) {
        post(() -> {
            try {
                if (!api.equals(service.getInterfaceDescriptor())) {
                    throw new IllegalStateException("Unexpected tablet sensor interface");
                }
                remote = service;
                subscribe(service, true);
            } catch (RemoteException | RuntimeException e) {
                sink.failed("Sensor registration failed");
            }
        });
    }

    private void lost() {
        gate.invalidate();
        remote = null;
        post(() -> sink.failed("Tablet sensor service disconnected"));
    }

    @Override public void onServiceDisconnected(ComponentName name) { lost(); }
    @Override public void onBindingDied(ComponentName name) { lost(); }
    @Override public void onNullBinding(ComponentName name) { lost(); }

    private void subscribe(IBinder service, boolean add) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(api);
            data.writeStrongBinder(listener);
            if (add && machine == Machine.TREAD) data.writeString(null);
            data.writeString(context.getPackageName());
            if (!service.transact(add ? register : register + 1, data, reply, 0)) {
                throw new IllegalStateException("Sensor callback unavailable");
            }
            reply.readException();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private final Binder listener = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) {
                return super.onTransact(code, data, reply, flags);
            }
            data.enforceInterface(callback);
            if (closed || remote == null) return false;
            try {
                switch (code) {
                    case 1 -> {
                        long received = SystemClock.elapsedRealtime();
                        if (machine == Machine.BIKE) {
                            V1Parcel bike = V1Parcel.read(data);
                            post(() -> sink.original(bike, received));
                        } else {
                            TreadParcel tread = TreadParcel.read(data);
                            long age = System.currentTimeMillis() - tread.time();
                            if (age < 0 || age > AfferFree.MAX_AGE_MS) {
                                gate.invalidate();
                                return true;
                            }
                            gate.observe(tread, received);
                            post(() -> sink.treadmill(tread, received - age));
                        }
                    }
                    case 2 -> {
                        gate.invalidate();
                        long error = data.readLong();
                        post(() -> bridge.error(error));
                    }
                    case 3 -> {
                        gate.invalidate();
                        int progress = data.readInt();
                        boolean done = data.readInt() != 0;
                        long error = data.readLong();
                        post(() -> bridge.calibration(progress, done, error));
                    }
                    case 8 -> {
                        if (!(bridge instanceof TreadBinder tread)) return false;
                        if (data.dataAvail() < 8) throw new IllegalArgumentException("Truncated lock event");
                        int state = data.readInt(), reason = data.readInt();
                        gate.lock(state);
                        post(() -> tread.lock(state, reason));
                    }
                    case 9 -> {
                        if (!(bridge instanceof TreadBinder tread)) return false;
                        byte event = data.readByte();
                        long value = data.readLong();
                        post(() -> tread.controlEvent(event, value));
                    }
                    default -> { return false; }
                }
                return true;
            } catch (RuntimeException e) {
                gate.invalidate();
                post(() -> sink.failed("Invalid " + machine.label + " sensor data"));
                return false;
            }
        }
    };

    int[] calibration() {
        IBinder service = remote;
        if (machine != Machine.BIKE || service == null || closed) return null;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(api);
            data.writeInt(31);
            if (!service.transact(11, data, reply, 0)) return null;
            reply.readException();
            int[] values = new int[31];
            reply.readIntArray(values);
            return values;
        } catch (RemoteException | RuntimeException e) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    void adjust(Prism.Control command, int tenths) {
        IBinder service = remote;
        if (machine != Machine.TREAD || service == null || closed) {
            throw new IllegalStateException("Tread service unavailable");
        }
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(api);
            data.writeInt(tenths);
            synchronized (gate) {
                gate.check(command, tenths, SystemClock.elapsedRealtime(), System.currentTimeMillis());
                if (closed || service != remote
                        || !service.transact(command.transaction, data, null, IBinder.FLAG_ONEWAY)) {
                    throw new IllegalStateException("Tread command unavailable");
                }
            }
        } catch (RemoteException e) {
            throw new IllegalStateException("Tread service disconnected", e);
        } finally {
            data.recycle();
        }
    }

    @Override public void close() {
        closed = true;
        gate.invalidate();
        IBinder service = remote;
        remote = null;
        if (service != null) {
            try { subscribe(service, false); } catch (RemoteException | RuntimeException ignored) { }
        }
        if (bound) {
            try { context.unbindService(this); } catch (IllegalArgumentException ignored) {
                // Android can release a binding during service teardown.
            }
            bound = false;
        }
    }
}
