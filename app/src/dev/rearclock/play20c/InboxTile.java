package dev.rearclock.play20c;

import android.app.Activity;

public final class InboxTile extends ShortcutTile {
    public static final String ACTION = "dev.rearclock.play20c.INBOX";

    public InboxTile() {
        super(HomeActivity.class, ACTION, 2);
    }

    public static void request(Activity activity) {
        requestTile(activity, InboxTile.class, "KOGG inbox", R.drawable.inbox);
    }
}
