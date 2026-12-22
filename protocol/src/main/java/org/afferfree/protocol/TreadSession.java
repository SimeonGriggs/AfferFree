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

    // Tread dial state. The two encoder fields are 2-bit quadrature states (0..3): one detent is
    // a full cycle of four state transitions; positive accumulation is one turn direction.
    private static final int QUARTER_STEPS_PER_DETENT = 4;
    private static final int DIAL_DIRECTION = 1;
    private int dialSpeedStep = 1, dialInclineStep = 5;
    private int rightState = -1, leftState = -1;
    private int rightQuarter, leftQuarter;
    private int lastLeftButton = -1, lastRightButton = -1;
    private boolean inputsSeen;
    private int loggedLock = -1, loggedSc = -1;
    private int loggedState = -1, loggedControls = -1, loggedHealth = -1;
    private int pollCount;
    private boolean unlockLogged;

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
            TreadStatus next = new TreadStatus(reply, platform.supports(Prism.VALID_FOOTERS));
            if (next.state != loggedState || next.controls != loggedControls
                    || next.health != loggedHealth) {
                loggedState = next.state;
                loggedControls = next.controls;
                loggedHealth = next.health;
                System.out.println("AfferFreeTread: status state=" + next.state + " controls="
                        + next.controls + " health=" + next.health + " key=" + next.key
                        + " action=" + next.actionButton() + " lock=" + next.lockState
                        + " hex=" + hex(reply, reply.length));
            }
            if ((++pollCount % 40) == 0) {
                System.out.println("AfferFreeTread: poll hex=" + hex(reply, reply.length));
            }
            last = next;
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
        if (last.lockState != loggedLock || last.scStateRaw != loggedSc) {
            System.out.println("AfferFreeTread: state lock=" + last.lockState
                    + " sc=0x" + Integer.toHexString(last.scStateRaw));
            loggedLock = last.lockState;
            loggedSc = last.scStateRaw;
            if (last.lockState == 0) unlockLogged = false;
        }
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
            else if (!unlockLogged) {
                unlockLogged = true;
                System.out.println("AfferFreeTread: unlock sent legacy=" + legacyUnlock);
            }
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
        int right = s.rightEncoder() & 3, left = s.leftEncoder() & 3;
        if (!inputsSeen) {
            inputsSeen = true;
            rightState = right;
            leftState = left;
            lastLeftButton = s.leftButton();
            lastRightButton = s.rightButton();
            System.out.println("AfferFreeTread: inputs start R=" + right + " L=" + left
                    + " leftButton=" + lastLeftButton + " rightButton=" + lastRightButton);
            return;
        }
        if (s.leftButton() != lastLeftButton) {
            int pressed = s.leftButton() & ~lastLeftButton;
            System.out.println("AfferFreeTread: left button " + lastLeftButton + "->" + s.leftButton()
                    + " pressed=" + pressed);
            lastLeftButton = s.leftButton();
            if ((pressed & 1) != 0) nudge(Prism.Control.INCLINE, 5, s.targetIncline, s.maxIncline);
            if ((pressed & 2) != 0) nudge(Prism.Control.INCLINE, -5, s.targetIncline, s.maxIncline);
        }
        if (s.rightButton() != lastRightButton) {
            int pressed = s.rightButton() & ~lastRightButton;
            System.out.println("AfferFreeTread: right button " + lastRightButton + "->" + s.rightButton()
                    + " pressed=" + pressed);
            lastRightButton = s.rightButton();
            if ((pressed & 1) != 0) nudge(Prism.Control.SPEED, 10, s.targetSpeed, s.maxSpeed);
            if ((pressed & 2) != 0) nudge(Prism.Control.SPEED, -10, s.targetSpeed, s.maxSpeed);
        }
        int qr = quadrature(rightState, right);
        if (qr != 0) {
            rightState = right;
            rightQuarter += qr * DIAL_DIRECTION;
            System.out.println("AfferFreeTread: right encoder " + right + " q=" + rightQuarter);
        }
        int ql = quadrature(leftState, left);
        if (ql != 0) {
            leftState = left;
            leftQuarter += ql * DIAL_DIRECTION;
            System.out.println("AfferFreeTread: left encoder " + left + " q=" + leftQuarter);
        }
        int maxSpeed = s.maxSpeed, maxIncline = Math.floorDiv(s.maxIncline, 5) * 5;
        if (Math.abs(rightQuarter) >= QUARTER_STEPS_PER_DETENT) {
            int detents = rightQuarter / QUARTER_STEPS_PER_DETENT;
            rightQuarter -= detents * QUARTER_STEPS_PER_DETENT;
            nudge(Prism.Control.SPEED, detents * dialSpeedStep, s.targetSpeed, maxSpeed);
        }
        if (Math.abs(leftQuarter) >= QUARTER_STEPS_PER_DETENT) {
            int detents = leftQuarter / QUARTER_STEPS_PER_DETENT;
            leftQuarter -= detents * QUARTER_STEPS_PER_DETENT;
            nudge(Prism.Control.INCLINE, detents * dialInclineStep, s.targetIncline, maxIncline);
        }
    }

    private static int quadrature(int from, int to) {
        int d = (to - from) & 3;
        return d == 1 ? 1 : d == 3 ? -1 : 0;
    }

    /** Change one target by a tenths delta from physical dial/button input. */
    private void nudge(Prism.Control command, int deltaTenths, int current, int maximum) {
        if (deltaTenths == 0) return;
        int limit = maximum > 0 ? maximum : 125;
        int target = current + deltaTenths;
        if (command == Prism.Control.SPEED) target = Math.max(5, Math.min(limit, target));
        else target = Math.max(0, Math.min(limit, target));
        System.out.println("AfferFreeTread: " + command + " delta=" + deltaTenths
                + " current=" + current + " target=" + target);
        if (target == current) return;
        try {
            adjust(command, target, true);
        } catch (IOException | RuntimeException e) {
            System.out.println("AfferFreeTread: " + command + " target=" + target
                    + " rejected: " + e.getMessage());
        }
    }

    private static String hex(byte[] data, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length && i < data.length; i++) sb.append(String.format("%02x", data[i] & 255));
        return sb.toString();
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
