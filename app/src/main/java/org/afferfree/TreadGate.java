package org.afferfree;

import org.afferfree.protocol.Prism;

/** A command is valid only for its current live tablet connection. Nothing is queued for later. */
final class TreadGate {
    private TreadParcel latest;
    private long received;
    private boolean lockedByEvent;
    private boolean waitingForStop;
    private long lastPacketTime;

    synchronized void observe(TreadParcel sample, long elapsed) {
        if (sample.time() <= lastPacketTime) {
            latest = null;
            return;
        }
        lastPacketTime = sample.time();
        received = elapsed;
        latest = sample;
        if (sample.value(TreadParcel.SPEED) == 0 && sample.value(TreadParcel.TARGET_SPEED) == 0) {
            waitingForStop = false;
        }
    }

    synchronized void lock(int state) {
        lockedByEvent = state != 0;
        latest = null; // An unlock still needs a new data frame.
    }

    synchronized void invalidate() { latest = null; }

    synchronized void check(Prism.Control command, int target, long elapsed, long wallTime) {
        command.validate(target);
        if (command.isStop(target)) {
            // One-way Binder calls can race callbacks queued before this request.
            waitingForStop = true;
            latest = null;
            lastPacketTime = Math.max(lastPacketTime, wallTime);
            return;
        }
        if (command == Prism.Control.SPEED && waitingForStop) {
            throw new IllegalStateException("Waiting for the Tread to confirm a stop");
        }
        TreadParcel s = latest;
        if (s == null || elapsed < received || elapsed - received > 500
                || wallTime < s.time() || wallTime - s.time() > 500) {
            throw new IllegalStateException("Waiting for fresh Tread data");
        }
        command.checkState(target, lockedByEvent ? 1 : s.value(TreadParcel.LOCK), s.value(TreadParcel.KEY),
                s.value(TreadParcel.STATE), s.value(TreadParcel.SC_STATE), s.value(TreadParcel.DETECTION),
                s.value(TreadParcel.PERSON), s.value(TreadParcel.SPEED), s.value(TreadParcel.TARGET_SPEED),
                s.value(command == Prism.Control.SPEED ? TreadParcel.MAX_SPEED : TreadParcel.MAX_INCLINE));
    }
}
