package dev.rearclock.play20c;

import android.app.Activity;

public final class PanelTile extends ShortcutTile {
    public static final String ACTION = "dev.rearclock.play20c.PANEL";

    public PanelTile() {
        super(HomeActivity.class, ACTION, 1);
    }

    public static void request(Activity activity) {
        requestTile(activity, PanelTile.class, "KOGG controls", R.drawable.controls);
    }
}
