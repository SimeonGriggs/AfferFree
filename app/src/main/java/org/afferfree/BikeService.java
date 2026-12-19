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
import android.provider.Settings;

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

/** Exactly one sensor source, shared by the dashboard and per-machine Binder endpoints. */
public final class BikeService extends Service implements BikeBinder.Controller, TreadBinder.Controller,
        StockLink.Sink {
    private static final String CHANNEL = "bike";
    private final Handler main = new Handler(Looper.getMainLooper());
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
    private volatile StockLink link;
    private volatile Titan platform;
    private volatile Prism prism;
    private volatile Machine machine = Machine.NONE;
    private volatile BikeStatus last;
    private volatile V1Status bikeData;
    private volatile TreadParcel treadData;
    private volatile long received = -1000;
    private volatile String message = "Looking for equipment";
    private volatile boolean stopped;
    private int requestedId = -1;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, BikeService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        manager = getSystemService(UsbManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Equipment connection", NotificationManager.IMPORTANCE_LOW));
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
            boolean usb = connected && link == null;
            int type = Build.VERSION.SDK_INT >= 34 && !usb
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
            try {
                startForeground(1, status, type);
            } catch (SecurityException e) {
                if (Build.VERSION.SDK_INT < 34 || !usb) throw e;
                foreground(false);
            }
        } else {
            startForeground(1, status);
        }
    }

    @Override public IBinder onBind(Intent intent) {
        String action = intent.getAction();
        if (IAfferFree.DESCRIPTOR.equals(action)) return api;
        if (action == null || BikeBinder.API.equals(action)) return binder;
        if (V1Binder.API.equals(action)) return original;
        if (TreadBinder.API.equals(action)) return treadmill;
        return null;
    }

    private void tick() {
        if (stopped) return;
        int delay = 1000;
        try {
            if (session == null && serialBike == null && serialTread == null && link == null) open();
            if (session != null) {
                BikeStatus status = session.poll();
                if (stopped) return;
                last = status;
                connected(SystemClock.elapsedRealtime());
                api.plus(status, received);
                binder.publish(status);
                delay = Titan.INTERVAL_MS;
            } else if (serialBike != null) {
                original(new V1Parcel(serialBike.poll()), SystemClock.elapsedRealtime());
                delay = V1.INTERVAL_MS;
            } else if (serialTread != null) {
                treadmill(TreadParcel.direct(serialTread.poll(), System.currentTimeMillis(),
                        prism.supports(Prism.SLEEP_LOCK)), SystemClock.elapsedRealtime());
                delay = Prism.INTERVAL_MS;
            } else if (link != null) {
                long age = SystemClock.elapsedRealtime() - Math.max(link.opened, received);
                if (age > 3000 || installedMachine() != link.machine) {
                    failed("Reconnecting to tablet sensors");
                } else if (age > AfferFree.MAX_AGE_MS && received >= 0) {
                    clearReadings();
                    message = "Waiting for " + machine.label + " readings";
                }
                delay = 250;
            }
        } catch (IOException | RuntimeException e) {
            failed(e.getMessage() == null ? "Connection lost" : e.getMessage());
        } finally {
            if (!stopped) io.schedule(this::tick, delay, TimeUnit.MILLISECONDS);
        }
    }

    private Machine installedMachine() {
        try {
            return Machine.installed(Settings.Global.getString(getContentResolver(), "peloton_platform"));
        } catch (SecurityException unavailable) {
            return Machine.NONE;
        }
    }

    private void open() throws IOException {
        boolean unlocked = getSystemService(UserManager.class).isUserUnlocked();
        Machine installed = installedMachine();
        if (installed != Machine.NONE && StockLink.available(this)) {
            machine = installed;
            message = "Waiting for " + machine.label + " tablet sensors";
            if (unlocked) {
                link = new StockLink(this, io, machine, machine == Machine.BIKE ? original : treadmill, this);
                if (!link.bind()) throw new IOException("Tablet sensor service unavailable");
            }
            return;
        }

        UsbDevice device = manager == null ? null : UsbPort.find(manager);
        if (device == null) {
            machine = Machine.NONE;
            requestedId = -1;
            message = getString(R.string.waiting);
            return;
        }
        machine = Machine.usb(device.getVendorId(), device.getProductId());
        if (!manager.hasPermission(device)) {
            message = machine.label + " USB permission required";
            if (requestedId != device.getDeviceId() && unlocked) {
                requestedId = device.getDeviceId();
                Intent result = new Intent("org.afferfree.USB_RESULT").setPackage(getPackageName());
                manager.requestPermission(device, PendingIntent.getBroadcast(this, 0, result,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            }
            return;
        }
        requestedId = -1;
        switch (machine) {
            case BIKE -> serialBike = new V1Session(new UsbPort(manager, device));
            case TREAD -> {
                serialTread = new TreadSession(new UsbPort(manager, device));
                prism = serialTread.connect();
            }
            case PLUS -> {
                session = new BikeSession(new UsbPort(manager, device));
                platform = session.connect();
                session.send(Control.SYNC_TIME, null);
            }
            default -> throw new IOException("Unsupported equipment");
        }
    }

    private void connected(long time) {
        boolean first = received < 0;
        received = time;
        if (first) {
            message = machine.label + " connected";
            main.post(() -> foreground(fresh()));
        }
    }

    @Override public void original(V1Parcel sample, long time) {
        if (stopped || machine != Machine.BIKE || SystemClock.elapsedRealtime() - time > AfferFree.MAX_AGE_MS) return;
        bikeData = sample.status;
        connected(time);
        api.original(sample.status, link != null, received);
        original.publish(sample::write);
    }

    @Override public void treadmill(TreadParcel sample, long time) {
        if (stopped || machine != Machine.TREAD || SystemClock.elapsedRealtime() - time > AfferFree.MAX_AGE_MS) return;
        treadData = sample;
        connected(time);
        api.treadmill(sample, link != null, link != null || supports(Prism.SLEEP_LOCK), received);
        treadmill.publish(sample::write);
    }

    @Override public void failed(String reason) {
        disconnect();
        message = reason;
    }

    private boolean fresh() {
        return !stopped && SystemClock.elapsedRealtime() - received <= AfferFree.MAX_AGE_MS;
    }

    Machine machine() { return machine; }
    boolean viaTablet() { return link != null; }
    V1Status bike() { return fresh() ? bikeData : null; }
    @Override public TreadParcel tread() { return fresh() ? treadData : null; }
    @Override public BikeStatus snapshot() { return fresh() ? last : null; }
    @Override public Titan platform() { return platform; }
    @Override public String message() { return message; }

    private int[] calibration() {
        if (stopped || bike() == null) return null;
        StockLink active = link;
        if (active != null) return active.calibration();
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
        StockLink active = link;
        TreadSession direct = serialTread;
        if (stopped || machine != Machine.TREAD) throw new IllegalStateException("Tread offline");
        if (active != null) {
            active.adjust(command, tenths);
        } else if (direct != null) {
            try {
                direct.adjust(command, tenths);
            } catch (IOException e) {
                if (direct == serialTread) received = -1000;
                throw new IllegalStateException(e.getMessage(), e);
            }
        } else {
            throw new IllegalStateException("Tread offline");
        }
    }

    @Override public void request(int code) {
        BikeSession active = session;
        if (active == null || snapshot() == null) throw new IllegalStateException("Bike+ offline");
        io.execute(() -> {
            if (stopped || active != session) return;
            try {
                switch (code) {
                    case 42 -> binder.diagnosticData(5, active.diagnostics());
                    case 47 -> binder.boardSerial(Diagnostics.boardSerial(active.query(Diagnostics.MAIN_BOARD)));
                    case 49 -> binder.diagnosticData(7, Diagnostics.logPayload(active.query(Diagnostics.LOG)));
                }
            } catch (IOException | IllegalArgumentException e) {
                disconnect();
                message = e.getMessage();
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
        StockLink previous = link;
        link = null;
        BikeSession titan = session;
        session = null;
        platform = null;
        prism = null;
        clearReadings();
        if (previous != null) previous.close();
        try {
            if (titan != null) titan.close();
            if (serialBike != null) serialBike.close();
            if (serialTread != null) serialTread.close();
        } catch (IOException ignored) {
            // The single active transport may already be detached.
        }
        serialBike = null;
        serialTread = null;
    }

    @Override public void onDestroy() {
        stopped = true;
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
