package com.headqlink.link;

import com.andrerinas.openheadunit.R;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Was das Panel «Route» (RouteSheet) zeigt, als fertige Texte; ohne Views, am PC geprüft. Geschätztes trägt «≈». */
final class RouteInfo {
    /** So viele Ladestopps und Ziele passen ohne Scrollen: während der Fahrt nie mehr. */
    static final int MAX_STOPS = 3;
    /** Darunter ist die Ankunft knapp. */
    static final double LOW_PCT = 10;

    static final class Stop {
        final String name;
        final String detail;
        final String km;

        Stop(String name, String detail, String km) {
            this.name = name;
            this.detail = detail;
            this.km = km;
        }
    }

    String destination = "";
    String eta = "—";
    String etaNote = "";
    String soc = "—";
    boolean socLow;
    String left = "—";
    /** Knappe Reichweite oder fehlende Akkudaten; leer, wenn alles passt. */
    String notice = "";
    boolean noticeWarn;
    String stopsTitle = "";
    /** Die nächste wichtige Verkehrsmeldung auf der Route; leer ohne. */
    String trafficTitle = "";
    String trafficDetail = "";
    String trafficKm = "";
    boolean trafficSerious;
    final List<Stop> stops = new ArrayList<>();

    static RouteInfo read(RoutePlanner.Plan p, ChargePlanner.Result cp, boolean batteryKnown) {
        int at = Math.max(0, Math.min(p.progress, p.n - 1));
        double leftKm = cp != null ? cp.kmMark(p.totalKm) - cp.fromKm : p.totalKm - p.km[at];
        RouteInfo r = of(p.destination, leftKm, secondsLeft(p.segS, at), p.googleTime, cp, cp == null ? null : DriveInfo.eta(cp),
                DemoMode.wallClockMs());
        // Mit Range-Extender gibt es keinen Ladeplan, obwohl der Akkustand bekannt ist.
        if (cp == null && batteryKnown) r.notice = "";
        r.traffic(DgtTraffic.ahead());
        r.fit();
        return r;
    }

    /** Zeigt die nächste wichtige Meldung, sonst die nächste überhaupt; «(+2)» zählt die übrigen. */
    void traffic(List<DgtTraffic.Ahead> ahead) {
        if (ahead.isEmpty()) return;
        DgtTraffic.Ahead a = ahead.get(0);
        for (DgtTraffic.Ahead x : ahead) {
            if (!x.inc.serious()) continue;
            a = x;
            break;
        }
        trafficSerious = a.inc.serious();
        trafficTitle = DgtTraffic.title(a.inc) + (ahead.size() > 1 ? " (+" + (ahead.size() - 1) + ")" : "");
        trafficDetail = DgtTraffic.where(a.inc);
        trafficKm = DgtTraffic.kmText(a.km) + " km";
    }

    /** Warnung und Verkehr brauchen je eine Zeile: dafür weichen die hintersten Ladestopps, der nächste bleibt immer. */
    void fit() {
        int max = Math.max(1, MAX_STOPS - (notice.isEmpty() ? 0 : 1) - (trafficTitle.isEmpty() ? 0 : 1));
        while (stops.size() > max) {
            stops.remove(stops.size() - 1);
            stopsMore++;
        }
        if (!stops.isEmpty()) stopsTitle = Str.get(R.string.hql_rt_stops) + (stopsMore > 0 ? " (+" + stopsMore + ")" : "");
    }

    private int stopsMore;

    /** Ladestopps, die in der Liste keinen Platz haben. */
    int stopsMore() {
        return stopsMore;
    }

    /** Fahrzeit ab dem Punkt at (segS[i] führt vom Punkt i-1 zum Punkt i), oder -1. */
    static double secondsLeft(double[] segS, int at) {
        if (segS == null) return -1;
        double s = 0;
        for (int i = at + 1; i < segS.length; i++) s += segS[i];
        return s;
    }

    /**
     * mapsEta: Ankunft laut Google Maps oder null; mit Ladestopps gilt sie nur bis zum nächsten Halt und zählt hier nicht.
     * traffic: die Fahrzeit des Plans stammt von Google Maps, mit dem Verkehr beim Planen.
     */
    static RouteInfo of(String destination, double leftKm, double driveSec, boolean traffic, ChargePlanner.Result cp, String mapsEta,
                        long nowMs) {
        RouteInfo r = new RouteInfo();
        r.destination = DriveInfo.shortPlace(destination);
        r.left = Math.round(Math.max(0, leftKm)) + " km";
        boolean stuck = cp != null && cp.outcome == ChargePlanner.Outcome.NO_CHARGER;
        if (mapsEta != null && (cp == null || cp.stops.isEmpty())) {
            r.eta = mapsEta;
            r.etaNote = Str.get(R.string.hql_rt_traffic);
        } else if (driveSec >= 0 && !stuck) {
            double sec = driveSec + (cp == null ? 0 : cp.chargeMinutes * 60);
            r.eta = "≈" + new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(nowMs + Math.round(sec * 1000)));
            r.etaNote = Str.get(traffic ? R.string.hql_rt_traffic_planned : R.string.hql_rt_no_traffic);
        }
        if (cp == null) {
            r.notice = Str.get(R.string.hql_rt_no_soc);
            return r;
        }
        r.soc = "≈" + Math.round(Math.max(0, cp.arrivalPct)) + " %";
        if (stuck) {
            r.noticeWarn = r.socLow = true;
            r.notice = Str.get(R.string.hql_float_no_charger) + " " + (cp.arrivalPct < 0.5 ? Str.get(R.string.hql_float_no_charger_none)
                    : Str.get(R.string.hql_float_no_charger_pct, cp.arrivalPct));
        } else if (cp.arrivalPct < LOW_PCT) {
            r.noticeWarn = r.socLow = true;
            r.notice = Str.get(R.string.hql_rt_low, Math.max(0, cp.arrivalPct));
        }
        int ahead = 0;
        for (ChargePlanner.Stop s : cp.stops) {
            if (s.km <= cp.fromKm + ChargePlanner.HERE_KM) continue;
            if (++ahead > MAX_STOPS) continue;
            r.stops.add(new Stop(RoutePlanner.chargerName(s.charger), Str.get(R.string.hql_rt_stop, s.arrivePct, s.departPct,
                    DriveTab.duration(Math.round(s.minutes * 60))), Math.round(cp.kmTo(s)) + " km"));
        }
        if (ahead == 0) r.stopsTitle = stuck ? "" : Str.get(R.string.hql_rt_no_stops);
        else {
            r.stopsMore = Math.max(0, ahead - MAX_STOPS);
            r.stopsTitle = Str.get(R.string.hql_rt_stops) + (r.stopsMore > 0 ? " (+" + r.stopsMore + ")" : "");
        }
        return r;
    }

    /**
     * Das gespeicherte Ziel, das jemand beim Namen nennt («Zuhause», «zur Arbeit», «Tante Anna»), oder null. Nur genaue
     * Treffer, höchstens mit einem Wort davor: «Restaurant Zuhause in Bern» bleibt eine Suche. homeWords: weitere Wörter
     * für Zuhause, mit | getrennt.
     */
    static SavedPlaces.Saved spoken(List<SavedPlaces.Saved> saved, String text, String home, String work, String homeWords) {
        String t = PlaceSearch.norm(text);
        if (t.isEmpty()) return null;
        for (String w : homeWords.split("\\|")) if (t.equals(PlaceSearch.norm(w))) return SavedPlaces.tagged(saved, SavedPlaces.HOME);
        for (SavedPlaces.Saved s : saved) {
            boolean tagged = !s.tag.isEmpty();
            String n = PlaceSearch.norm(SavedPlaces.HOME.equals(s.tag) ? home : SavedPlaces.WORK.equals(s.tag) ? work : s.name);
            if (n.isEmpty()) continue;
            if (t.equals(n) || (tagged && t.endsWith(" " + n) && t.indexOf(' ') == t.length() - n.length() - 1)) return s;
        }
        return null;
    }
}
