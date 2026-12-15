package dev.rearclock.play20c;

import android.app.Application;
import android.content.SharedPreferences;
import android.graphics.Typeface;

/** One family for both screens, with a separate optional clock override. */
public final class KoggType extends Application {
    static final String[] names = {"Nunito Sans Expanded", "Nunito Sans", "Android Sans", "Serif", "Mono"};
    private static final Typeface[][] families = new Typeface[names.length][3];
    private static KoggType instance;
    private static int current;
    private SharedPreferences prefs;

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = getSharedPreferences("appearance", MODE_PRIVATE);
        current = prefs.getInt("uiFamily", 0);
        if (current < 0 || current >= names.length) current = 0;
    }
    static int choice() { return current; }
    static void choose(int family) {
        if (family < 0 || family >= names.length || family == current) return;
        current = family;
        instance.prefs.edit().putInt("uiFamily", family).apply();
    }
    static Typeface ui(boolean strong) { return face(current, strong ? 1 : 0); }
    static Typeface display() { return face(current, 2); }
    static Typeface sample(int family) { return face(family, 1); }
    private static Typeface face(int family, int role) {
        Typeface cached = families[family][role];
        if (cached != null) return cached;
        if (family < 2) {
            int weight = role == 1 ? 700 : role == 2 ? 350 : 500;
            int width = family == 0 ? 125 : 100;
            try {
                cached = new Typeface.Builder(instance.getAssets(), "nunito_sans.ttf")
                        .setFontVariationSettings("'wdth' " + width + ", 'wght' " + weight + ", 'opsz' 12")
                        .setWeight(weight).setItalic(false).build();
            } catch (RuntimeException unavailable) { /* keep the launcher usable if an asset is absent */ }
        }
        if (cached == null) {
            String name = family == 3 ? "serif" : family == 4 ? "monospace" :
                    role == 2 ? "sans-serif-light" : "sans-serif";
            cached = Typeface.create(name, role == 1 ? Typeface.BOLD : Typeface.NORMAL);
        }
        families[family][role] = cached;
        return cached;
    }
}
