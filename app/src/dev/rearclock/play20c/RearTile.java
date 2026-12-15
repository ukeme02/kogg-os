package dev.rearclock.play20c;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/** A shortcut into the activity that owns the rear display session. */
public final class RearTile extends TileService {
    public static final String ACTION_TOGGLE = "dev.rearclock.play20c.TOGGLE";
    private static final String LABEL = "Mini screen";
    private static final String MANUAL = "Open Quick Settings, tap Edit and look for Mini screen.";

    @Override public void onClick() {
        super.onClick();
        if (isLocked()) {
            unlockAndRun(this::openClock);
        } else {
            openClock();
        }
    }

    @SuppressWarnings("deprecation")
    private void openClock() {
        Intent intent = new Intent(this, MainActivity.class)
                .setAction(ACTION_TOGGLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent launch = PendingIntent.getActivity(this, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            startActivityAndCollapse(launch);
        } else {
            startActivityAndCollapse(intent);
        }
    }

    public static void request(Activity activity) {
        Context app = activity.getApplicationContext();
        if (Build.VERSION.SDK_INT >= 33) {
            StatusBarManager bar = activity.getSystemService(StatusBarManager.class);
            if (bar != null) {
                try {
                    bar.requestAddTileService(new ComponentName(activity, RearTile.class),
                            LABEL, Icon.createWithResource(app, R.drawable.tile),
                            activity.getMainExecutor(), result -> {
                                String message = MANUAL;
                                if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                    message = "Mini screen added to Quick Settings.";
                                } else if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                    message = "Mini screen is already in Quick Settings.";
                                } else if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                                    message = "Mini screen was not added.";
                                }
                                Toast.makeText(app, message, Toast.LENGTH_LONG).show();
                            });
                    return;
                } catch (SecurityException | UnsupportedOperationException ignored) {
                    // Some system builds only allow tiles to be added manually.
                }
            }
        }
        Toast.makeText(app, MANUAL, Toast.LENGTH_LONG).show();
    }
}
