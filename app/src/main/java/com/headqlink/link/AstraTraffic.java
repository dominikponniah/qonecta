package com.headqlink.link;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Verkehrsmeldungen der Schweiz (ASTRA, Verkehrsdatenplattform über opentransportdata.swiss, DATEX II 2.2) auf der Route.
 * Die Meldungen tragen keine Koordinaten, sondern Ortscodes (TMC/Alert-C); die Ortstabelle dazu lädt das Handy selbst,
 * denn Rohdaten dürfen nicht weitergegeben werden. Anzeige und Warnung laufen über DgtTraffic, wie bei den spanischen.
 * <p>
 * Braucht einen eigenen Schlüssel des Nutzers; er liegt verschlüsselt auf dem Handy, ausserhalb der Sicherungen, und
 * kommt nie ins Protokoll. Ohne Schlüssel wird nichts geladen.
 */
final class AstraTraffic {
    static final String KEYS_URL = "https://api-manager.opentransportdata.swiss/";
    private static final String URL_PULL = "https://api.opentransportdata.swiss/TDP/Soap_Datex2/TrafficSituations/Pull";
    private static final String SOAP_ACTION = "http://opentransportdata.swiss/TDP/Soap_Datex2/Pull/v1/pullTrafficMessages";
    private static final String DATA_HOST = "https://data.opentransportdata.swiss";
    private static final String TABLE_PAGE = DATA_HOST + "/en/dataset/rds-tmc";
    /** Ausgabe 7.6 (2026), falls die Seite keine neuere nennt. */
    private static final String TABLE_ZIP = DATA_HOST + "/dataset/70c603be-92c8-4581-bab7-d97ab06bb490/resource/"
            + "92268dac-e915-48e6-9b4e-8b7ca61192b6/download/tmc_location_codes_v7-6.zip";

    static final long REFRESH_MS = 4 * 60_000L;
    private static final long RETRY_MS = 60_000L;
    /** Nach einem abgelehnten Schlüssel oder erreichtem Limit seltener fragen. */
    private static final long REFUSED_MS = 30 * 60_000L;
    /** Das ASTRA empfiehlt: höchstens fünf Minuten zurück fragen, sonst alles neu laden. */
    static final long DELTA_MAX_MS = 5 * 60_000L;
    private static final long FULL_EVERY_MS = 24 * 3600_000L;
    /** Ältere Meldungen gelten nicht mehr als aktuell. */
    static final long STALE_MS = 30 * 60_000L;
    private static final long TABLE_MS = 90L * 24 * 3600_000L;
    /** So nah liegt ein Ortspunkt an der Route (auf Zürich–Bern lagen 38 von 39 unter 11 m, einer bei 136 m). */
    static final double ON_ROUTE_M = 150;
    private static final int MAX_HOPS = 150;

    private static final String F_KEY = "astra-key.bin";
    private static final String F_TABLE = "astra-tmc.tsv";
    private static final String ALIAS = "hql_astra_key";

    enum State { NO_KEY, WAITING, OK, BAD_KEY, LIMIT, OFFLINE }

    /** Ein Ort der TMC-Tabelle und seine Nachbarn auf derselben Strasse (0: keiner). */
    static final class Point {
        int code;
        double lat;
        double lon;
        int neg;
        int pos;
        String road = "";
        String name = "";
    }

    /** Ein Zeitraum in Millisekunden; offen: MIN_VALUE oder MAX_VALUE. */
    static final class Period {
        long from = Long.MIN_VALUE;
        long to = Long.MAX_VALUE;
    }

    /** Eine Meldung; mehrere Teile (Stau, Ursache, Sperrung) sind zusammengefasst. */
    static final class Situation {
        String id = "";
        final Set<String> details = new HashSet<>();
        /** Anfang (secondary) und Ende (primary) in Fahrtrichtung, als Ortscodes. */
        int primary;
        int secondary;
        /** 1 in Richtung der Tabelle, -1 dagegen, 0 beide. */
        int direction;
        boolean cancelled;
        final Period overall = new Period();
        final List<Period> periods = new ArrayList<>();

        /**
         * Gilt die Meldung jetzt? Einzelne Zeiträume (Nachtbaustellen) zählen nur, solange noch einer bevorsteht: bei Staus
         * ist ihr Ende bloss geschätzt, und die Meldung bleibt bis zum Widerruf gültig.
         */
        boolean active(long now) {
            if (cancelled || now < overall.from || now > overall.to) return false;
            boolean later = false;
            for (Period p : periods) {
                if (now >= p.from && now <= p.to) return true;
                if (p.from > now) later = true;
            }
            return !later;
        }
    }

    private AstraTraffic() {
    }

    // ------------------------------------------------------------------ Schlüssel

    static boolean supported() {
        return Build.VERSION.SDK_INT >= 26;
    }

    private static File keyFile(Context c) {
        return new File(c.getNoBackupFilesDir(), F_KEY);
    }

    static boolean hasKey(Context c) {
        return supported() && keyFile(c).isFile();
    }

    /** Speichert den Schlüssel verschlüsselt; leer löscht ihn und die geladenen Meldungen. */
    static boolean saveKey(Context c, String key) {
        String k = key == null ? "" : key.trim();
        File f = keyFile(c);
        try {
            if (k.isEmpty()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                new CarCloudStore.KeystoreBox(ALIAS).destroy();
            } else {
                Files.write(f.toPath(), new CarCloudStore.KeystoreBox(ALIAS).seal(k.getBytes(StandardCharsets.UTF_8)));
            }
        } catch (Exception e) {
            L.w("ASTRA-Verkehr: Schlüssel nicht gespeichert (" + e.getClass().getSimpleName() + ")");
            return false;
        }
        generation++;
        known = null;
        situations = Collections.emptyList();
        loadedAtMs = fullAtMs = nextTryMs = 0;
        state = k.isEmpty() ? State.NO_KEY : State.WAITING;
        version++;
        L.i("ASTRA-Verkehr: Schlüssel " + (k.isEmpty() ? "gelöscht" : "gespeichert"));
        return true;
    }

    private static String key(Context c) throws Exception {
        return new String(new CarCloudStore.KeystoreBox(ALIAS).open(Files.readAllBytes(keyFile(c).toPath())), StandardCharsets.UTF_8);
    }

    /** Als HTTP-Kopf brauchbar: lang genug und ohne Leerzeichen oder Umbrüche. */
    static boolean looksLikeKey(String k) {
        return k != null && k.trim().matches("[\\x21-\\x7E]{20,}");
    }

    // ------------------------------------------------------------------ Ortstabelle

    /** Liest die Punkte aus dem ZIP des ASTRA (Dateien *.DAT, Spalten mit Semikolon, Reihenfolge im ZIP beliebig). */
    static Map<Integer, Point> readZip(InputStream in) throws IOException {
        List<String[]> points = new ArrayList<>();
        Map<String, String> names = new HashMap<>();
        Map<String, String[]> offsets = new HashMap<>();
        Map<String, String> roads = new HashMap<>();
        ZipInputStream zip = new ZipInputStream(in);
        for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
            String n = e.getName().substring(e.getName().lastIndexOf('/') + 1).toUpperCase(Locale.ROOT);
            if (!n.equals("POINTS.DAT") && !n.equals("NAMES.DAT") && !n.equals("POFFSETS.DAT") && !n.equals("SEGMENTS.DAT")
                    && !n.equals("ROADS.DAT")) continue;
            BufferedReader r = new BufferedReader(new InputStreamReader(zip, StandardCharsets.UTF_8));
            Map<String, Integer> col = new HashMap<>();
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                String[] f = line.split(";", -1);
                if (col.isEmpty()) {
                    for (int i = 0; i < f.length; i++) col.put(f[i].replace("\uFEFF", "").trim(), i);
                    continue;
                }
                switch (n) {
                    case "POINTS.DAT":
                        points.add(new String[]{at(f, col, "LCD"), at(f, col, "XCOORD"), at(f, col, "YCOORD"), at(f, col, "N1ID"),
                                at(f, col, "RNID"), at(f, col, "SEG_LCD"), at(f, col, "ROA_LCD")});
                        break;
                    case "NAMES.DAT":
                        names.put(at(f, col, "NID"), at(f, col, "NAME"));
                        break;
                    case "POFFSETS.DAT":
                        offsets.put(at(f, col, "LCD"), new String[]{at(f, col, "NEG_OFF_LCD"), at(f, col, "POS_OFF_LCD")});
                        break;
                    default:
                        roads.put(at(f, col, "LCD"), at(f, col, "ROADNUMBER"));
                        break;
                }
            }
        }
        Map<Integer, Point> out = new HashMap<>();
        for (String[] f : points) {
            Point p = new Point();
            p.code = integer(f[0]);
            p.lon = integer(f[1]) / 1e5;
            p.lat = integer(f[2]) / 1e5;
            if (p.code == 0 || p.lat == 0 || p.lon == 0) continue;
            p.name = or(names.get(f[3]), or(names.get(f[4]), ""));
            p.road = or(roads.get(f[5]), or(roads.get(f[6]), ""));
            String[] o = offsets.get(f[0]);
            if (o != null) {
                p.neg = integer(o[0]);
                p.pos = integer(o[1]);
            }
            out.put(p.code, p);
        }
        return out;
    }

    private static String at(String[] f, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        return i == null || i >= f.length ? "" : f[i].trim();
    }

    private static String or(String a, String b) {
        return a == null || a.isEmpty() ? b : a;
    }

    private static int integer(String s) {
        try {
            return Integer.parseInt(s.startsWith("+") ? s.substring(1) : s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Die kleine Fassung für das Handy: eine Zeile je Punkt. */
    static String pack(Collection<Point> all) {
        StringBuilder b = new StringBuilder();
        for (Point p : all) {
            b.append(p.code).append('\t').append(p.lat).append('\t').append(p.lon).append('\t').append(p.neg).append('\t').append(p.pos)
                    .append('\t').append(p.road.replace('\t', ' ')).append('\t').append(p.name.replace('\t', ' ')).append('\n');
        }
        return b.toString();
    }

    static Map<Integer, Point> unpack(String text) {
        Map<Integer, Point> out = new HashMap<>();
        for (String line : text.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length < 7) continue;
            Point p = new Point();
            p.code = integer(f[0]);
            p.lat = Double.parseDouble(f[1]);
            p.lon = Double.parseDouble(f[2]);
            p.neg = integer(f[3]);
            p.pos = integer(f[4]);
            p.road = f[5];
            p.name = f[6];
            out.put(p.code, p);
        }
        return out;
    }

    private static final Pattern TABLE_LINK = Pattern.compile("https://data\\.opentransportdata\\.swiss/dataset/[^\"'\\s]+/tmc_location_codes_v(\\d+)-(\\d+)\\.zip");

    /** Der Link auf die neuste Tabelle in der Seite des ASTRA, oder null. */
    static String newestTable(String html) {
        Matcher m = TABLE_LINK.matcher(html);
        String best = null;
        int v = -1;
        while (m.find()) {
            int x = integer(m.group(1)) * 1000 + integer(m.group(2));
            if (x > v) {
                v = x;
                best = m.group();
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ Meldungen

    /** Liest die SOAP-Antwort: je situation eine Meldung, widerrufene eingeschlossen (sie löschen die frühere). */
    static List<Situation> parse(InputStream in) throws Exception {
        XmlPullParser xp = XmlPullParserFactory.newInstance().newPullParser();
        xp.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        xp.setInput(in, null);
        List<Situation> out = new ArrayList<>();
        Situation cur = null;
        Situation rec = null;
        Period period = null;
        boolean live = false;
        boolean inSecondary = false;
        boolean freeText = false;
        String text = "";
        for (int ev = xp.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = xp.next()) {
            if (ev == XmlPullParser.TEXT) {
                text = xp.getText();
                continue;
            }
            if (ev != XmlPullParser.START_TAG && ev != XmlPullParser.END_TAG) continue;
            String n = local(xp.getName());
            if (ev == XmlPullParser.START_TAG) {
                text = "";
                switch (n) {
                    case "situation":
                        cur = new Situation();
                        cur.id = or(xp.getAttributeValue(null, "id"), "");
                        live = false;
                        break;
                    case "situationRecord":
                        rec = new Situation();
                        String t = local(or(xp.getAttributeValue(null, "xsi:type"), ""));
                        // AbnormalTraffic allein sagt noch nicht «Stau»; das steht in abnormalTrafficType.
                        if (!t.isEmpty() && !t.equals("AbnormalTraffic")) rec.details.add(Character.toLowerCase(t.charAt(0)) + t.substring(1));
                        break;
                    case "validPeriod":
                        period = new Period();
                        break;
                    case "value":
                        // Mit Sprache ist es ein Text für Menschen, ohne ein Wert einer Erweiterung («danger»).
                        freeText = xp.getAttributeValue(null, "lang") != null;
                        break;
                    case "alertCMethod4SecondaryPointLocation":
                    case "alertCMethod2SecondaryPointLocation":
                        inSecondary = true;
                        break;
                    default:
                        break;
                }
                continue;
            }
            String t = text == null ? "" : text.trim();
            text = "";
            if (cur == null) continue;
            if (n.equals("situation")) {
                cur.cancelled = !live;
                if (!cur.id.isEmpty() && (cur.cancelled || cur.primary != 0)) out.add(cur);
                cur = null;
                continue;
            }
            if (rec == null) continue;
            switch (n) {
                case "situationRecord":
                    if (!rec.cancelled) {
                        live = true;
                        cur.details.addAll(rec.details);
                        if (cur.primary == 0 && rec.primary != 0) {
                            // Ort und Gültigkeit vom ersten Teil: er trägt die Sachlage.
                            cur.primary = rec.primary;
                            cur.secondary = rec.secondary;
                            cur.direction = rec.direction;
                            cur.overall.from = rec.overall.from;
                            cur.overall.to = rec.overall.to;
                            cur.periods.addAll(rec.periods);
                        }
                    }
                    rec = null;
                    break;
                case "cancel":
                    if (t.equals("true")) rec.cancelled = true;
                    break;
                case "validityStatus":
                    if (t.equals("suspended") || t.equals("inactive")) rec.cancelled = true;
                    break;
                case "overallStartTime":
                    rec.overall.from = time(t, Long.MIN_VALUE);
                    break;
                case "overallEndTime":
                    rec.overall.to = time(t, Long.MAX_VALUE);
                    break;
                case "startOfPeriod":
                    if (period != null) period.from = time(t, Long.MIN_VALUE);
                    break;
                case "endOfPeriod":
                    if (period != null) period.to = time(t, Long.MAX_VALUE);
                    break;
                case "validPeriod":
                    if (period != null) rec.periods.add(period);
                    period = null;
                    break;
                case "alertCDirectionCoded":
                    rec.direction = t.equals("positive") ? 1 : t.equals("negative") ? -1 : 0;
                    break;
                case "specificLocation":
                    if (inSecondary) {
                        if (rec.secondary == 0) rec.secondary = integer(t);
                    } else if (rec.primary == 0) rec.primary = integer(t);
                    break;
                case "alertCMethod4SecondaryPointLocation":
                case "alertCMethod2SecondaryPointLocation":
                    inSecondary = false;
                    break;
                case "value":
                    if (!freeText && t.matches("[a-zA-Z]{3,60}")) rec.details.add(t);
                    break;
                default:
                    if (n.endsWith("Type") && !n.equals("commentType") && !n.equals("vehicleType") && !t.isEmpty() && !t.equals("other")) {
                        rec.details.add(t);
                    }
                    break;
            }
        }
        return out;
    }

    private static String local(String n) {
        return n.substring(n.indexOf(':') + 1);
    }

    private static final Pattern TIME = Pattern.compile("(\\d{4})-(\\d\\d)-(\\d\\d)T(\\d\\d):(\\d\\d):(\\d\\d)(?:\\.\\d+)?(Z|[+-]\\d\\d:?\\d\\d)?");

    /** ISO-Zeit in Millisekunden; ohne Zeitzone gilt Schweizer Zeit. */
    static long time(String s, long otherwise) {
        Matcher m = TIME.matcher(s);
        if (!m.matches()) return otherwise;
        String z = m.group(7);
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone(z == null ? "Europe/Zurich" : z.equals("Z") ? "GMT" : "GMT" + z), Locale.ROOT);
        c.clear();
        c.set(integer(m.group(1)), integer(m.group(2)) - 1, integer(m.group(3)), integer(m.group(4)), integer(m.group(5)), integer(m.group(6)));
        return c.getTimeInMillis();
    }

    /** Wie bei den spanischen Meldungen; dazu Gefahr, Stau als Ursache und Baustellen, bevor «Fahrstreifen gesperrt» gewinnt. */
    static DgtTraffic.Kind kind(Set<String> d) {
        DgtTraffic.Incident i = new DgtTraffic.Incident();
        i.kind = DgtTraffic.kind(d);
        if (i.serious()) return i.kind;
        if (d.contains("danger") || d.contains("peopleOnRoadway") || d.contains("generalObstruction") || d.contains("animalPresenceObstruction")) {
            return DgtTraffic.Kind.HAZARD;
        }
        if (d.contains("congestion")) return DgtTraffic.Kind.CONGESTION;
        if (d.contains("maintenanceWorks") || d.contains("constructionWorks")) return DgtTraffic.Kind.ROADWORKS;
        return i.kind;
    }

    /** Neue Fassungen ersetzen alte, widerrufene fallen weg. */
    static Map<String, Situation> merge(Map<String, Situation> known, List<Situation> news) {
        Map<String, Situation> out = known == null ? new HashMap<>() : new HashMap<>(known);
        for (Situation s : news) {
            if (s.cancelled) out.remove(s.id);
            else out.put(s.id, s);
        }
        return out;
    }

    // ------------------------------------------------------------------ auf der Route

    /** Die Orte einer Meldung in Fahrtrichtung, vom Anfang (secondary) zum Ende (primary); leer, wenn unbekannt. */
    static List<Point> chain(Situation s, Map<Integer, Point> table) {
        List<Point> out = new ArrayList<>();
        Point end = table.get(s.primary);
        if (end == null) return out;
        Point start = s.secondary == 0 ? end : table.get(s.secondary);
        if (start == null || start == end) {
            out.add(end);
            return out;
        }
        for (int dir = 1; dir >= -1; dir -= 2) {
            out.clear();
            Point p = start;
            for (int i = 0; p != null && i < MAX_HOPS; i++) {
                out.add(p);
                if (p == end) return out;
                p = table.get(dir > 0 ? p.pos : p.neg);
            }
        }
        out.clear();
        out.add(start);
        out.add(end);
        return out;
    }

    /**
     * Die Meldungen auf der Route. Ein einzelner naher Punkt genügt nicht, denn an Verzweigungen kreuzen sich Autobahnen:
     * zwei Nachbarpunkte müssen auf der Route liegen, und zwar in der gemeldeten Fahrtrichtung.
     */
    static List<DgtTraffic.OnRoute> onRoute(Collection<Situation> all, Map<Integer, Point> table, double[] lat, double[] lon, double[] km,
                                            int n, long now) {
        List<DgtTraffic.OnRoute> out = new ArrayList<>();
        if (all == null || table == null || n < 2) return out;
        Map<Integer, Double> seen = new HashMap<>();
        for (Situation s : all) {
            if (!s.active(now)) continue;
            List<Point> ev = chain(s, table);
            if (ev.isEmpty()) continue;
            Point first = ev.get(0);
            Point last = ev.get(ev.size() - 1);
            boolean single = ev.size() == 1;
            boolean both = s.direction == 0;
            if (single) {
                Point before = table.get(s.direction < 0 ? first.pos : first.neg);
                Point after = table.get(s.direction < 0 ? first.neg : first.pos);
                if (before != null) ev.add(0, before);
                if (after != null) ev.add(after);
            } else if (!both) {
                // Widersprechen sich Richtung und Reihenfolge, gilt die Meldung für beide Seiten: lieber eine zu viel.
                boolean forward = first.pos == ev.get(1).code;
                boolean backward = first.neg == ev.get(1).code;
                if (s.direction > 0 && backward || s.direction < 0 && forward) both = true;
            }
            double from = Double.NaN;
            for (int i = 1; i < ev.size(); i++) {
                Point a = ev.get(i - 1);
                Point b = ev.get(i);
                double ka = along(a, seen, lat, lon, km, n);
                double kb = along(b, seen, lat, lon, km, n);
                if (Double.isNaN(ka) || Double.isNaN(kb) || (!both && kb <= ka)) continue;
                // Verlassen und später wieder gekreuzt: der Weg dazwischen wäre viel länger als die Strasse.
                if (Math.abs(kb - ka) > 2 * RoadInfo.dist(a.lat, a.lon, b.lat, b.lon) / 1000 + 1) continue;
                double x = single ? along(first, seen, lat, lon, km, n) : Math.min(ka, kb);
                if (Double.isNaN(from) || x < from) from = x;
            }
            if (Double.isNaN(from)) continue;
            DgtTraffic.Incident inc = new DgtTraffic.Incident();
            inc.id = "ch:" + s.id;
            inc.kind = kind(s.details);
            inc.laneClosed = DgtTraffic.laneClosed(s.details);
            inc.carriagewayClosed = s.details.contains("carriagewayClosures");
            inc.lat1 = first.lat;
            inc.lon1 = first.lon;
            inc.lat2 = last.lat;
            inc.lon2 = last.lon;
            inc.road = place(first, last);
            out.add(new DgtTraffic.OnRoute(inc, from));
        }
        return out;
    }

    /** «A1 · Cossonay – Yverdon-Süd». */
    static String place(Point a, Point b) {
        String names = a == b || a.name.equals(b.name) || b.name.isEmpty() ? a.name : a.name.isEmpty() ? b.name : a.name + " – " + b.name;
        return a.road.isEmpty() ? names : names.isEmpty() ? a.road : a.road + " · " + names;
    }

    /** Der Kilometer der Route bei diesem Punkt, oder NaN, wenn er nicht daran liegt. */
    private static double along(Point p, Map<Integer, Double> seen, double[] lat, double[] lon, double[] km, int n) {
        Double k = seen.get(p.code);
        if (k != null) return k;
        double best = ON_ROUTE_M;
        double at = Double.NaN;
        double sx = Math.cos(Math.toRadians(p.lat)) * 111_320;
        double sy = 110_540;
        for (int i = 1; i < n; i++) {
            double ax = (lon[i - 1] - p.lon) * sx;
            double ay = (lat[i - 1] - p.lat) * sy;
            double bx = (lon[i] - p.lon) * sx;
            double by = (lat[i] - p.lat) * sy;
            if (Math.min(ax, bx) > best || Math.max(ax, bx) < -best || Math.min(ay, by) > best || Math.max(ay, by) < -best) continue;
            double dx = bx - ax;
            double dy = by - ay;
            double len2 = dx * dx + dy * dy;
            double t = len2 <= 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
            double d = Math.hypot(ax + t * dx, ay + t * dy);
            if (d <= best) {
                best = d;
                at = km[i - 1] + t * (km[i] - km[i - 1]);
            }
        }
        seen.put(p.code, at);
        return at;
    }

    static boolean nearSwitzerland(double[] lat, double[] lon, int n) {
        for (int i = 0; i < n; i += 5) if (SwissChargers.inSwitzerland(lat[i], lon[i])) return true;
        return n > 0 && SwissChargers.inSwitzerland(lat[n - 1], lon[n - 1]);
    }

    // ------------------------------------------------------------------ laden

    private static volatile Map<Integer, Point> table;
    private static volatile Collection<Situation> situations = Collections.emptyList();
    private static volatile Map<String, Situation> known;
    private static volatile long loadedAtMs;
    private static volatile long fullAtMs;
    private static volatile long nextTryMs;
    private static volatile boolean loading;
    /** Steigt mit jedem Schlüsselwechsel: eine laufende Abfrage mit dem alten zählt dann nicht mehr. */
    private static volatile int generation;
    private static volatile int version;
    private static volatile State state = State.WAITING;

    static State state(Context c) {
        return hasKey(c) ? state : State.NO_KEY;
    }

    static long loadedAtMs() {
        return loadedAtMs;
    }

    static int version() {
        return version;
    }

    static List<DgtTraffic.OnRoute> onRoute(RoutePlanner.Plan p) {
        return onRoute(situations, table, p.lat, p.lon, p.km, p.n, System.currentTimeMillis());
    }

    /** Alle paar Sekunden vom Planer, nur mit einer Route in der Schweiz: lädt, wenn es Zeit ist, in einem eigenen Thread. */
    static void refresh(Context ctx) {
        long now = System.currentTimeMillis();
        if (!situations.isEmpty() && now - loadedAtMs > STALE_MS) {
            situations = Collections.emptyList();
            known = null;
            version++;
            L.i("ASTRA-Verkehr: Meldungen veraltet, ausgeblendet");
        }
        if (loading || now < nextTryMs || now - loadedAtMs < REFRESH_MS) return;
        loading = true;
        Context c = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        Thread t = new Thread(() -> load(c), "hql-astra-verkehr");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void load(Context c) {
        int gen = generation;
        long t0 = SystemClock.elapsedRealtime();
        long wait = RETRY_MS;
        State result = State.OFFLINE;
        try {
            if (table == null) table = loadTable(c);
            long now = System.currentTimeMillis();
            Map<String, Situation> old = known;
            // Eine halbe Minute Überlappung, falls Uhr oder Verteilung etwas hinterherhinken.
            long since = loadedAtMs - 30_000;
            boolean full = old == null || now - since > DELTA_MAX_MS || now - fullAtMs > FULL_EVERY_MS;
            List<Situation> news = pull(key(c), full ? 0 : since);
            if (gen != generation) return;
            Map<String, Situation> all = merge(full ? null : old, news);
            known = all;
            situations = all.values();
            loadedAtMs = now;
            if (full) fullAtMs = now;
            version++;
            result = State.OK;
            wait = 0;
            L.i(String.format(Locale.US, "ASTRA-Verkehr: %d Meldungen (%s, %d neu) in %.1f s", all.size(), full ? "alles" : "Änderungen",
                    news.size(), (SystemClock.elapsedRealtime() - t0) / 1000.0));
        } catch (Refused e) {
            result = e.code == 429 ? State.LIMIT : State.BAD_KEY;
            wait = REFUSED_MS;
            L.w("ASTRA-Verkehr: abgelehnt (HTTP " + e.code + ")");
        } catch (Exception e) {
            L.w("ASTRA-Verkehr: nicht geladen (" + Http.safeError(e) + ")");
        } finally {
            if (gen == generation) {
                state = result;
                nextTryMs = System.currentTimeMillis() + wait;
            }
            loading = false;
        }
    }

    private static final class Refused extends IOException {
        final int code;

        Refused(int code) {
            super("HTTP " + code);
            this.code = code;
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15_000);
        con.setReadTimeout(60_000);
        con.setRequestProperty("User-Agent", Http.USER_AGENT);
        return con;
    }

    private static List<Situation> pull(String key, long since) throws Exception {
        HttpURLConnection con = open(URL_PULL);
        try {
            con.setInstanceFollowRedirects(false); // der Schlüssel geht nur an diesen Server
            con.setRequestMethod("POST");
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "text/xml; charset=utf-8");
            con.setRequestProperty("SOAPAction", SOAP_ACTION);
            con.setRequestProperty("Authorization", "Bearer " + key);
            if (since > 0) con.setIfModifiedSince(since);
            try (OutputStream o = con.getOutputStream()) {
                o.write(BODY.getBytes(StandardCharsets.UTF_8));
            }
            int code = con.getResponseCode();
            if (code == 304) return new ArrayList<>();
            if (code == 401 || code == 403 || code == 429) throw new Refused(code);
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = new BufferedInputStream(con.getInputStream())) {
                return parse(in);
            }
        } finally {
            con.disconnect();
        }
    }

    /** Der Anfragetext ist laut ASTRA immer derselbe. */
    static final String BODY = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
            + "<d2LogicalModel xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
            + " modelBaseVersion=\"2\" xmlns=\"http://datex2.eu/schema/2/2_0\"><exchange><supplierIdentification><country>ch</country>"
            + "<nationalIdentifier>FEDRO</nationalIdentifier></supplierIdentification><subscription>"
            + "<operatingMode>operatingMode1</operatingMode><subscriptionStartTime>2025-05-01T08:00:00.00+01:00</subscriptionStartTime>"
            + "<subscriptionState>active</subscriptionState><updateMethod>singleElementUpdate</updateMethod>"
            + "<target><address></address><protocol>http</protocol></target></subscription></exchange></d2LogicalModel>"
            + "</soap:Body></soap:Envelope>";

    /** Die Ortstabelle vom Handy, oder frisch vom ASTRA, wenn sie fehlt oder ein Vierteljahr alt ist. */
    private static Map<Integer, Point> loadTable(Context c) throws Exception {
        File f = new File(c.getNoBackupFilesDir(), F_TABLE);
        Map<Integer, Point> saved = null;
        if (f.isFile()) {
            try {
                saved = unpack(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            } catch (Exception e) {
                L.w("ASTRA-Verkehr: Ortstabelle unlesbar, wird neu geladen");
            }
            if (saved != null && saved.size() > 1000 && System.currentTimeMillis() - f.lastModified() < TABLE_MS) return saved;
        }
        try {
            Map<Integer, Point> t;
            HttpURLConnection con = open(tableUrl());
            try {
                if (con.getResponseCode() != 200) throw new IOException("HTTP " + con.getResponseCode());
                try (InputStream in = new BufferedInputStream(con.getInputStream())) {
                    t = readZip(in);
                }
            } finally {
                con.disconnect();
            }
            if (t.size() <= 1000) throw new IOException("Ortstabelle unvollständig");
            File tmp = new File(f.getPath() + ".tmp");
            Files.write(tmp.toPath(), pack(t.values()).getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) L.w("ASTRA-Verkehr: Ortstabelle nicht gespeichert");
            L.i("ASTRA-Verkehr: Ortstabelle mit " + t.size() + " Orten geladen");
            return t;
        } catch (Exception e) {
            if (saved != null && saved.size() > 1000) return saved;
            throw e;
        }
    }

    private static String tableUrl() {
        try {
            String u = newestTable(Http.get(TABLE_PAGE));
            if (u != null) return u;
        } catch (Exception e) {
            L.w("ASTRA-Verkehr: Seite der Ortstabelle nicht erreichbar (" + Http.safeError(e) + ")");
        }
        return TABLE_ZIP;
    }

    /** Für Tests und die Demo. */
    static void setForTest(Collection<Situation> all, Map<Integer, Point> t) {
        situations = all;
        table = t;
        loadedAtMs = System.currentTimeMillis();
        version++;
    }
}
