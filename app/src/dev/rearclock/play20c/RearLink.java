package dev.rearclock.play20c;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.app.Presentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.text.format.DateFormat;
import android.view.Display;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

/** One main-thread session for the process. A front activity only hosts controls and review. */
final class RearLink {
    private RearLink() {}
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Application app;
    private static DisplayManager displays;
    private static SharedPreferences prefs;
    private static Presentation session;
    private static RearPanel panel;
    private static int selected;
    private static boolean wanted, listening;
    private static WeakReference<Activity> front = new WeakReference<>(null);
    private static WeakReference<Activity> fallback = new WeakReference<>(null);
    private static Runnable callback;
    private static Alerts.Item target;
    private static WeakReference<Activity> speaker = new WeakReference<>(null);
    private static WeakReference<AlertDialog> review = new WeakReference<>(null);
    private static int requestCode = 0x5a00;
    private static boolean recognizing;

    private static boolean valid(Activity a) {
        return a != null && !a.isFinishing() && !a.isDestroyed();
    }

    private static final Application.ActivityLifecycleCallbacks lifecycle =
        new Application.ActivityLifecycleCallbacks() {
            public void onActivityCreated(Activity a, Bundle b) {}
            public void onActivityStarted(Activity a) {}
            public void onActivityResumed(Activity a) {}
            public void onActivityPaused(Activity a) {
                // Don't retain an Activity method reference after leaving its UI.
                if (front.get() == a) { callback = null; front.clear(); }
                if (speaker.get() == a && !recognizing) cancelReply();
                watch();
            }
            public void onActivityStopped(Activity a) {}
            public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            public void onActivityDestroyed(Activity a) { detach(a); }
        };

    private static void init(Activity host) {
        init(host.getApplication());
    }

    private static void init(Application process) {
        if (app != null) return;
        app = process;
        displays = app.getSystemService(DisplayManager.class);
        prefs = app.getSharedPreferences("appearance", Context.MODE_PRIVATE);
        app.registerActivityLifecycleCallbacks(lifecycle);
    }

    // Android can reclaim the entire launcher between visits to Home. When it
    // rebinds the listener, recover only for the chosen Home and enabled panel.
    private static boolean ownsHome() {
        if (android.os.Build.VERSION.SDK_INT < 29) return false;
        try {
            android.app.role.RoleManager roles = app.getSystemService(android.app.role.RoleManager.class);
            return roles != null && roles.isRoleHeld(android.app.role.RoleManager.ROLE_HOME);
        } catch (RuntimeException ignored) { return false; }
    }

    static void reconnect(Application process) {
        init(process);
        if (active() || wanted || valid(front.get()) || !ownsHome()
                || !prefs.getBoolean("autoPanel",true)) return;
        selected = Math.floorMod(prefs.getInt("startPage",0),RearPanel.PAGE_COUNT);
        wanted = true;
        watch();
        if (awake(app)) resumeWhenVisible();
    }

    private static void watch() {
        boolean required = valid(front.get()) || wanted || session != null || target != null;
        if (required == listening) return;
        listening = required;
        if (required) {
            if (displays != null) displays.registerDisplayListener(displayEvents, main);
            Alerts.setChangeListener(RearLink::alertsChanged);
        } else {
            if (displays != null) displays.unregisterDisplayListener(displayEvents);
            Alerts.setChangeListener(null);
        }
    }

    static void attach(Activity host, Runnable onChanged) {
        init(host);
        if (target != null && speaker.get() != host) cancelReply();
        front = new WeakReference<>(host);
        callback = onChanged;
        watch();
        apply();
        if (wanted && !active()) resumeWhenVisible();
    }

    static void detach(Activity host) {
        if (speaker.get() == host) cancelReply();
        if (front.get() == host) { front.clear(); callback = null; }
        // Only needed if this firmware rejected an application-owned window.
        if (fallback.get() == host) {
            release();
            if (wanted) resumeWhenVisible();
        }
        watch();
    }

    private static void notifyHost() {
        if (callback != null && valid(front.get())) callback.run();
    }

    private static void alertsChanged() {
        if (panel != null) panel.refreshAlerts();
        if (target != null && !target.stillCurrent(app)) cancelReply();
        notifyHost();
    }

    private static final DisplayManager.DisplayListener displayEvents =
        new DisplayManager.DisplayListener() {
            public void onDisplayAdded(int id) {
                if (wanted && !active()) resumeWhenVisible();
                notifyHost();
            }
            public void onDisplayChanged(int id) {
                if (session != null && session.getDisplay().getDisplayId() == id) {
                    if (panel != null) panel.refreshAlerts();
                } else if (wanted && !active() && awake(app)) resumeWhenVisible();
                notifyHost();
            }
            public void onDisplayRemoved(int id) {
                if (session != null && session.getDisplay().getDisplayId() == id) {
                    cancelReply();
                    release();
                }
                notifyHost();
            }
        };

    private static Display find(Context context) {
        try {
            DisplayManager manager = context.getSystemService(DisplayManager.class);
            if (manager == null) return null;
            for (Display d : manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
                if (!d.isValid() || d.getDisplayId() == Display.DEFAULT_DISPLAY
                        || (d.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
                Display.Mode m = d.getMode();
                int w = m.getPhysicalWidth(), h = m.getPhysicalHeight();
                if (Math.min(w,h) == 240 && Math.max(w,h) == 296) return d;
            }
        } catch (RuntimeException ignored) { /* Display disappeared while enumerating. */ }
        return null;
    }

    static boolean available(Context context) { return find(context) != null; }
    static boolean awake(Context context) {
        Display d = find(context);
        return d != null && d.getState() == Display.STATE_ON;
    }
    static boolean active() { return session != null && session.isShowing() && panel != null; }
    static int page() { return panel == null ? selected : panel.page(); }
    static RearPanel cameraPanel() { return active() && panel.page()==RearPanel.CAMERA ? panel : null; }

    static void launchRearCamera(boolean gallery) {
        Activity host=front.get();
        if (app==null || !awake(app) || !RearCameraActivity.unlocked(app)) return;
        RearCameraActivity.open(valid(host)?host:app, gallery);
    }

    private static void style(RearPanel p) {
        int face = prefs.getInt("face", 0), colour = prefs.getInt("colour", 0);
        p.configure(face >= 0 && face < ClockFace.FACES.length ? face : 0,
                colour >= 0 && colour < ClockFace.ACCENTS.length ? colour : 0,
                prefs.getInt("turns", 1) & 3,
                prefs.getBoolean("format", DateFormat.is24HourFormat(app)));
    }

    static void apply() {
        if (app == null) return;
        if (panel != null) style(panel);
        alertsChanged();
    }

    static void toggle(Activity host) {
        if (active()) stop();
        else page(host, selected);
    }

    /** Called by Home on resume. Never replace a running session or undo a user stop. */
    static void restore(Activity host) {
        if (!valid(host)) return;
        init(host);
        if (active() || !prefs.getBoolean("autoPanel", true)) return;
        selected = Math.floorMod(prefs.getInt("startPage",0),RearPanel.PAGE_COUNT);
        wanted = true;
        watch();
        resumeWhenVisible();
    }

    static void sample(Activity host) {
        if (!active()) page(host, 0);
        if (active()) panel.samplePopup();
    }

    static void page(Activity host, int which) {
        if (!valid(host)) return;
        init(host);
        if (!prefs.getBoolean("autoPanel", true)) prefs.edit().putBoolean("autoPanel", true).apply();
        selected = Math.floorMod(which, RearPanel.PAGE_COUNT);
        if (active()) {
            if (panel.page() != selected) panel.setPage(selected);
            else notifyHost();
            return;
        }
        wanted = true;
        start(host, true);
    }

    private static final Runnable restoreTask = () -> {
        Activity a = front.get();
        if (!wanted || active() || !prefs.getBoolean("autoPanel", true)) return;
        if (valid(a)) start(a, false);
        else if (ownsHome() && awake(app)) {
            Display d = find(app);
            if (d != null) show(app, d);
        }
    };

    private static void resumeWhenVisible() {
        main.removeCallbacks(restoreTask);
        // onResume can run before the incoming Activity has a visible window.
        main.postDelayed(restoreTask, 180);
    }

    private static void start(Activity host, boolean explicit) {
        if (session != null) release();
        Display d = find(host);
        if (d == null || !(show(app, d) || show(host, d))) {
            if (explicit) {
                wanted = false;
                note("Rear screen unavailable. Wake it and try again.");
            }
        }
        watch();
        notifyHost();
    }

    private static boolean show(Context owner, Display display) {
        Presentation p = null;
        try {
            p = new Presentation(owner, display, android.R.style.Theme_Material_NoActionBar_Fullscreen);
            RearPanel live = new RearPanel(p.getContext(), false);
            style(live);
            live.setPage(selected);
            live.setReplyListener(RearLink::beginReply);
            live.setCloseListener(RearLink::stop);
            live.setCallback(() -> {
                if (panel == live) { selected = live.page(); notifyHost(); }
            });
            Window w = p.getWindow();
            if (w == null) return false;
            w.setBackgroundDrawableResource(android.R.color.black);
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_SECURE
                    | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
            w.setLayout(-1,-1);
            p.setContentView(live, new ViewGroup.LayoutParams(-1,-1));
            p.setOnDismissListener(dialog -> {
                if (dialog != session) return;
                session = null;
                panel = null;
                fallback.clear();
                // Android may temporarily withdraw a presentation while speech UI
                // owns focus. A fresh attach can restore it on the same page.
                if (!recognizing) cancelReply();
                watch();
                notifyHost();
            });
            p.show();
            session = p;
            panel = live;
            fallback = new WeakReference<>(owner instanceof Activity ? (Activity) owner : null);
            return true;
        } catch (RuntimeException denied) {
            if (p != null) {
                p.setOnDismissListener(null);
                if (p.isShowing()) p.dismiss();
            }
            return false;
        }
    }

    private static void release() {
        Presentation old = session;
        session = null;
        panel = null;
        fallback.clear();
        if (old != null) {
            old.setOnDismissListener(null);
            old.dismiss();
        }
    }

    private static void stop() {
        wanted = false;
        prefs.edit().putBoolean("autoPanel", false).apply();
        main.removeCallbacks(restoreTask);
        cancelReply();
        release();
        watch();
        notifyHost();
    }

    private static void note(String message) { Toast.makeText(app, message, Toast.LENGTH_LONG).show(); }

    private static void cancelReply() {
        target = null;
        recognizing = false;
        speaker.clear();
        AlertDialog d = review.get();
        review.clear();
        if (d != null && d.isShowing()) d.dismiss();
    }

    private static boolean frontReply;
    static void replyFromHome(Alerts.Item item) { beginReply(item,true); }
    private static void beginReply(Alerts.Item item) { beginReply(item,false); }
    private static void beginReply(Alerts.Item item, boolean fromHome) {
        if (target != null || (!fromHome && !active()) || !item.canReply() || !item.stillCurrent(app)) return;
        Activity a = front.get();
        if (!valid(a) || !a.hasWindowFocus()) {
            note("Open KOGG-OS or Mini screen on the front, then tap Reply again.");
            return;
        }
        target = item;
        frontReply = fromHome;
        speaker = new WeakReference<>(a);
        recognizing = true;
        requestCode = 0x5a00 + ((requestCode + 1) & 0xff);
        Intent voice = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your reply. Review it before sending.");
        try { a.startActivityForResult(voice, requestCode); }
        catch (RuntimeException unavailable) { cancelReply(); note("No speech recognizer available."); }
    }

    static boolean onResult(Activity host, int request, int result, Intent data) {
        if (request != requestCode || !recognizing || speaker.get() != host) return false;
        recognizing = false;
        Alerts.Item item = target;
        try {
            ArrayList<String> choices = result == Activity.RESULT_OK && data != null
                ? data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) : null;
            if (item == null || (!frontReply && !wanted) || !valid(host) || choices == null || choices.isEmpty()
                    || choices.get(0) == null || choices.get(0).trim().isEmpty()
                    || !item.canReply() || !item.stillCurrent(host)) {
                cancelReply();
                return true;
            }
            String draft = choices.get(0).trim();
            AlertDialog dialog = new AlertDialog.Builder(host).setTitle("Reply via " + item.app)
                .setMessage(item.title + "\n\n“" + draft + "”")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Send", (d, which) -> {
                    if (target == item && review.get() == d && front.get() == host && valid(host)
                            && item.stillCurrent(host) && item.reply(host, draft)) {
                        note("Reply handed to " + item.app);
                    } else note("Reply unavailable. Check the original message.");
                }).create();
            if (dialog.getWindow() == null) { cancelReply(); return true; }
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            review = new WeakReference<>(dialog);
            dialog.setOnDismissListener(d -> { if (review.get() == d) cancelReply(); });
            dialog.show();
        } catch (RuntimeException unavailable) {
            cancelReply();
            note("Unable to review this reply.");
        }
        return true;
    }
}
