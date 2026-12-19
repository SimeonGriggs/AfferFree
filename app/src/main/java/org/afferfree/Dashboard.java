package org.afferfree;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import org.afferfree.protocol.BikeStatus;
import org.afferfree.protocol.Control;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Dashboard extends Activity implements ServiceConnection {
    private enum Action {
        RESISTANCE("Resistance", Control.RESISTANCE),
        POWER("Target power (W)", Control.POWER),
        POWER_OFF("Stop power auto-follow", Control.POWER_OFF),
        RAMP_UP("Ramp up rate", Control.RAMP_UP),
        RAMP_DOWN("Ramp down rate", Control.RAMP_DOWN),
        LIMIT("Maximum resistance", Control.MAX_RESISTANCE),
        CADENCE("Minimum update RPM", Control.MIN_RPM),
        IMMERSIVE("Immersive resistance (0 off, 1 on)", Control.IMMERSIVE),
        BASELINE("Immersive baseline", Control.BASELINE),
        POSITION("Stepper position", Control.POSITION),
        STALL("Stall threshold", Control.STALL),
        HOME("Home motor", Control.HOME),
        CALIBRATE("Calibrate", Control.CALIBRATE),
        CLEAR("Clear firmware errors", Control.CLEAR_ERRORS),
        CLOCK("Sync clock", Control.SYNC_TIME);

        final String label;
        final Control command;

        Action(String label, Control command) {
            this.label = label;
            this.command = command;
        }
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService writes = Executors.newSingleThreadExecutor();
    private BikeBinder.Controller bike;
    private boolean bound, sending;
    private Action selected;
    private Button command, send;
    private EditText value;
    private TextView range, state, hint, watts, rpm, resistance, details;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.dashboard);
        View screen = findViewById(R.id.screen);
        screen.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        command = findViewById(R.id.command);
        send = findViewById(R.id.send);
        value = findViewById(R.id.value);
        range = findViewById(R.id.range);
        state = findViewById(R.id.state);
        hint = findViewById(R.id.hint);
        watts = findViewById(R.id.watts);
        rpm = findViewById(R.id.rpm);
        resistance = findViewById(R.id.resistance);
        details = findViewById(R.id.details);
        select(saved == null ? Action.RESISTANCE : Action.valueOf(saved.getString("command")));
        command.setOnClickListener(v -> {
            Action[] actions = Action.values();
            String[] labels = new String[actions.length];
            for (int i = 0; i < actions.length; i++) labels[i] = actions[i].label;
            new AlertDialog.Builder(this).setTitle(R.string.select)
                    .setItems(labels, (dialog, i) -> select(actions[i])).show();
        });
        send.setOnClickListener(v -> sendSelected());
    }

    @Override protected void onSaveInstanceState(Bundle saved) {
        saved.putString("command", selected.name());
        super.onSaveInstanceState(saved);
    }

    private void select(Action action) {
        selected = action;
        command.setText(getString(R.string.command_format, action.label));
        value.setText("");
        value.setError(null);
        value.setVisibility(action.command.takesValue() ? View.VISIBLE : View.GONE);
        range.setText(action.command.takesValue()
                ? getString(R.string.range, action.command.min, action.command.max) : getString(R.string.direct));
    }

    private void sendSelected() {
        BikeBinder.Controller controller = bike;
        if (controller == null || sending) return;
        Action action = selected;
        String input = value.getText().toString();
        Integer number;
        try {
            number = input.isEmpty() ? null : Integer.valueOf(input);
            action.command.encode(number);
        } catch (IllegalArgumentException e) {
            value.setError(range.getText());
            return;
        }
        sending = true;
        send.setEnabled(false);
        writes.execute(() -> {
            String result;
            try {
                controller.send(action.command, number);
                result = getString(R.string.sent, action.label);
            } catch (IllegalStateException | IllegalArgumentException e) {
                result = e.getMessage();
            }
            String feedback = result;
            ui.post(() -> {
                sending = false;
                if (!isDestroyed()) Toast.makeText(this, feedback, Toast.LENGTH_SHORT).show();
            });
        });
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render(bike == null ? null : bike.snapshot());
            ui.postDelayed(this, 150);
        }
    };

    private void render(BikeStatus s) {
        boolean live = s != null;
        send.setEnabled(live && !sending);
        send.setAlpha(send.isEnabled() ? 1f : 0.45f);
        state.setText(bike == null ? getString(R.string.waiting) : bike.message());
        state.setTextColor(live ? 0xffc2f861 : 0xffffd08c);
        hint.setText(live ? getString(R.string.online, s.firmware, s.formatV2 ? "V2" : "Legacy")
                : getString(R.string.connection));
        watts.setText(live ? Long.toString(Math.round(s.watts())) : "—");
        rpm.setText(live ? Integer.toString(s.rpm) : "—");
        resistance.setText(live ? Integer.toString(s.resistance) : "—");
        details.setText(live ? getString(R.string.details, s.target, s.position, s.load,
                s.powerMode == 0 ? "Off" : s.setPoint + " W", s.system, s.errors) : getString(R.string.no_data));
    }

    @Override protected void onStart() {
        super.onStart();
        BikeService.start(this);
        bound = bindService(new Intent(this, BikeService.class), this, BIND_AUTO_CREATE);
        refresh.run();
    }

    @Override public void onServiceConnected(ComponentName name, IBinder service) {
        bike = ((BikeBinder) service).bike;
    }

    @Override public void onServiceDisconnected(ComponentName name) { bike = null; }

    @Override protected void onStop() {
        ui.removeCallbacks(refresh);
        if (bound) unbindService(this);
        bike = null;
        super.onStop();
    }

    @Override protected void onDestroy() {
        writes.shutdownNow();
        super.onDestroy();
    }
}
