package dev.rearclock.play20c;

import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** On-demand snapshots only. A single notification may be dismissed by an explicit tap. */
public final class Alerts extends NotificationListenerService {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Alerts service;
    private static volatile Runnable listener;
    private static final long POPUP_LIFETIME = 120_000L;
    // Never retain a notification, sender, package, or message in the popup state.
    private static final class Popup {
        final long id, expires;
        Popup(long id, long expires) { this.id = id; this.expires = expires; }
    }
    private volatile Popup recent;
    private final Runnable expire = () -> { recent = null; changed(); };
    // A lock, permission change, or service restart invalidates outstanding drafts.
    private static volatile long epoch;
    private static final Runnable DISPATCH = () -> {
        Runnable current = listener;
        if (current != null) current.run();
    };

    private static final class ReplyTarget {
        final PendingIntent intent;
        final RemoteInput input;
        final int index, semantic;
        final String label;

        ReplyTarget(Notification.Action action, RemoteInput input, int index) {
            this.intent = action.actionIntent;
            this.input = input;
            this.index = index;
            this.semantic = action.getSemanticAction();
            this.label = Objects.toString(action.title, "");
        }

        boolean matches(ReplyTarget other) {
            return other != null && index == other.index && semantic == other.semantic
                && label.equals(other.label) && intent.equals(other.intent)
                && input.getResultKey().equals(other.input.getResultKey())
                && Objects.equals(Objects.toString(input.getLabel(), ""), Objects.toString(other.input.getLabel(), ""));
        }
    }

    private static boolean fromPoster(StatusBarNotification sbn, PendingIntent token) {
        return Build.VERSION.SDK_INT >= 31 && token != null
            && sbn.getPackageName().equals(token.getCreatorPackage())
            && Process.myUserHandle().equals(token.getCreatorUserHandle())
            && sbn.getUid() == token.getCreatorUid();
    }

    private static ReplyTarget findReply(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (Build.VERSION.SDK_INT < 31 || n.actions == null) return null;
        ReplyTarget primary = null, fallback = null;
        int alternatives = 0;
        for (int i = 0; i < n.actions.length; i++) {
            Notification.Action act = n.actions[i];
            if (act == null) continue;
            int kind = act.getSemanticAction();
            boolean semantic = kind == Notification.Action.SEMANTIC_ACTION_REPLY;
            // A legacy action must explicitly say Reply on a messaging notification.
            if (!semantic && !(kind == Notification.Action.SEMANTIC_ACTION_NONE
                    && Notification.CATEGORY_MESSAGE.equals(n.category)
                    && "Reply".equalsIgnoreCase(Objects.toString(act.title, "").trim()))) continue;
            PendingIntent pi = act.actionIntent;
            if (!fromPoster(sbn, pi) || pi.isImmutable() || !(pi.isBroadcast() || pi.isService())) continue;
            RemoteInput[] fields = act.getRemoteInputs();
            if (fields == null || fields.length != 1 || fields[0] == null
                    || !fields[0].getAllowFreeFormInput() || fields[0].getResultKey() == null
                    || fields[0].getResultKey().trim().isEmpty()) continue;
            if (semantic) {
                if (primary != null) return null;
                primary = new ReplyTarget(act, fields[0], i);
            } else {
                alternatives++;
                fallback = new ReplyTarget(act, fields[0], i);
            }
        }
        return primary != null ? primary : (alternatives == 1 ? fallback : null);
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static byte[] identity(StatusBarNotification sbn) {
        MessageDigest hash = sha256();
        hash.update(ByteBuffer.allocate(8).putLong(sbn.getPostTime()).array());
        return hash.digest(sbn.getKey().getBytes(StandardCharsets.UTF_8));
    }

    private static long displayId(StatusBarNotification sbn) {
        return ByteBuffer.wrap(identity(sbn)).getLong();
    }

    private static void hashText(MessageDigest hash, CharSequence value) {
        if (value == null) { hash.update((byte) 0); return; }
        byte[] raw = value.toString().getBytes(StandardCharsets.UTF_8);
        hash.update((byte) 1);
        hash.update(ByteBuffer.allocate(4).putInt(raw.length).array());
        hash.update(raw);
    }

    // Compare original text even if a change is beyond the truncated on-screen preview.
    private static byte[] contentFingerprint(Notification n, MessageText last) {
        MessageDigest hash = sha256();
        if (n.extras != null) {
            for (String key : new String[]{Notification.EXTRA_TITLE, Notification.EXTRA_TEXT,
                    Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT,
                    Notification.EXTRA_CONVERSATION_TITLE, Notification.EXTRA_TITLE_BIG,
                    Notification.EXTRA_SUMMARY_TEXT}) {
                hashText(hash, n.extras.getCharSequence(key));
            }
            CharSequence[] lines = n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            hash.update(ByteBuffer.allocate(4).putInt(lines == null ? -1 : lines.length).array());
            if (lines != null) for (CharSequence line : lines) hashText(hash, line);
            if (last != null) {
                hashText(hash, last.sender);
                hashText(hash, last.text);
                hash.update(ByteBuffer.allocate(8).putLong(last.timestamp).array());
            }
        }
        return hash.digest();
    }

    public static final class Item {
        public final String app, title, body;
        final String publisher;
        private final PendingIntent action, originalContent;
        private final ReplyTarget target;
        private final long posted, generation;
        private final String dismissKey;
        private final byte[] identity, fingerprint;
        private boolean used;

        private Item(String app, String title, String body, PendingIntent action,
                     StatusBarNotification sbn, boolean details, MessageText last) {
            this.app = app;
            publisher = sbn.getPackageName();
            this.title = title;
            this.body = body;
            this.action = action;
            posted = sbn.getPostTime();
            generation = epoch;
            dismissKey = details && sbn.isClearable() ? sbn.getKey() : null;
            identity = identity(sbn);
            originalContent = details ? sbn.getNotification().contentIntent : null;
            fingerprint = details ? contentFingerprint(sbn.getNotification(), last) : null;
            target = details && !title.isEmpty() ? findReply(sbn) : null;
        }

        /** UI identity only. A short hash is never used to authorize an action. */
        public long id() { return ByteBuffer.wrap(identity).getLong(); }
        public boolean canOpen() { return action != null && generation == epoch; }
        public boolean canReply() { return target != null && generation == epoch && !used; }
        long postedAt() { return posted; }
        boolean canDismiss() { return dismissKey != null && generation == epoch && !used; }

        /** Keep the same visible card and accessibility focus through unrelated ranking changes. */
        boolean sameCard(Item next) {
            return next != null && !used && generation == next.generation && posted == next.posted
                && Arrays.equals(identity, next.identity) && Arrays.equals(fingerprint, next.fingerprint)
                && publisher.equals(next.publisher) && app.equals(next.app)
                && title.equals(next.title) && body.equals(next.body)
                && Objects.equals(dismissKey, next.dismissKey) && Objects.equals(action, next.action)
                && Objects.equals(originalContent, next.originalContent)
                && (target == null ? next.target == null : target.matches(next.target));
        }

        private Item current(Context context) {
            if (generation != epoch || fingerprint == null || !detailsAllowed(context)) return null;
            for (Item next : items(context)) {
                if (posted != next.posted || !Arrays.equals(identity, next.identity)) continue;
                if (!Arrays.equals(fingerprint, next.fingerprint) || !Objects.equals(action, next.action)
                        || !Objects.equals(originalContent, next.originalContent)
                        || !app.equals(next.app) || !title.equals(next.title) || !body.equals(next.body)
                        || (target == null ? next.target != null : !target.matches(next.target))) return null;
                return generation == epoch && detailsAllowed(context) ? next : null;
            }
            return null;
        }

        public boolean stillCurrent(Context context) {
            try { return !used && current(context) != null; }
            catch (RuntimeException ignored) { return false; }
        }

        /** The visible row's position or short display ID never authorizes cancellation.
         * Re-read the eligible notifications and use only the verified, still-clearable key. */
        synchronized boolean dismiss(Context context) {
            Alerts owner = service;
            if (owner == null || !canDismiss() || Looper.myLooper() != Looper.getMainLooper()) return false;
            try {
                Item verified = current(context);
                if (verified == null || !verified.canDismiss() || !dismissKey.equals(verified.dismissKey)
                        || !enabled(context) || !detailsAllowed(context) || service != owner || !canDismiss()) return false;
                used = true;
                owner.cancelNotification(verified.dismissKey);
                return true;
            } catch (RuntimeException ignored) { return false; }
        }

        /** Explicit Send tap only. Never call this from a speech recognition callback.
         * Success only indicates dispatch to the originating app, not delivery. */
        public synchronized boolean reply(Context context, String exactDraft) {
            if (!canReply() || exactDraft == null || exactDraft.trim().isEmpty()
                    || Looper.myLooper() != Looper.getMainLooper()) return false;
            try {
                Item verified = current(context);
                if (verified == null || !verified.canReply()) return false;
                ReplyTarget live = verified.target;
                Bundle values = new Bundle();
                values.putCharSequence(live.input.getResultKey(), exactDraft);
                Intent fill = new Intent();
                RemoteInput.addResultsToIntent(new RemoteInput[]{live.input}, fill, values);
                RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT);
                if (!canReply() || !enabled(context) || !detailsAllowed(context)) return false;
                used = true;
                live.intent.send(context, 0, fill);
                return true;
            } catch (PendingIntent.CanceledException | RuntimeException ignored) {
                return false;
            }
        }

        /** Call only from a deliberate tap. True means dispatched, not proof of launch. */
        public boolean open(Context context) {
            if (action == null || Build.VERSION.SDK_INT < 31 || !detailsAllowed(context)) return false;
            try {
                if (!action.isActivity() || !stillCurrent(context)) return false;
                Bundle options = null;
                if (Build.VERSION.SDK_INT >= 34) {
                    // Android 16's MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                    // is 4. Its named constant is not in the API 35 compile SDK.
                    int mode = Build.VERSION.SDK_INT >= 36 ? 4
                        : ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED;
                    options = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(mode).toBundle();
                }
                action.send(context, 0, null, null, null, null, options);
                return true;
            } catch (PendingIntent.CanceledException | RuntimeException ignored) {
                return false;
            }
        }
    }

    public static boolean enabled(Context context) {
        try {
            ComponentName me = new ComponentName(context, Alerts.class);
            if (Build.VERSION.SDK_INT >= 27) {
                NotificationManager manager = context.getSystemService(NotificationManager.class);
                return manager != null && manager.isNotificationListenerAccessGranted(me);
            }
            String names = Settings.Secure.getString(context.getContentResolver(),
                "enabled_notification_listeners");
            if (names != null) for (String name : names.split(":")) {
                if (me.equals(ComponentName.unflattenFromString(name))) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    public static boolean connected() { return service != null; }

    public static void setChangeListener(Runnable next) {
        listener = next;
        MAIN.removeCallbacks(DISPATCH);
        if (next != null) MAIN.post(DISPATCH);
    }

    // Keep only an integer for the clock and Home badges. Never cache message text.
    private static volatile int badge = -1;
    private static void changed() {
        badge = -1;
        if (listener == null) return;
        MAIN.removeCallbacks(DISPATCH);
        MAIN.post(DISPATCH);
    }

    static boolean unlocked(Context context) {
        try {
            KeyguardManager lock = context.getSystemService(KeyguardManager.class);
            PowerManager power = context.getSystemService(PowerManager.class);
            return lock != null && power != null && power.isInteractive()
                && !lock.isDeviceLocked() && !lock.isKeyguardLocked();
        } catch (RuntimeException ignored) { return false; }
    }

    static boolean detailsAllowed(Context context) {
        try {
            return unlocked(context)
                && context.getSharedPreferences("appearance", MODE_PRIVATE).getBoolean("details", true);
        } catch (RuntimeException ignored) { return false; }
    }

    private static String clean(CharSequence value, int max) {
        if (value == null) return "";
        String s = value.toString().replaceAll("[\\p{Cc}\\u202a-\\u202e\\u2066-\\u2069]+", " ").trim();
        if (s.codePointCount(0, s.length()) <= max) return s;
        return s.substring(0, s.offsetByCodePoints(0, max - 1)) + "…";
    }

    /** Only constructed inside the unlocked, opted-in preview path. */
    private static final class MessageText {
        final CharSequence sender, text;
        final long timestamp;
        MessageText(CharSequence sender, CharSequence text, long timestamp) {
            this.sender = sender;
            this.text = text;
            this.timestamp = timestamp;
        }
    }

    @SuppressWarnings("deprecation")
    private static MessageText latestMessage(Bundle extras) {
        if (extras == null) return null;
        try {
            Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages == null || messages.length == 0) return null;
            if (Build.VERSION.SDK_INT >= 30) {
                List<Notification.MessagingStyle.Message> parsed =
                        Notification.MessagingStyle.Message.getMessagesFromBundleArray(messages);
                if (!parsed.isEmpty()) {
                    Notification.MessagingStyle.Message last = parsed.get(parsed.size() - 1);
                    return new MessageText(last.getSender(), last.getText(), last.getTimestamp());
                }
            }
            // Older versions and compatibility-library senders use bundled messages.
            Parcelable raw = messages[messages.length - 1];
            if (raw instanceof Bundle) {
                Bundle last = (Bundle) raw;
                CharSequence sender = last.getCharSequence("sender");
                if (sender == null && Build.VERSION.SDK_INT >= 28) {
                    Parcelable person = last.getParcelable("sender_person");
                    if (person instanceof android.app.Person) sender = ((android.app.Person) person).getName();
                }
                return new MessageText(sender, last.getCharSequence("text"), last.getLong("time", 0));
            }
        } catch (RuntimeException ignored) {
            // A malformed message array can still have a usable standard preview.
        }
        return null;
    }

    private static String previewTitle(Bundle extras, MessageText last) {
        String sender = last == null ? "" : clean(last.sender, 72);
        String conversation = clean(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE), 72);
        if (!sender.isEmpty()) {
            if (!conversation.isEmpty() && !conversation.equalsIgnoreCase(sender)) {
                return clean(sender + " · " + conversation, 72);
            }
            return sender;
        }
        String title = clean(extras.getCharSequence(Notification.EXTRA_TITLE), 72);
        if (title.isEmpty()) title = clean(extras.getCharSequence(Notification.EXTRA_TITLE_BIG), 72);
        return title.isEmpty() ? conversation : title;
    }

    private static String previewBody(Bundle extras, MessageText last) {
        String text = last == null ? "" : clean(last.text, 180);
        if (text.isEmpty()) text = clean(extras.getCharSequence(Notification.EXTRA_BIG_TEXT), 180);
        if (text.isEmpty()) {
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) {
                for (int i = lines.length - 1; i >= 0 && text.isEmpty(); i--) text = clean(lines[i], 180);
            }
        }
        if (text.isEmpty()) text = clean(extras.getCharSequence(Notification.EXTRA_TEXT), 180);
        if (text.isEmpty()) text = clean(extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT), 180);
        if (text.isEmpty()) text = clean(extras.getCharSequence(Notification.EXTRA_SUB_TEXT), 180);
        return text;
    }

    private static String appLabel(PackageManager pm, String pkg) {
        try {
            String name = clean(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)), 48);
            if (!name.isEmpty()) return name;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
        // Notification access need not imply package visibility on Android 11+.
        switch (pkg) {
            case "com.whatsapp": return "WhatsApp";
            case "com.whatsapp.w4b": return "WhatsApp Business";
            case "com.google.android.gm": return "Gmail";
            case "com.google.android.apps.messaging": return "Messages";
            case "com.facebook.orca": return "Messenger";
            case "org.telegram.messenger": return "Telegram";
            case "org.thoughtcrime.securesms": return "Signal";
        }
        String[] parts = pkg.split("\\.");
        for (int i = parts.length - 1; i >= 0; i--) {
            String part = parts[i].replace('_', ' ').trim();
            if (part.isEmpty() || (i > 0 && ("android".equals(part) || "app".equals(part)))) continue;
            return clean(part.substring(0, 1).toUpperCase(Locale.ROOT) + part.substring(1), 48);
        }
        return "App";
    }

    private static Ranking eligible(Context context, StatusBarNotification sbn, RankingMap rankings) {
        if (sbn == null || rankings == null || !Process.myUserHandle().equals(sbn.getUser())
                || sbn.isOngoing() || sbn.getPackageName() == null
                || context.getPackageName().equals(sbn.getPackageName())) return null;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & (Notification.FLAG_GROUP_SUMMARY | Notification.FLAG_FOREGROUND_SERVICE)) != 0
                || n.visibility == Notification.VISIBILITY_SECRET) return null;
        Ranking r = new Ranking();
        if (!rankings.getRanking(sbn.getKey(), r) || r.getImportance() == NotificationManager.IMPORTANCE_NONE)
            return null;
        if (Build.VERSION.SDK_INT >= 28 && r.isSuspended()) return null;
        if (Build.VERSION.SDK_INT >= 31 && r.getLockscreenVisibilityOverride() == Notification.VISIBILITY_SECRET)
            return null;
        NotificationChannel channel = r.getChannel();
        return channel != null && channel.getLockscreenVisibility() == Notification.VISIBILITY_SECRET ? null : r;
    }

    /** No app label, message text, or action lookup is needed for the clock badge. */
    public static int count(Context context) {
        Alerts current = service;
        if (current == null) return 0;
        int previous = badge;
        if (previous >= 0) return previous;
        if (!enabled(context)) return 0;
        try {
            StatusBarNotification[] active = current.getActiveNotifications();
            RankingMap rankings = current.getCurrentRanking();
            if (active == null || rankings == null) return 0;
            int total = 0;
            for (StatusBarNotification sbn : active) {
                try {
                    if (eligible(context, sbn, rankings) != null) total++;
                } catch (RuntimeException ignored) { /* Skip a malformed notification. */ }
            }
            if (service != current || !enabled(context)) return 0;
            badge = total;
            return total;
        } catch (RuntimeException ignored) { return 0; }
    }

    private static boolean popupsEnabled(Context context) {
        return context.getSharedPreferences("appearance", MODE_PRIVATE).getBoolean("popups", true);
    }

    @SuppressWarnings("deprecation")
    private static boolean mayInterrupt(Context context, StatusBarNotification sbn, RankingMap rankings) {
        Ranking r = eligible(context, sbn, rankings);
        if (r == null || !r.matchesInterruptionFilter()
                || r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return false;
        int suppressed = NotificationManager.Policy.SUPPRESSED_EFFECT_SCREEN_ON;
        if (Build.VERSION.SDK_INT >= 28) suppressed |= NotificationManager.Policy.SUPPRESSED_EFFECT_PEEK;
        if ((r.getSuppressedVisualEffects() & suppressed) != 0) return false;
        NotificationChannel channel = r.getChannel();
        if (channel != null && ((channel.getImportance() != NotificationManager.IMPORTANCE_UNSPECIFIED
                && channel.getImportance() < NotificationManager.IMPORTANCE_DEFAULT)
                || (channel.getSound() == null && !channel.shouldVibrate()))) return false;

        Notification n = sbn.getNotification();
        // A messaging app may route sound through the summary, while the latest
        // eligible child has the text. This visual card never emits audio.
        // While locked, only check metadata. Never fetch a sender or the message itself.
        Bundle extras = n.extras;
        if (extras == null || extras.containsKey(Notification.EXTRA_REMOTE_INPUT_HISTORY)) return false;
        boolean chat = extras.containsKey(Notification.EXTRA_MESSAGES);
        if (!chat && !Notification.CATEGORY_MESSAGE.equals(n.category)
                && !(Build.VERSION.SDK_INT >= 31 && r.isConversation())) return false;
        if (!chat && !extras.containsKey(Notification.EXTRA_TEXT)
                && !extras.containsKey(Notification.EXTRA_BIG_TEXT)
                && !extras.containsKey(Notification.EXTRA_TEXT_LINES)) return false;
        if (detailsAllowed(context)) {
            MessageText last = latestMessage(extras);
            // MessagingStyle reserves a null sender for the device owner's own replies.
            if (last != null && (last.sender == null || (last.timestamp > 0
                    && System.currentTimeMillis() - last.timestamp >= POPUP_LIFETIME))) return false;
            if (previewBody(extras, last).isEmpty()) return false;
        }
        return true;
    }

    static boolean hasUnseenPopup(long seen) {
        Alerts current = service;
        Popup event = current == null ? null : current.recent;
        return event != null && event.id != seen && SystemClock.elapsedRealtime() < event.expires;
    }

    /** Opaque identity only, never authority to open, reveal, or reply to a message. */
    public static long popupId(Context context) {
        Alerts current = service;
        Popup event = current == null ? null : current.recent;
        if (event == null || SystemClock.elapsedRealtime() >= event.expires) return 0;
        try {
            if (!popupsEnabled(context) || !enabled(context)) return 0;
            StatusBarNotification[] active = current.getActiveNotifications();
            RankingMap rankings = current.getCurrentRanking();
            if (active == null || rankings == null) return 0;
            for (StatusBarNotification sbn : active) {
                if (sbn == null || displayId(sbn) != event.id) continue;
                long age = System.currentTimeMillis() - sbn.getPostTime();
                return age >= 0 && age < POPUP_LIFETIME && mayInterrupt(context, sbn, rankings)
                    && service == current && current.recent == event && popupsEnabled(context)
                    && SystemClock.elapsedRealtime() < event.expires ? event.id : 0;
            }
        } catch (RuntimeException ignored) { }
        return 0;
    }

    private void clearPopup() {
        MAIN.removeCallbacks(expire);
        recent = null;
    }

    private void posted(StatusBarNotification sbn, RankingMap rankings) {
        try {
            if (service != this || sbn == null || !popupsEnabled(this) || !enabled(this)) return;
            long age = System.currentTimeMillis() - sbn.getPostTime();
            if (age < 0 || age >= POPUP_LIFETIME || !mayInterrupt(this, sbn, rankings)) return;
            long id = displayId(sbn);
            if (id == 0 || (recent != null && recent.id == id)) return;
            clearPopup();
            long remaining = POPUP_LIFETIME - age;
            recent = new Popup(id, SystemClock.elapsedRealtime() + remaining);
            MAIN.postDelayed(expire, remaining);
        } catch (RuntimeException ignored) {
            // A malformed notification or ranking must not create an interruption.
        } finally {
            changed();
        }
    }

    /** Newest first. The number of items is the count of eligible active notifications. */
    public static List<Item> items(Context context) {
        Alerts current = service;
        if (current == null || !enabled(context)) return Collections.emptyList();
        List<Item> result = new ArrayList<>();
        try {
            StatusBarNotification[] active = current.getActiveNotifications();
            RankingMap rankings = current.getCurrentRanking();
            if (active == null || rankings == null) return Collections.emptyList();
            boolean details = detailsAllowed(context);
            Map<String, String> labels = new HashMap<>();
            for (StatusBarNotification sbn : active) {
                try {
                    if (eligible(context, sbn, rankings) == null) continue;
                    String pkg = sbn.getPackageName();
                    if (!labels.containsKey(pkg)) labels.put(pkg, appLabel(context.getPackageManager(), pkg));
                    String title = "", body = "";
                    MessageText last = null;
                    PendingIntent action = null;
                    if (details) {
                        Notification n = sbn.getNotification();
                        if (n.extras != null) {
                            last = latestMessage(n.extras);
                            title = previewTitle(n.extras, last);
                            body = previewBody(n.extras, last);
                        }
                        PendingIntent pi = n.contentIntent;
                        if (fromPoster(sbn, pi) && pi.isActivity()) action = pi;
                    }
                    result.add(new Item(labels.get(pkg), title, body, action, sbn, details, last));
                } catch (RuntimeException ignored) { /* Skip a malformed notification. */ }
            }
            result.sort((a, b) -> Long.compare(b.posted, a.posted));
            if (service != current || !enabled(context) || (details && !detailsAllowed(context))) return Collections.emptyList();
            return Collections.unmodifiableList(result);
        } catch (RuntimeException ignored) { return Collections.emptyList(); }
    }

    private final BroadcastReceiver lockEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) epoch++;
            changed();
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener preferences = (p, key) -> {
        if (key == null || "details".equals(key)) epoch++;
        if (key == null || "popups".equals(key)) clearPopup();
        if (key == null || "details".equals(key) || "popups".equals(key)) changed();
    };

    @Override public void onCreate() {
        super.onCreate();
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(lockEvents, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(lockEvents, filter);
        getSharedPreferences("appearance", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(preferences);
    }

    @Override public void onListenerConnected() {
        clearPopup(); epoch++; service = this; changed();
        MAIN.post(() -> { if (service == this) RearLink.reconnect(getApplication()); });
    }
    @Override public void onListenerDisconnected() {
        clearPopup();
        if (service == this) { epoch++; service = null; changed(); }
    }
    @Override public void onNotificationPosted(StatusBarNotification sbn, RankingMap rankings) {
        posted(sbn, rankings);
    }
    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        try { posted(sbn, getCurrentRanking()); }
        catch (RuntimeException ignored) { changed(); }
    }
    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        try {
            if (recent != null && sbn != null && displayId(sbn) == recent.id) clearPopup();
        } catch (RuntimeException ignored) { clearPopup(); }
        changed();
    }
    @Override public void onNotificationRankingUpdate(RankingMap rankings) { changed(); }

    @Override public void onDestroy() {
        clearPopup();
        if (service == this) { epoch++; service = null; changed(); }
        getSharedPreferences("appearance", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(preferences);
        unregisterReceiver(lockEvents);
        super.onDestroy();
    }
}
