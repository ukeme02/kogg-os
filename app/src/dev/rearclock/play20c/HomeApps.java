package dev.rearclock.play20c;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.LruCache;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Current-user launcher activities. The UI owns this object and its icon cache. */
public final class HomeApps {
    public static final class Entry {
        public final String id, label, pkg;
        public final ComponentName component;
        private final String source;

        private Entry(ActivityInfo info, String label) {
            component = new ComponentName(info.packageName, info.name);
            id = component.flattenToString();
            pkg = info.packageName;
            this.label = label;
            // Updated packages normally get a new APK path, even for icon-only changes.
            source = info.applicationInfo != null ? info.applicationInfo.sourceDir : null;
        }
    }

    private static final class Catalog {
        final List<Entry> all, initial;
        final Map<String, Entry> byId = new LinkedHashMap<>();

        Catalog(List<Entry> entries, List<Entry> choices) {
            all = Collections.unmodifiableList(entries);
            initial = Collections.unmodifiableList(choices);
            for (Entry e : entries) byId.put(e.id, e);
        }

        boolean sameAs(Catalog old) {
            if (all.size() != old.all.size() || initial.size() != old.initial.size()) return false;
            for (int i = 0; i < all.size(); i++) {
                Entry a = all.get(i), b = old.all.get(i);
                if (!a.id.equals(b.id) || !a.label.equals(b.label)
                        || !java.util.Objects.equals(a.source, b.source)) return false;
            }
            for (int i = 0; i < initial.size(); i++) {
                if (!initial.get(i).id.equals(old.initial.get(i).id)) return false;
            }
            return true;
        }
    }

    private final Activity owner;
    private final PackageManager pm;
    private final Runnable onChange;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LruCache<String, Drawable.ConstantState> icons = new LruCache<>(48);
    private Catalog catalog = new Catalog(Collections.emptyList(), Collections.emptyList());
    private Future<?> pending;
    private int generation;
    private boolean active, registered, ready, disposed, dirty;

    public HomeApps(Activity owner, Runnable onChange) {
        this.owner = owner;
        this.pm = owner.getPackageManager();
        this.onChange = onChange;
    }

    public List<Entry> all() { return catalog.all; }
    public Entry find(String id) { return catalog.byId.get(id); }
    public List<Entry> initial() { return catalog.initial; }

    private final Runnable refresh = this::reload;
    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent event) {
            if (!active) return;
            // An update announces a temporary removal before adding the replacement.
            if (Intent.ACTION_PACKAGE_REMOVED.equals(event.getAction())
                    && event.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            dirty = true;
            generation++;
            main.removeCallbacks(refresh);
            main.postDelayed(refresh, 220);
        }
    };

    public void start() {
        if (disposed) return;
        active = true;
        if (!registered) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_PACKAGE_ADDED);
            filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
            filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
            filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
            filter.addDataScheme("package");
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    owner.registerReceiver(packages, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    owner.registerReceiver(packages, filter);
                }
                registered = true;
            } catch (SecurityException ignored) {
                // The on-resume scan still catches installs on restrictive builds.
            }
        }
        main.removeCallbacks(refresh);
        reload();
    }

    public void stop() {
        active = false;
        generation++;
        main.removeCallbacks(refresh);
        if (pending != null) pending.cancel(true);
        pending = null;
        if (registered) {
            owner.unregisterReceiver(packages);
            registered = false;
        }
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        stop();
        worker.shutdownNow();
        icons.evictAll();
    }

    private void reload() {
        if (!active) return;
        int serial = ++generation;
        if (pending != null) pending.cancel(true);
        pending = worker.submit(() -> {
            Catalog next;
            try {
                next = scan();
            } catch (RuntimeException unavailable) {
                // A failed package-manager query must never erase saved favourites.
                main.post(() -> {
                    if (active && serial == generation) {
                        Toast.makeText(owner, "Could not refresh apps. Try again shortly.",
                                Toast.LENGTH_SHORT).show();
                    }
                });
                return;
            }
            if (next == null || Thread.currentThread().isInterrupted()) return;
            main.post(() -> {
                if (!active || serial != generation || owner.isDestroyed()) return;
                pending = null;
                if (ready && !dirty && next.sameAs(catalog)) return;
                icons.evictAll();
                catalog = next;
                ready = true;
                dirty = false;
                onChange.run();
            });
        });
    }

    @SuppressWarnings("deprecation")
    private Catalog scan() {
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<Entry> entries = new ArrayList<>();
        Set<ComponentName> seen = new HashSet<>();
        String ownPackage = owner.getPackageName();
        for (ResolveInfo result : pm.queryIntentActivities(launcher, 0)) {
            if (Thread.currentThread().isInterrupted()) return null;
            ActivityInfo info = result.activityInfo;
            if (info == null || info.packageName == null || info.name == null) continue;
            boolean own = ownPackage.equals(info.packageName);
            if (own && info.name.equals(ownPackage + ".HomeActivity")) continue;
            if (!own && !info.exported) continue;
            if (!seen.add(new ComponentName(info.packageName, info.name))) continue;
            String label = info.packageName;
            if (own && info.name.equals(MainActivity.class.getName())) {
                label = "Mini screen";
            } else {
                try {
                    CharSequence text = result.loadLabel(pm);
                    if (text != null && text.length() > 0) {
                        String clean = text.toString().replace('\n', ' ').replace('\r', ' ').trim();
                        if (!clean.isEmpty()) label = clean;
                    }
                } catch (RuntimeException ignored) {
                    // A missing label from one app should not hide any other app.
                }
            }
            entries.add(new Entry(info, label));
        }
        Collator collator = Collator.getInstance();
        entries.sort((a, b) -> {
            int byLabel = collator.compare(a.label, b.label);
            return byLabel != 0 ? byLabel : a.id.compareTo(b.id);
        });
        return new Catalog(entries, defaults(entries));
    }

    @SuppressWarnings("deprecation")
    private String handler(Intent action) {
        try {
            ResolveInfo result = pm.resolveActivity(action, PackageManager.MATCH_DEFAULT_ONLY);
            if (result != null && result.activityInfo != null
                    && !"android".equals(result.activityInfo.packageName)) {
                return result.activityInfo.packageName;
            }
        } catch (RuntimeException ignored) {
            // No configured role holder. Try installed launcher activities instead.
        }
        return null;
    }

    /** Prefer configured handlers, then known packages, then exact app names. */
    private static Entry choose(List<Entry> apps, Set<String> used, String... candidates) {
        for (String key : candidates) {
            if (key == null) continue;
            for (Entry e : apps) {
                if (used.contains(e.pkg)) continue;
                if (key.equals(e.pkg) || (key.indexOf('.') < 0 && key.equalsIgnoreCase(e.label))) {
                    used.add(e.pkg);
                    return e;
                }
            }
        }
        return null;
    }

    private List<Entry> defaults(List<Entry> apps) {
        Set<String> used = new HashSet<>();
        Entry[] slots = new Entry[12];
        // Reserve the dock before allocating favourites, including on regional builds.
        slots[8] = choose(apps, used, handler(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))),
                "com.google.android.dialer", "com.android.dialer", "Phone", "Dialer");
        slots[9] = choose(apps, used, handler(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))),
                "com.google.android.apps.messaging", "com.android.mms", "Messages", "Messaging");
        slots[10] = choose(apps, used, handler(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://example.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE)),
                "com.android.chrome", "com.hihonor.browser", "com.android.browser",
                "org.mozilla.firefox", "com.microsoft.emmx", "Browser", "Chrome");
        slots[11] = choose(apps, used, handler(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
                "com.hihonor.camera", "com.android.camera2", "com.android.camera",
                "com.google.android.GoogleCamera", "Camera");
        for (Entry e : apps) {
            if (e.component.getClassName().equals(MainActivity.class.getName())
                    && owner.getPackageName().equals(e.pkg)) {
                slots[0] = e;
                used.add(e.pkg);
                break;
            }
        }
        slots[1] = choose(apps, used, "com.android.settings", "Settings");
        slots[2] = choose(apps, used, "com.google.android.apps.photos", "com.google.android.apps.photosgo",
                "com.hihonor.photos", "com.android.gallery3d", "Gallery", "Photos");
        slots[3] = choose(apps, used, "com.android.vending", "Play Store", "Google Play Store");
        slots[4] = choose(apps, used, "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger",
                "com.facebook.orca", "org.thoughtcrime.securesms", "WhatsApp", "Messenger");
        slots[5] = choose(apps, used, "com.google.android.apps.maps", "com.google.android.apps.mapslite",
                "com.waze", "Maps");
        slots[6] = choose(apps, used, "com.spotify.music", "com.google.android.apps.youtube.music",
                "com.hihonor.music", "com.android.music", "Music", "YouTube Music", "Boomplay");
        slots[7] = choose(apps, used, "com.google.android.youtube", "com.google.android.gm",
                "com.google.android.calendar", "YouTube", "Gmail", "Calendar");

        // Fill dock gaps first, then spare favourites. Never duplicate a package.
        for (int i = 0; i < slots.length; i++) {
            int slot = (i + 8) % slots.length;
            if (slots[slot] != null) continue;
            for (Entry app : apps) {
                if (used.add(app.pkg)) {
                    slots[slot] = app;
                    break;
                }
            }
        }
        List<Entry> result = new ArrayList<>();
        for (Entry slot : slots) if (slot != null) result.add(slot);
        return result;
    }

    /** Return an independent drawable so grid cells never share mutable bounds. */
    public Drawable icon(Entry e) {
        if (e == null) return pm.getDefaultActivityIcon();
        try {
            Drawable.ConstantState cached = icons.get(e.id);
            if (cached != null) return cached.newDrawable().mutate();
            Drawable image = pm.getActivityIcon(e.component);
            if (image != null) {
                Drawable.ConstantState state = image.getConstantState();
                if (state != null) icons.put(e.id, state);
                return image.mutate();
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            icons.remove(e.id);
        }
        return pm.getDefaultActivityIcon();
    }

    public void launch(Entry e) {
        if (e == null || disposed) return;
        try {
            owner.startActivity(Intent.makeMainActivity(e.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (RuntimeException gone) {
            Toast.makeText(owner, "This app could not be opened.", Toast.LENGTH_SHORT).show();
            reload();
        }
    }

    public void info(Entry e) {
        if (e == null || disposed) return;
        try {
            owner.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", e.pkg, null)));
        } catch (RuntimeException unavailable) {
            Toast.makeText(owner, "App settings are unavailable.", Toast.LENGTH_SHORT).show();
        }
    }
}
