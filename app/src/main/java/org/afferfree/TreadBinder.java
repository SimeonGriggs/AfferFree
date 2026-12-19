package org.afferfree;

import android.os.Parcel;

import org.afferfree.protocol.Prism;

final class TreadBinder extends SensorBinder {
    static final String API = PACKAGE + ".ITreadInterface";
    static final String CALLBACK = PACKAGE + ".ITreadCallback";

    interface Controller {
        TreadParcel tread();
        void adjust(Prism.Control command, int tenths);
        boolean supports(int feature);
    }

    private final Controller controller;

    TreadBinder(Controller controller) {
        super(API, CALLBACK, 48, 47);
        this.controller = controller;
    }

    @Override boolean transactSensor(int code, Parcel in, Parcel out) {
        if (code == 45 || code == 46) {
            if (in.dataAvail() != 4) throw new IllegalArgumentException("Expected one target");
            Prism.Control command = code == 45 ? Prism.Control.SPEED : Prism.Control.INCLINE;
            int tenths = in.readInt();
            command.validate(tenths);
            controller.adjust(command, tenths);
            if (out != null) out.writeNoException();
            return true;
        }
        if (out == null) return false;
        if (code == 83) {
            // RemoteCallbackList already removes our listeners on process death.
            if (in.readStrongBinder() == null) throw new IllegalArgumentException("Missing client binder");
            in.readString();
            out.writeNoException();
            return true;
        }
        if (code == 88) {
            int bit = in.readInt();
            out.writeNoException();
            out.writeInt(controller.supports(bit) ? 1 : 0);
            return true;
        }
        if (!(code >= 1 && code <= 42 || code == 44 || code >= 61 && code <= 64 || code == 82)) {
            return false;
        }
        TreadParcel s = controller.tread();
        if (s == null) throw new IllegalStateException("Tread offline");
        out.writeNoException();
        switch (code) {
            case 41 -> out.writeInt(s.value(TreadParcel.SC_STATE) == 1 ? 1 : 0);
            case 42 -> out.writeLong(0);
            case 44 -> out.writeInt(0);
            case 61, 62, 63, 64 -> s.writeField(out, code - 17);
            case 82 -> out.writeByte((byte) s.value(TreadParcel.CONTROLS));
            default -> s.writeField(out, code);
        }
        return true;
    }

    void lock(int locked, int reason) {
        listeners.broadcast(8, p -> {
            p.writeInt(locked);
            p.writeInt(reason);
        });
    }

    void controlEvent(byte event, long value) {
        listeners.broadcast(9, p -> {
            p.writeByte(event);
            p.writeLong(value);
        });
    }
}
