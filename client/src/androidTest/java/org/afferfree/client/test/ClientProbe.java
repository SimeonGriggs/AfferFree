package org.afferfree.client.test;

import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;

import org.afferfree.client.AfferFree;
import org.afferfree.client.IAfferFree;
import org.afferfree.client.IMetricsListener;

/** Separate emulator-only app. Real service discovery, then commands against the test double only. */
public final class ClientProbe extends Service implements ServiceConnection {
    private Messenger receiver;
    private IAfferFree fixture;
    private boolean bound;

    @Override public IBinder onBind(Intent intent) {
        if (!"ranchu".equals(Build.HARDWARE) && !"goldfish".equals(Build.HARDWARE)) return null;
        return new Messenger(new Handler(Looper.getMainLooper(), message -> {
            receiver = message.replyTo;
            if (message.what == 1) {
                bound = bindService(AfferFree.intent(), this, BIND_AUTO_CREATE);
                if (!bound) send(-1, null);
            } else if (message.what == 2) {
                fixture = IAfferFree.Stub.asInterface(message.getData().getBinder("simulated"));
                try {
                    fixture.subscribe(listener);
                    send(2, fixture.getLatest());
                } catch (RemoteException | RuntimeException e) {
                    send(-2, null);
                }
            }
            return true;
        })).getBinder();
    }

    @Override public void onServiceConnected(ComponentName name, IBinder remote) {
        try {
            IAfferFree live = IAfferFree.Stub.asInterface(remote);
            if (!"org.afferfree".equals(name.getPackageName())
                    || !IAfferFree.DESCRIPTOR.equals(remote.getInterfaceDescriptor())
                    || remote.queryLocalInterface(IAfferFree.DESCRIPTOR) != null) {
                send(-1, null);
                return;
            }
            // Binding succeeds even without hardware. The device should report USB offline.
            if (live.getLatest() != null) {
                send(-1, null);
                return;
            }
            Bundle result = new Bundle();
            result.putString("connectionError", live.getConnectionError());
            send(1, result);
        } catch (RemoteException | RuntimeException e) {
            send(-1, null);
        }
    }

    @Override public void onServiceDisconnected(ComponentName name) { send(-1, null); }

    private final IMetricsListener listener = new IMetricsListener.Stub() {
        @Override public void onMetrics(Bundle sample) {
            try {
                if (!AfferFree.isFresh(sample)) {
                    send(-3, null);
                    return;
                }
                switch (sample.getString(AfferFree.MACHINE, "")) {
                    case AfferFree.BIKE_PLUS -> {
                        fixture.setResistance(42);
                        fixture.setTargetPower(230);
                        fixture.stopTargetPower();
                    }
                    case AfferFree.TREAD -> {
                        fixture.setSpeed(60);
                        fixture.setIncline(35);
                        fixture.stopBelt();
                    }
                    case AfferFree.BIKE -> {
                        try {
                            fixture.setResistance(42);
                            send(-4, null);
                            return;
                        } catch (IllegalStateException expected) {
                            // The original Bike has a manual knob.
                        }
                    }
                }
                send(3, fixture.getLatest());
            } catch (RemoteException | RuntimeException e) {
                send(-5, null);
            }
        }
        @Override public void onDisconnected() { send(4, null); }
    };

    private void send(int code, Bundle value) {
        Message result = Message.obtain(null, code, Process.myUid(), Process.myPid());
        if (value != null) result.setData(value);
        try { receiver.send(result); } catch (RemoteException ignored) { }
    }

    @Override public void onDestroy() {
        if (fixture != null) {
            try { fixture.unsubscribe(listener); } catch (RemoteException ignored) { }
        }
        if (bound) unbindService(this);
        super.onDestroy();
    }
}
