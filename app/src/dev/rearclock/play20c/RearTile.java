package dev.rearclock.play20c;

import android.app.Activity;

public final class RearTile extends ShortcutTile {
    public static final String ACTION_TOGGLE = "dev.rearclock.play20c.TOGGLE";

    public RearTile() {
        super(MainActivity.class, ACTION_TOGGLE, 0);
    }

    public static void request(Activity activity) {
        requestTile(activity, RearTile.class, "Mini screen", R.drawable.tile);
    }
}
