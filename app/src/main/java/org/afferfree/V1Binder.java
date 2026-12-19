package org.afferfree;

import android.os.Parcel;

import java.util.function.Supplier;

final class V1Binder extends SensorBinder {
    static final String API = "com.onepeloton.affernetservice.IV1Interface";
    private static final String CALLBACK = "com.onepeloton.affernetservice.IV1Callback";
    private final Supplier<int[]> calibration;

    V1Binder(Supplier<int[]> calibration) {
        super(API, CALLBACK, 1, 4);
        this.calibration = calibration;
    }

    @Override boolean transactSensor(int code, Parcel in, Parcel out) {
        if (code != 11 || out == null) return false;
        if (in.dataAvail() != 4 || in.readInt() != 31) {
            throw new IllegalArgumentException("Expected 31 calibration points");
        }
        int[] points = calibration.get();
        if (points == null) throw new IllegalStateException("Bike calibration table unavailable");
        out.writeNoException();
        out.writeIntArray(points);
        return true;
    }
}
