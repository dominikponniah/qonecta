package com.headqlink.link;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.CallLog;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Kontakte, letzte Anrufe und Wählen für das Panel «Telefon». Gelesen wird nur bei Bedarf und nur auf dem Handy: nichts
 * wird gespeichert, gesendet oder ins Protokoll geschrieben.
 */
final class PhoneBook {
    static final class Entry {
        String name = "";
        String number = "";
        /** «Mobil», «Arbeit». */
        String label = "";
        long contact;
        boolean star;
        /** Die Hauptnummer des Kontakts zuerst, dann mobil. */
        int rank;
        /** Nur in der Anrufliste. */
        long atMs;
        boolean missed;
        boolean outgoing;
    }

    enum Dial { OK, NO_PERMISSION, EMERGENCY, FAILED }

    private PhoneBook() {
    }

    static boolean granted(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canRead(Context c) {
        return granted(c, android.Manifest.permission.READ_CONTACTS);
    }

    static List<Entry> contacts(Context c) {
        List<Entry> out = new ArrayList<>();
        if (!canRead(c)) return out;
        String[] cols = {Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL, Phone.STARRED, Phone.IS_SUPER_PRIMARY};
        try (Cursor q = c.getContentResolver().query(Phone.CONTENT_URI, cols, null, null, Phone.DISPLAY_NAME + " COLLATE LOCALIZED")) {
            while (q != null && q.moveToNext()) {
                Entry e = new Entry();
                e.contact = q.getLong(0);
                e.name = text(q.getString(1));
                e.number = text(q.getString(2));
                int type = q.getInt(3);
                CharSequence l = Phone.getTypeLabel(c.getResources(), type, q.getString(4));
                e.label = l == null ? "" : l.toString();
                e.star = q.getInt(5) != 0;
                e.rank = q.getInt(6) != 0 ? 0 : type == Phone.TYPE_MOBILE ? 1 : 2;
                if (!e.name.isEmpty() && !e.number.isEmpty()) out.add(e);
            }
        } catch (RuntimeException e) {
            L.w("Telefon: Kontakte nicht lesbar (" + e.getClass().getSimpleName() + ")");
        }
        return distinct(out);
    }

    static List<Entry> recents(Context c, int max) {
        List<Entry> out = new ArrayList<>();
        if (!granted(c, android.Manifest.permission.READ_CALL_LOG)) return out;
        String[] cols = {CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.NUMBER_PRESENTATION};
        Set<String> seen = new HashSet<>();
        try (Cursor q = c.getContentResolver().query(CallLog.Calls.CONTENT_URI, cols, null, null, CallLog.Calls.DATE + " DESC")) {
            // Höchstens die letzten 100 Einträge: wer nur mit einer Nummer telefoniert, sieht eben nur eine.
            for (int i = 0; q != null && i < 100 && out.size() < max && q.moveToNext(); i++) {
                Entry e = new Entry();
                e.number = text(q.getString(0));
                if (q.getInt(4) != CallLog.Calls.PRESENTATION_ALLOWED || e.number.isEmpty() || !seen.add(tail(e.number))) continue;
                String name = text(q.getString(1));
                e.name = name.isEmpty() ? e.number : name;
                e.missed = q.getInt(2) == CallLog.Calls.MISSED_TYPE;
                e.outgoing = q.getInt(2) == CallLog.Calls.OUTGOING_TYPE;
                e.atMs = q.getLong(3);
                out.add(e);
            }
        } catch (RuntimeException e) {
            L.w("Telefon: Anrufliste nicht lesbar (" + e.getClass().getSimpleName() + ")");
        }
        return out;
    }

    private static String text(String s) {
        return s == null ? "" : s.trim();
    }

    // ------------------------------------------------------------------ rein, am PC geprüft

    /** Die letzten neun Ziffern: «+41 79 …» und «079 …» sind dieselbe Nummer. */
    static String tail(String number) {
        String d = number.replaceAll("[^0-9]", "");
        return d.isEmpty() ? number : d.length() <= 9 ? d.replaceFirst("^0(?=\\d{8})", "") : d.substring(d.length() - 9);
    }

    /** Je Kontakt jede Nummer nur einmal (WhatsApp und andere tragen sie nochmals ein). */
    static List<Entry> distinct(List<Entry> all) {
        Map<String, Entry> out = new LinkedHashMap<>();
        for (Entry e : all) {
            String k = e.contact + "|" + tail(e.number);
            Entry had = out.get(k);
            if (had == null || e.rank < had.rank) out.put(k, e);
        }
        return new ArrayList<>(out.values());
    }

    /** Die Favoriten des Handys, je Kontakt mit seiner besten Nummer. */
    static List<Entry> favorites(List<Entry> all, int max) {
        Map<Long, Entry> best = new LinkedHashMap<>();
        for (Entry e : all) {
            if (!e.star) continue;
            Entry had = best.get(e.contact);
            if (had == null || e.rank < had.rank) best.put(e.contact, e);
        }
        List<Entry> out = new ArrayList<>(best.values());
        return out.size() > max ? out.subList(0, max) : out;
    }

    /** Wörter in Kleinbuchstaben ohne Akzente, in jeder Schrift. */
    static List<String> words(String s) {
        String n = Normalizer.normalize(s == null ? "" : s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace("ß", "ss");
        List<String> out = new ArrayList<>(Arrays.asList(n.replaceAll("[^\\p{L}\\p{N}]+", " ").trim().split(" ")));
        out.remove("");
        return out;
    }

    /**
     * Kontakte zum gesprochenen Namen, die besten zuerst; je Kontakt alle Nummern, die Hauptnummer zuerst. Jedes Wort
     * muss zu einem Wort des Namens passen (ganz, als Anfang oder mit einem falschen Buchstaben). fillers: Wörter, die
     * nur den Wunsch nennen («rufe», «an»), mit | getrennt.
     */
    static List<Entry> find(List<Entry> all, String spoken, String fillers, int max) {
        List<String> want = words(spoken);
        List<String> core = new ArrayList<>(want);
        core.removeAll(words(fillers.replace('|', ' ')));
        if (!core.isEmpty()) want = core;
        if (want.isEmpty()) return new ArrayList<>();
        List<Object[]> hits = new ArrayList<>();
        for (Entry e : all) {
            int s = score(want, words(e.name));
            if (s >= 0) hits.add(new Object[]{s * 10 + e.rank - (e.star ? 5 : 0), e});
        }
        hits.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
        List<Entry> out = new ArrayList<>();
        for (Object[] h : hits) if (out.size() < max) out.add((Entry) h[1]);
        return out;
    }

    /** 0: genau dieser Name; grösser: schlechter; -1: passt nicht. */
    static int score(List<String> want, List<String> name) {
        int sum = 0;
        for (String w : want) {
            int best = -1;
            for (String n : name) {
                int s = n.equals(w) ? 0 : w.length() >= 3 && n.startsWith(w) ? 2 : w.length() >= 4 && close(w, n) ? 3 : -1;
                if (s >= 0 && (best < 0 || s < best)) best = s;
            }
            if (best < 0) return -1;
            sum += best;
        }
        return sum + (name.size() > want.size() ? 1 : 0);
    }

    /** Höchstens ein Buchstabe anders, zu viel oder zu wenig. */
    static boolean close(String a, String b) {
        if (Math.abs(a.length() - b.length()) > 1) return false;
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) i++;
        int x = a.length();
        int y = b.length();
        while (x > i && y > i && a.charAt(x - 1) == b.charAt(y - 1)) {
            x--;
            y--;
        }
        return x - i <= 1 && y - i <= 1;
    }

    /** Eine gesprochene Nummer («079 123 45 67») oder null. */
    static String number(String spoken) {
        String s = spoken == null ? "" : spoken.trim();
        if (!s.matches("[+0-9][0-9 ()/.\\-]*")) return null;
        String d = (s.startsWith("+") ? "+" : "") + s.replaceAll("[^0-9]", "");
        return d.length() >= 3 ? d : null;
    }

    // ------------------------------------------------------------------ wählen

    /** Ruft sofort an: nur nach einer Berührung des Nutzers aufrufen. */
    @SuppressLint("MissingPermission")
    static Dial dial(Context c, String number) {
        if (!granted(c, android.Manifest.permission.CALL_PHONE)) return Dial.NO_PERMISSION;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                TelephonyManager tm = c.getSystemService(TelephonyManager.class);
                // Apps dürfen Notrufe nicht wählen: klar sagen, statt still nichts zu tun.
                if (tm != null && emergency(tm, number)) return Dial.EMERGENCY;
            }
            TelecomManager t = c.getSystemService(TelecomManager.class);
            if (t == null) return Dial.FAILED;
            t.placeCall(Uri.fromParts("tel", number, null), null);
            L.i("Telefon: Anruf gestartet");
            return Dial.OK;
        } catch (RuntimeException e) {
            L.w("Telefon: Anruf nicht gestartet (" + e.getClass().getSimpleName() + ")");
            return Dial.FAILED;
        }
    }

    private static boolean emergency(TelephonyManager tm, String number) {
        try {
            return Build.VERSION.SDK_INT >= 29 && tm.isEmergencyNumber(number);
        } catch (RuntimeException e) {
            return false; // Tablet ohne Telefon oder Dienst gerade weg
        }
    }
}
