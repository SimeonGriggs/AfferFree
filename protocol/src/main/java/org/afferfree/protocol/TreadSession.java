package org.afferfree.protocol;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Serialized Prism transactions. A failed request invalidates this connection. */
public final class TreadSession implements AutoCloseable {
    private final Transport port;
    private final LongSupplier now;
    private Prism platform;
    private TreadStatus last;
    private long received;
    private long activeSent, wakeSent, unlockSent;
    private boolean legacyUnlock;
    private boolean waitingForStop;
    private boolean closed;

    // Tread dial state: last seen encoders/buttons and the remainder of partial detents.
    private int lastRightEncoder = Integer.MIN_VALUE, lastLeftEncoder = Integer.MIN_VALUE;
    private int lastLeftButton = -1, lastRightButton = -1, lastActionButton = -1;
    private int rightRemainder, leftRemainder;
    private boolean inputsSeen;
    private int dialSpeedStep = 1, dialInclineStep = 5, encoderPerDetent = 1;

    public TreadSession(Transport port) { this(port, System::nanoTime); }

    TreadSession(Transport port, LongSupplier now) {
        this.port = port;
        this.now = now;
    }

    public synchronized Prism connect() throws IOException {
        if (closed) throw new IOException("Port closed");
        platform = null;
        last = null;
        try {
            platform = new Prism(Exchange.request(port, Prism.identify(), Prism.SIZE,
                    Prism.TIMEOUT_MS, now));
            return platform;
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    public synchronized TreadStatus poll() throws IOException {
        if (platform == null || closed) throw new IOException("No identified Prism controller");
        try {
            byte[] reply = Exchange.request(port, Prism.poll(), platform.statusSize, Prism.TIMEOUT_MS, now);
            last = new TreadStatus(reply, platform.supports(Prism.VALID_FOOTERS));
            received = now.getAsLong();
            if (last.speed == 0 && last.targetSpeed == 0) waitingForStop = false;
            return last;
        } catch (IOException | IllegalArgumentException e) {
            platform = null;
            last = null;
            throw new IOException(e.getMessage(), e);
        }
    }

    /**
     * Keep the controller awake and unlocked the way Peloton's own stack does: a periodic "class
     * active" state plus the screen-on and unlock requests whenever the controller reports a
     * sleep or lock state. Best effort: failures are ignored and retried; polling continues.
     */
    public synchronized void maintain() {
        if (platform == null || closed) return;
        long nowMs = TimeUnit.NANOSECONDS.toMillis(now.getAsLong());
        boolean footer = platform.supports(Prism.VALID_FOOTERS);
        if (nowMs - activeSent >= 3000) {
            activeSent = nowMs;
            control(Prism.IN_CLASS, Prism.inClass(1), footer);
        }
        if (last == null) return;
        if (last.lockState == 0 && last.scStateRaw != 0x88) {
            legacyUnlock = false;
            return;
        }
        if (nowMs - wakeSent >= 2000) {
            wakeSent = nowMs;
            control(Prism.SCREEN, Prism.screen(1), footer);
        }
        if (nowMs - unlockSent >= 1500) {
            unlockSent = nowMs;
            boolean sent = legacyUnlock
                    ? control(Prism.UNLOCK_LEGACY, Prism.unlockLegacy(), footer)
                    : control(Prism.LOCK, Prism.unlock(), footer);
            if (!sent) legacyUnlock = !legacyUnlock;
        }
    }

    private boolean control(int id, byte[] request, boolean footer) {
        try {
            byte[] reply = Exchange.request(port, request, 84, Prism.TIMEOUT_MS, now);
            Prism.checkControlReply(id, reply, footer);
            return true;
        } catch (IOException | IllegalArgumentException ignored) {
            return false;
        }
    }

    /**
     * Translate physical dial movement into speed/incline targets. Only physical local input can
     * start a stopped belt, and only with the runner detected on the belt and the safety key in.
     */
    public synchronized void handleInputs() {
        TreadStatus s = last;
        if (s == null || platform == null || closed) return;
        int right = s.rightEncoder(), left = s.leftEncoder();
        if (!inputsSeen) {
            inputsSeen = true;
            lastRightEncoder = right;
            lastLeftEncoder = left;
            lastLeftButton = s.leftButton();
            lastRightButton = s.rightButton();
            lastActionButton = s.actionButton();
            System.out.println("AfferFreeTread: inputs encoderR=" + right + " encoderL=" + left
                    + " leftButton=" + lastLeftButton + " rightButton=" + lastRightButton
                    + " actionButton=" + lastActionButton);
            return;
        }
        boolean log = false;
        if (right != lastRightEncoder || left != lastLeftEncoder
                || s.leftButton() != lastLeftButton || s.rightButton() != lastRightButton
                || s.actionButton() != lastActionButton) log = true;
        if (log) {
            System.out.println("AfferFreeTread: inputs encoderR=" + right + " encoderL=" + left
                    + " leftButton=" + s.leftButton() + " rightButton=" + s.rightButton()
                    + " actionButton=" + s.actionButton() + " targetSpeed=" + s.targetSpeed
                    + " targetIncline=" + s.targetIncline);
        }
        int dr = right - lastRightEncoder, dl = left - lastLeftEncoder;
        lastRightEncoder = right;
        lastLeftEncoder = left;
        lastLeftButton = s.leftButton();
        lastRightButton = s.rightButton();
        lastActionButton = s.actionButton();
        int maxSpeed = s.maxSpeed, maxIncline = Math.floorDiv(s.maxIncline, 5) * 5;
        if (dr != 0)
            rightRemainder = dial(rightRemainder + dr, Prism.Control.SPEED, dialSpeedStep,
                    s.targetSpeed, maxSpeed);
        if (dl != 0)
            leftRemainder = dial(leftRemainder + dl, Prism.Control.INCLINE, dialInclineStep,
                    s.targetIncline, maxIncline);
    }

    /** Apply accumulated encoder counts for one dial as a single target change. */
    private int dial(int counts, Prism.Control command, int step, int current, int maximum) {
        int detents = counts / encoderPerDetent;
        int remainder = counts - detents * encoderPerDetent;
        if (detents == 0) return counts;
        int limit = maximum > 0 ? maximum : (command == Prism.Control.SPEED ? 125 : 125);
        int target = current + detents * step;
        if (command == Prism.Control.SPEED) target = Math.max(5, Math.min(limit, target));
        else target = Math.max(0, Math.min(limit, target));
        if (target == current) return remainder;
        try {
            adjust(command, target, true);
        } catch (IOException | RuntimeException e) {
            System.out.println("AfferFreeTread: dial " + command + " target=" + target
                    + " rejected: " + e.getMessage());
        }
        return remainder;
    }

    /** Software command (Binder 45/46): never starts a stopped belt. */
    public synchronized void adjust(Prism.Control command, int tenths) throws IOException {
        adjust(command, tenths, false);
    }

    private synchronized void adjust(Prism.Control command, int tenths, boolean localDial)
            throws IOException {
        if (platform == null || closed) throw new IOException("No identified Prism controller");
        command.validate(tenths);
        if (command.isStop(tenths)) {
            // A command acknowledgement can precede physical deceleration.
            waitingForStop = true;
        } else {
            if (command == Prism.Control.SPEED && waitingForStop) {
                throw new IllegalStateException("Waiting for the Tread to confirm a stop");
            }
            if (last == null || now.getAsLong() - received > TimeUnit.MILLISECONDS.toNanos(500)) {
                throw new IllegalStateException("Waiting for fresh Tread data");
            }
            if (!platform.supports(Prism.SLEEP_LOCK) || !platform.supports(Prism.VALID_FOOTERS)) {
                throw new IllegalStateException("Controller cannot confirm Tread Lock");
            }
            if (localDial) {
                // The runner is physically turning the dial: the belt may start with a runner on it.
                if (last.lockState != 0 || last.key != 1)
                    throw new IllegalStateException("Check Tread Lock and the safety key");
                if (last.state != 0 || last.scState != 2)
                    throw new IllegalStateException("Tread is not ready");
                if (command == Prism.Control.SPEED
                        && last.personDetection() != 0 && last.person != 1)
                    throw new IllegalStateException("Tread has not detected a runner");
                int maximum = command == Prism.Control.SPEED ? last.maxSpeed : last.maxIncline;
                if (maximum <= 0 || tenths > maximum)
                    throw new IllegalArgumentException("Outside Tread limits");
            } else {
                command.checkState(tenths, last.sleepLock(), last.key, last.state, last.scState,
                        last.personDetection(), last.person, last.speed, last.targetSpeed,
                        command == Prism.Control.SPEED ? last.maxSpeed : last.maxIncline);
            }
        }
        last = null;
        try {
            byte[] reply = Exchange.request(port, command.encode(tenths), 84, Prism.TIMEOUT_MS, now);
            command.checkReply(reply, platform.supports(Prism.VALID_FOOTERS));
        } catch (IOException | IllegalArgumentException e) {
            platform = null;
            throw new IOException(e.getMessage(), e);
        }
    }

    @Override public synchronized void close() throws IOException {
        platform = null;
        last = null;
        if (!closed) {
            closed = true;
            port.close();
        }
    }
}
