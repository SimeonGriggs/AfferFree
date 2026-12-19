package org.afferfree;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteCallbackList;
import android.os.RemoteException;

import java.util.function.Consumer;

/** One independent listener set per Binder contract. Publish only on the service I/O thread. */
final class Callbacks {
    private final RemoteCallbackList<IInterface> clients = new RemoteCallbackList<>();
    private final String descriptor;

    Callbacks(String descriptor) { this.descriptor = descriptor; }

    void update(IBinder binder, boolean add) {
        if (binder == null) throw new IllegalArgumentException("Missing callback binder");
        IInterface client = () -> binder;
        if (add) clients.register(client);
        else clients.unregister(client);
    }

    void broadcast(int code, Consumer<Parcel> encode) {
        int count = clients.beginBroadcast();
        try {
            for (int i = 0; i < count; i++) {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(descriptor);
                    encode.accept(data);
                    clients.getBroadcastItem(i).asBinder().transact(code, data, null, IBinder.FLAG_ONEWAY);
                } catch (RemoteException | RuntimeException ignored) {
                    // A failed listener must not interrupt polling or subsequent clients.
                } finally {
                    data.recycle();
                }
            }
        } finally {
            clients.finishBroadcast();
        }
    }

    void close() { clients.kill(); }
}
