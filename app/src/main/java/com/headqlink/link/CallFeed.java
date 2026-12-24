package com.headqlink.link;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.telecom.TelecomManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Anrufe aus den Anruf-Benachrichtigungen des Handys (Telefon-App, aber auch Internet-Telefonie): wer anruft und die
 * Tasten zum Annehmen, Ablehnen und Auflegen. Nur wenn der Nutzer «Telefon im Auto» eingeschaltet hat; sonst wird keine
 * Benachrichtigung angesehen. Namen bleiben im Arbeitsspeicher und stehen nie im Protokoll.
 */
final class CallFeed {
    /** Notification.CallStyle: Werte von EXTRA_CALL_TYPE. */
    private static final int TYPE_INCOMING = 1;
    private static final int TYPE_ONGOING = 2;
    private static final int TYPE_SCREENING = 3;
    /** So viele weitere Tasten der Telefon-App (Stumm, Lautsprecher) haben Platz. */
    static final int MAX_EXTRA = 2;

    static final class Extra {
        final String label;
        final PendingIntent intent;

        Extra(String label, PendingIntent intent) {
            this.label = label;
            this.intent = intent;
        }
    }

    static final class Call {
        String key = "";
        String app = "";
        String name = "";
        boolean ringing;
        /** Ohne Anruf-Stil: ob es klingelt, sagt nur der Tonmodus (recheck). */
        boolean legacy;
        /** Beginn des Gesprächs (Wanduhr) oder 0, solange er nicht bekannt ist (es wird gewählt). */
        long sinceMs;
        PendingIntent answer;
        /** Ablehnen, solange es klingelt, sonst Auflegen. */
        PendingIntent end;
        final List<Extra> extras = new ArrayList<>();
    }

    private static final Map<String, Call> CALLS = new LinkedHashMap<>();
    private static volatile Runnable listener;

    private CallFeed() {
    }

    static boolean enabled(Context c) {
        return new Config(c).carPhone();
    }

    static void setListener(Runnable r) {
        listener = r;
    }

    /** Nur wer noch eingetragen ist: eine neue Oberfläche kann die alte schon abgelöst haben. */
    static void removeListener(Runnable r) {
        if (listener == r) listener = null;
    }

    private static boolean ringtone(Context c) {
        AudioManager am = c.getSystemService(AudioManager.class);
        return am != null && am.getMode() == AudioManager.MODE_RINGTONE;
    }

    /** Ältere Telefon-Apps sagen nicht, ob es klingelt: das zeigt der Tonmodus, der etwas später umschaltet. */
    static synchronized void recheck(Context c) {
        for (Call call : CALLS.values()) if (call.legacy) call.ringing = ringtone(c);
    }

    /** Der Anruf, um den es gerade geht: ein klingelnder vor dem laufenden; null ohne Anruf. */
    static synchronized Call current() {
        Call active = null;
        for (Call c : CALLS.values()) {
            if (c.ringing) return c;
            active = c;
        }
        return active;
    }

    static void posted(Context c, StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n == null || !Notification.CATEGORY_CALL.equals(n.category) || !enabled(c)) return;
        Call call = read(n, ringtone(c));
        if (call == null) {
            removed(sbn.getKey());
            return;
        }
        call.key = sbn.getKey();
        call.app = sbn.getPackageName();
        Call before;
        synchronized (CallFeed.class) {
            before = CALLS.put(call.key, call);
        }
        // Weder Name noch Nummer: das Protokoll wird exportiert.
        if (before == null || before.ringing != call.ringing) L.i("Telefon: " + (call.ringing ? "klingelt" : "Anruf läuft"));
        changed();
    }

    static void removed(String key) {
        Call gone;
        synchronized (CallFeed.class) {
            gone = CALLS.remove(key);
        }
        if (gone == null) return;
        L.i("Telefon: Anruf vorbei");
        changed();
    }

    static void clear() {
        boolean had;
        synchronized (CallFeed.class) {
            had = !CALLS.isEmpty();
            CALLS.clear();
        }
        if (had) changed();
    }

    private static void changed() {
        Runnable r = listener;
        if (r != null) r.run();
    }

    /** Liest eine Anruf-Benachrichtigung; null, wenn sie kein laufender oder eingehender Anruf ist. */
    @SuppressLint("InlinedApi")
    @SuppressWarnings("deprecation")
    static Call read(Notification n, boolean ringtone) {
        Bundle x = n.extras;
        if (x == null) return null;
        int type = x.getInt(Notification.EXTRA_CALL_TYPE, 0);
        // Ohne Anruf-Stil (ältere Apps) zählt nur, was die App als laufend festhält.
        if (type == 0 && (n.flags & Notification.FLAG_ONGOING_EVENT) == 0) return null;
        Call c = new Call();
        c.ringing = type == TYPE_INCOMING || type == TYPE_SCREENING || (type == 0 && ringtone);
        c.legacy = type == 0;
        c.name = name(x);
        if (!c.ringing && type != TYPE_SCREENING && x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.when > 0) c.sinceMs = n.when;
        c.answer = intent(x, Notification.EXTRA_ANSWER_INTENT);
        PendingIntent decline = intent(x, Notification.EXTRA_DECLINE_INTENT);
        PendingIntent hangUp = intent(x, Notification.EXTRA_HANG_UP_INTENT);
        c.end = type == TYPE_ONGOING || decline == null ? hangUp : decline;
        if (n.actions != null) {
            for (Notification.Action a : n.actions) {
                if (a == null || a.title == null || a.actionIntent == null || c.extras.size() >= MAX_EXTRA) continue;
                PendingIntent p = a.actionIntent;
                // Der Anruf-Stil führt seine eigenen Tasten hier ein zweites Mal auf.
                if (type == 0 || p.equals(c.answer) || p.equals(decline) || p.equals(hangUp)) continue;
                if (a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) continue;
                c.extras.add(new Extra(a.title.toString(), p));
            }
        }
        return c;
    }

    @SuppressLint("InlinedApi")
    @SuppressWarnings("deprecation")
    private static String name(Bundle x) {
        if (Build.VERSION.SDK_INT >= 31) {
            android.app.Person p = x.getParcelable(Notification.EXTRA_CALL_PERSON);
            if (p != null && p.getName() != null && p.getName().length() > 0) return p.getName().toString();
        }
        CharSequence t = x.getCharSequence(Notification.EXTRA_TITLE);
        return t == null ? "" : t.toString().trim();
    }

    @SuppressWarnings("deprecation")
    private static PendingIntent intent(Bundle x, String key) {
        Object o = x.getParcelable(key);
        return o instanceof PendingIntent ? (PendingIntent) o : null;
    }

    // ------------------------------------------------------------------ Tasten

    /** false: hier nicht möglich, nur am Handy. */
    static boolean answer(Context c, Call call) {
        L.i("Telefon: annehmen");
        return send(c, call.answer) || telecom(c, call, true);
    }

    static boolean end(Context c, Call call) {
        L.i("Telefon: " + (call.ringing ? "ablehnen" : "auflegen"));
        return send(c, call.end) || telecom(c, call, false);
    }

    static boolean send(Context c, PendingIntent p) {
        if (p == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions o = ActivityOptions.makeBasic();
                o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                p.send(c, 0, null, null, null, null, o.toBundle());
            } else {
                p.send();
            }
            return true;
        } catch (PendingIntent.CanceledException | RuntimeException e) {
            L.w("Telefon: Taste der Telefon-App ging nicht (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    /** Reserve für Telefon-Apps ohne Anruf-Stil; Internet-Anrufe anderer Apps kennt das System hier nicht. */
    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private static boolean telecom(Context c, Call call, boolean answer) {
        if (Build.VERSION.SDK_INT < 28) return false;
        if (c.checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return false;
        try {
            TelecomManager t = c.getSystemService(TelecomManager.class);
            if (t == null || !call.app.equals(t.getDefaultDialerPackage())) return false;
            if (!answer) return t.endCall();
            t.acceptRingingCall();
            return true;
        } catch (RuntimeException e) {
            L.w("Telefon: Telecom ging nicht (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    /** «3:07» seit dem Beginn, leer, wenn er nicht bekannt ist. */
    static String duration(Call c, long nowMs) {
        if (c.ringing || c.sinceMs <= 0) return "";
        long s = Math.max(0, (nowMs - c.sinceMs) / 1000);
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** Für Tests und Vorschaubilder. */
    static void setForTest(Call c) {
        synchronized (CallFeed.class) {
            CALLS.clear();
            if (c != null) CALLS.put(c.key, c);
        }
        changed();
    }
}
