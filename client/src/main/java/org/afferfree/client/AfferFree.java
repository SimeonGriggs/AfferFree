package org.afferfree.client;

import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;

/** Binding intent and primitive Bundle keys. The client has no dependency on USB or vendor code. */
public final class AfferFree {
    private AfferFree() {}

    /** Require the USB-only service. Older versions do not advertise this action. */
    public static final String ACTION_USB = "org.afferfree.client.USB";

    public static Intent intent() {
        return new Intent(ACTION_USB).setPackage("org.afferfree");
    }

    public static final long MAX_AGE_MS = 500L;
    public static final String MACHINE = "machine"; // String
    public static final String BIKE = "bike", BIKE_PLUS = "bike_plus", TREAD = "tread";
    public static final String SOURCE = "source"; // String
    public static final String USB = "usb";
    public static final String RECEIVED_MS = "receivedElapsedRealtimeMs"; // long
    public static final String SEQUENCE = "sequence"; // long, increasing for this service lifetime
    public static final String RPM = "rpm"; // int, crank
    public static final String WATTS = "watts"; // double
    public static final String RESISTANCE = "resistance"; // int, percent
    public static final String TARGET_RESISTANCE = "targetResistance"; // int, Bike+
    public static final String TARGET_WATTS = "targetWatts"; // int, Bike+ when active
    public static final String MOTOR_POSITION = "motorPosition"; // int, Bike+
    public static final String ADC = "adc"; // int, original Bike when available
    public static final String SPEED_MPH = "speedMph"; // double
    public static final String GRADE_PERCENT = "gradePercent"; // double
    public static final String TARGET_SPEED_MPH = "targetSpeedMph"; // double
    public static final String TARGET_GRADE_PERCENT = "targetGradePercent"; // double
    public static final String MAX_SPEED_MPH = "maxSpeedMph"; // double
    public static final String MAX_GRADE_PERCENT = "maxGradePercent"; // double
    public static final String SAFETY_KEY = "safetyKey"; // int, 0 removed, 1 present
    public static final String TREAD_LOCKED = "treadLocked"; // boolean, absent when unknown
    public static final String PERSON_PRESENT = "personPresent"; // int, controller value
    public static final String MOTOR_RPM = "motorRpm"; // int, Tread

    /** Also check age on receipt. One-way callbacks may wait in a busy consumer's Binder queue. */
    public static boolean isFresh(Bundle sample) {
        if (sample == null || !sample.containsKey(RECEIVED_MS)) return false;
        long age = SystemClock.elapsedRealtime() - sample.getLong(RECEIVED_MS);
        return age >= 0 && age <= MAX_AGE_MS;
    }
}
