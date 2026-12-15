package dev.rearclock.play20c;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/** Shortcuts open a protected activity, with no private state in the system shade. */
abstract class ShortcutTile extends TileService {
    private final Class<? extends Activity> target;
    private final String action;
    private final int requestCode;

    ShortcutTile(Class<? extends Activity> target, String action, int requestCode) {
        this.target = target;
        this.action = action;
        this.requestCode = requestCode;
    }

    @Override public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        // These are momentary actions. Never present them as enabled switches.
        tile.setState(Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        if (isLocked()) unlockAndRun(this::launch);
        else launch();
    }

    @SuppressWarnings("deprecation")
    private void launch() {
        Intent intent = new Intent(this, target).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent launch = PendingIntent.getActivity(this, requestCode, intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            startActivityAndCollapse(launch);
        } else {
            startActivityAndCollapse(intent);
        }
    }

    static void requestTile(Activity activity, Class<? extends ShortcutTile> service,
                            String label, int icon) {
        Context app = activity.getApplicationContext();
        String manual = "Open Quick Settings, tap Edit and look for " + label + ".";
        if (Build.VERSION.SDK_INT >= 33) {
            StatusBarManager bar = activity.getSystemService(StatusBarManager.class);
            if (bar != null) {
                try {
                    bar.requestAddTileService(new ComponentName(activity, service),
                            label, Icon.createWithResource(app, icon),
                            activity.getMainExecutor(), result -> {
                                String message = manual;
                                if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                    message = label + " added to Quick Settings.";
                                } else if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                    message = label + " is already in Quick Settings.";
                                } else if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                                    message = label + " was not added.";
                                }
                                Toast.makeText(app, message, Toast.LENGTH_LONG).show();
                            });
                    return;
                } catch (SecurityException | UnsupportedOperationException ignored) {
                    // Some system builds only allow tiles to be added manually.
                }
            }
        }
        Toast.makeText(app, manual, Toast.LENGTH_LONG).show();
    }
}
