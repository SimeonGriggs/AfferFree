package org.afferfree;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserManager;

import org.afferfree.client.AfferFree;
import org.afferfree.client.IAfferFree;
import org.afferfree.protocol.BikeSession;
import org.afferfree.protocol.BikeStatus;
import org.afferfree.protocol.Control;
import org.afferfree.protocol.Diagnostics;
import org.afferfree.protocol.Prism;
import org.afferfree.protocol.Titan;
import org.afferfree.protocol.TreadSession;
import org.afferfree.protocol.V1;
import org.afferfree.protocol.V1Session;
import org.afferfree.protocol.V1Status;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** One direct USB connection shared by all Binder clients and the dashboard. */
public final class BikeService extends Service implements BikeBinder.Controller, TreadBinder.Controller {
    private static final String CHANNEL = "bike";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final UsbTrace trace = new UsbTrace();
    private final Runnable reportUsb = new Runnable() {
        @Override public void run() {
            if (stopped) return;
            trace.summary();
            main.postDelayed(this, 1000);
        }
    };
    private boolean started, online;
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor();
    private final BikeBinder binder = new BikeBinder(this);
    private final V1Binder original = new V1Binder(this::calibration);
    private final TreadBinder treadmill = new TreadBinder(this);
    private final ServiceApi api = new ServiceApi(this, this);
    private UsbManager manager;
    private volatile BikeSession session;
    private volatile V1Session serialBike;
    private volatile TreadSession serialTread;
    private volatile Titan platform;
    private volatile Prism prism;
    private volatile Machine machine = Machine.NONE;
    private volatile BikeStatus last;
    private volatile V1Status bikeData;
    private volatile TreadParcel treadData;
    private volatile long received = -1000;
    private volatile String message = "Looking for a USB controller";
    private volatile boolean stopped;
    private int requestedId = -1;
    private int retryMs = 1000;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, BikeService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        manager = getSystemService(UsbManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Equipment connection", NotificationManager.IMPORTANCE_LOW));
        if (BuildConfig.DEBUG) {
            trace.event("service=" + BuildConfig.VERSION_NAME);
            main.postDelayed(reportUsb, 1000);
        }
        io.execute(this::tick);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!started) {
            started = true;
            foreground(fresh());
        }
        return START_STICKY;
    }

    private void foreground(boolean connected) {
        if (stopped || !started) return;
        online = connected;
        PendingIntent dashboard = PendingIntent.getActivity(this, 0, new Intent(this, Dashboard.class),
                PendingIntent.FLAG_IMMUTABLE);
        Notification status = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.title))
                .setContentText(connected ? machine.label + " connected" : getString(R.string.waiting))
                .setContentIntent(dashboard).setOnlyAlertOnce(true).setOngoing(true).build();
        if (Build.VERSION.SDK_INT >= 29) {
            int type = Build.VERSION.SDK_INT >= 34 && !connected
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
            try {
                startForeground(1, status, type);
            } catch (SecurityException e) {
                if (Build.VERSION.SDK_INT < 34 || !connected) throw e;
                foreground(false);
            }
        } else {
            startForeground(1, status);
        }
    }

    @Override public IBinder onBind(Intent intent) {
        String action = intent.getAction();
        if (AfferFree.ACTION_USB.equals(action) || IAfferFree.DESCRIPTOR.equals(action)) return api;
        if (action == null || BikeBinder.API.equals(action)) return binder;
        if (V1Binder.API.equals(action)) return original;
        if (TreadBinder.API.equals(action)) return treadmill;
        return null;
    }

    private void tick() {
        if (stopped) return;
        int delay = 1000;
        try {
            if (session == null && serialBike == null && serialTread == null && !open()) return;
            trace.stage("poll");
            if (session != null) {
                BikeStatus status = session.poll();
                if (stopped) return;
                last = status;
                connected();
                api.plus(status, received);
                binder.publish(status);
                delay = Titan.INTERVAL_MS;
            } else if (serialBike != null) {
                V1Status status = serialBike.poll();
                if (stopped) return;
                bikeData = status;
                connected();
                api.original(status, received);
                original.publish(new V1Parcel(status)::write);
                delay = V1.INTERVAL_MS;
            } else if (serialTread != null) {
                boolean lockKnown = prism.supports(Prism.SLEEP_LOCK);
                TreadParcel status = TreadParcel.direct(serialTread.poll(), System.currentTimeMillis(), lockKnown);
                if (stopped) return;
                treadData = status;
                connected();
                api.treadmill(status, lockKnown, received);
                treadmill.publish(status::write);
                delay = Prism.INTERVAL_MS;
            }
        } catch (IOException | RuntimeException e) {
            // Repeated force claims can keep detaching the kernel driver on a busy controller.
            if (machine == Machine.PLUS) {
                delay = retryMs;
                retryMs = Math.min(8000, retryMs * 2);
            }
            trace.failure(e, delay);
            message = e.getMessage() == null ? "USB connection lost" : e.getMessage();
            disconnect();
        } finally {
            if (!stopped) io.schedule(this::tick, delay, TimeUnit.MILLISECONDS);
        }
    }

    private boolean open() throws IOException {
        trace.stage("discovery");
        UsbDevice device = manager == null ? null : UsbPort.find(manager);
        if (device == null) {
            trace.stage("no-device");
            retryMs = 1000;
            machine = Machine.NONE;
            requestedId = -1;
            message = getString(R.string.waiting);
            return false;
        }
        machine = Machine.usb(device.getVendorId(), device.getProductId());
        if (!manager.hasPermission(device)) {
            trace.stage("permission-required");
            retryMs = 1000;
            message = machine.label + " USB permission required";
            if (requestedId != device.getDeviceId() && getSystemService(UserManager.class).isUserUnlocked()) {
                requestedId = device.getDeviceId();
                Intent result = new Intent("org.afferfree.USB_RESULT").setPackage(getPackageName());
                manager.requestPermission(device, PendingIntent.getBroadcast(this, 0, result,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            }
            return false;
        }
        requestedId = -1;
        message = "Connecting to " + machine.label + " over USB";
        UsbPort port = UsbPort.open(manager, device, trace);
        switch (machine) {
            case BIKE -> serialBike = new V1Session(port);
            case TREAD -> {
                serialTread = new TreadSession(port);
                trace.stage("identify");
                prism = serialTread.connect();
                trace.event("platform accepted");
            }
            case PLUS -> {
                session = new BikeSession(port);
                trace.stage("identify");
                platform = session.connect();
                trace.event("platform accepted");
                trace.stage("sync-time");
                session.send(Control.SYNC_TIME, null);
            }
            default -> throw new IOException("Unsupported equipment");
        }
        return true;
    }

    private void connected() {
        retryMs = 1000;
        trace.sample();
        boolean first = received < 0;
        received = SystemClock.elapsedRealtime();
        if (first) {
            message = machine.label + " connected";
            main.post(() -> foreground(fresh()));
        }
    }

    private boolean fresh() {
        return !stopped && SystemClock.elapsedRealtime() - received <= AfferFree.MAX_AGE_MS;
    }

    Machine machine() { return machine; }
    V1Status bike() { return fresh() ? bikeData : null; }
    @Override public TreadParcel tread() { return fresh() ? treadData : null; }
    @Override public BikeStatus snapshot() { return fresh() ? last : null; }
    @Override public Titan platform() { return platform; }
    @Override public String message() { return message; }

    private int[] calibration() {
        if (stopped || bike() == null) return null;
        V1Session device = serialBike;
        try {
            return device == null ? null : device.calibration();
        } catch (IOException e) {
            return null;
        }
    }

    @Override public boolean supports(int feature) {
        Prism active = prism;
        return active != null && active.supports(feature);
    }

    @Override public void adjust(Prism.Control command, int tenths) {
        TreadSession direct = serialTread;
        if (stopped || machine != Machine.TREAD || direct == null) {
            throw new IllegalStateException("Tread offline");
        }
        try {
            direct.adjust(command, tenths);
        } catch (IOException e) {
            if (direct == serialTread) received = -1000;
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    @Override public void request(int code) {
        BikeSession active = session;
        if (active == null || snapshot() == null) throw new IllegalStateException("Bike+ offline");
        io.execute(() -> {
            if (stopped || active != session) return;
            trace.stage("diagnostics");
            try {
                switch (code) {
                    case 42 -> binder.diagnosticData(5, active.diagnostics());
                    case 47 -> binder.boardSerial(Diagnostics.boardSerial(active.query(Diagnostics.MAIN_BOARD)));
                    case 49 -> binder.diagnosticData(7, Diagnostics.logPayload(active.query(Diagnostics.LOG)));
                }
            } catch (IOException | IllegalArgumentException e) {
                trace.failure(e, Titan.INTERVAL_MS);
                message = e.getMessage();
                disconnect();
            }
        });
    }

    @Override public void send(Control command, Integer value) {
        BikeSession active = session;
        if (active == null || snapshot() == null) throw new IllegalStateException("Bike+ offline");
        try {
            active.send(command, value);
        } catch (IOException e) {
            if (active == session) received = -1000;
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private void clearReadings() {
        received = -1000;
        api.offline();
        if (!stopped) {
            if (last != null) binder.offline();
            if (bikeData != null) original.error(100);
            if (treadData != null) treadmill.error(22);
            main.post(() -> { if (online) foreground(false); });
        }
        last = null;
        bikeData = null;
        treadData = null;
    }

    private void disconnect() {
        BikeSession titan = session;
        V1Session bike = serialBike;
        TreadSession tread = serialTread;
        session = null;
        serialBike = null;
        serialTread = null;
        platform = null;
        prism = null;
        clearReadings();
        try {
            if (titan != null) titan.close();
            if (bike != null) bike.close();
            if (tread != null) tread.close();
        } catch (IOException ignored) {
            // The single active transport may already be detached.
        }
    }

    @Override public void onDestroy() {
        stopped = true;
        main.removeCallbacks(reportUsb);
        io.execute(() -> {
            disconnect();
            binder.close();
            original.close();
            treadmill.close();
            api.close();
        });
        io.shutdown();
        super.onDestroy();
    }
}
