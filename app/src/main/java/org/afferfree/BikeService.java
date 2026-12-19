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

import org.afferfree.protocol.BikeSession;
import org.afferfree.protocol.BikeStatus;
import org.afferfree.protocol.Control;
import org.afferfree.protocol.Diagnostics;
import org.afferfree.protocol.Titan;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** A single USB owner shared by the dashboard and external clients, including after boot. */
public final class BikeService extends Service implements BikeBinder.Controller {
    private static final String CHANNEL = "bike";
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean started;
    private boolean online;
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor();
    private final BikeBinder binder = new BikeBinder(this);
    private UsbManager manager;
    private volatile BikeSession session;
    private volatile Titan platform;
    private volatile BikeStatus last;
    private volatile long received;
    private volatile String message = "Looking for Bike+";
    private volatile boolean stopped;
    private int requestedId = -1;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, BikeService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        manager = getSystemService(UsbManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Bike+ connection", NotificationManager.IMPORTANCE_LOW));
        io.execute(this::tick);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!started) {
            started = true;
            foreground(snapshot() != null);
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
                .setContentText(connected ? "Bike+ connected" : getString(R.string.waiting))
                .setContentIntent(dashboard).setOnlyAlertOnce(true).setOngoing(true).build();
        if (Build.VERSION.SDK_INT >= 29) {
            // Android 14+ requires an actual USB grant for connectedDevice. Before the
            // bike enumerates, only our always-available local Binder bridge is running.
            int type = Build.VERSION.SDK_INT >= 34 && !connected
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
            try {
                startForeground(1, status, type);
            } catch (SecurityException e) {
                // A detach can revoke the USB grant between the first poll and this message.
                if (Build.VERSION.SDK_INT < 34 || !connected) throw e;
                foreground(false);
            }
        } else {
            startForeground(1, status);
        }
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    private void tick() {
        if (stopped) return;
        int delay = 1000;
        try {
            if (session == null) open();
            BikeSession active = session;
            if (active != null) {
                BikeStatus status = active.poll();
                if (stopped) return;
                boolean first = last == null;
                received = SystemClock.elapsedRealtime();
                last = status;
                if (first) main.post(() -> foreground(snapshot() != null));
                message = "Bike+ connected";
                binder.publish(status);
                delay = Titan.INTERVAL_MS;
            }
        } catch (IOException | RuntimeException e) {
            disconnect();
            message = e.getMessage() == null ? "Connection lost" : e.getMessage();
        } finally {
            if (!stopped) io.schedule(this::tick, delay, TimeUnit.MILLISECONDS);
        }
    }

    private void open() throws IOException {
        UsbDevice bike = manager == null ? null : UsbPort.find(manager);
        if (bike == null) {
            requestedId = -1;
            message = "Waiting for Bike+ USB";
            return;
        }
        if (!manager.hasPermission(bike)) {
            message = "USB permission required";
            if (requestedId != bike.getDeviceId() && getSystemService(UserManager.class).isUserUnlocked()) {
                requestedId = bike.getDeviceId();
                // Poll hasPermission on the next tick. Never trust broadcast extras.
                Intent result = new Intent("org.afferfree.USB_RESULT").setPackage(getPackageName());
                manager.requestPermission(bike, PendingIntent.getBroadcast(this, 0, result,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            }
            return;
        }
        requestedId = -1;
        session = new BikeSession(new UsbPort(manager, bike));
        platform = session.connect();
        session.send(Control.SYNC_TIME, null);
    }

    @Override public BikeStatus snapshot() {
        BikeStatus sample = last;
        return stopped || SystemClock.elapsedRealtime() - received > 500 ? null : sample;
    }

    @Override public Titan platform() { return platform; }
    @Override public String message() { return message; }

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

    private void disconnect() {
        BikeSession old = session;
        session = null;
        platform = null;
        BikeStatus previous = last;
        last = null;
        if (old != null) {
            try { old.close(); } catch (IOException ignored) { /* already disconnected */ }
        }
        if (!stopped) {
            if (previous != null) binder.offline();
            main.post(() -> { if (online) foreground(false); });
        }
    }

    @Override public void onDestroy() {
        stopped = true;
        io.execute(() -> {
            disconnect();
            binder.close();
        });
        io.shutdown();
        super.onDestroy();
    }
}
