package com.headqlink.link;

import com.andrerinas.openheadunit.R;
import com.andrerinas.openheadunit.aap.NavTap;

import java.util.Locale;

/**
 * Was die Fahrspalte (CarColumn) zeigt, als fertige Texte. Unbekanntes bleibt leer oder «—», Geschätztes und Altes trägt
 * «≈». Die Berechnung (fill) ist ohne Views und wird am PC geprüft; read holt die Werte der App.
 */
final class DriveInfo {
    String speed = "—";
    /** Tempolimit in km/h, RoadInfo.UNLIMITED oder -1. */
    int limit = -1;
    boolean limitEstimated;
    /** 0 normal, 1 leicht über dem Limit, 2 deutlich darüber. */
    int over;
    /** Akku in %, -1 unbekannt. */
    int soc = -1;
    String socText = "—";
    String range = "";
    /** Geschätzte Leistung in kW (NaN unbekannt). */
    double kw = Double.NaN;
    /** Nächster Ladestopp oder Ziel; leer ohne Route. */
    String stopTitle = "";
    String stopSub = "";
    String stopKm = "";
    boolean stopIsCharger;
    boolean stopWarn;
    /** Ein Satz zur Fahrt (Gestaltung «Text»). */
    String sentence = "";

    static DriveInfo read(CarSensors.Snapshot s, RoadInfo.State road) {
        DriveInfo d = new DriveInfo();
        long now = DemoMode.wallClockMs();
        d.fill(s, road, CarCloud.car(), now);
        RoutePlanner r = RoutePlanner.get();
        RoutePlanner.Plan plan = r == null || !FloatCard.navigating() ? null : r.plan();
        ChargePlanner.Result cp = plan == null ? null : r.lastChargePlan();
        d.route(plan == null ? null : plan.destination, cp, cp == null ? null : eta(cp));
        return d;
    }

    /**
     * Ankunftszeit am Ziel, oder null. Mit Ladestopps meldet Google Maps die Ankunft am nächsten Stopp (RoutePlanner.
     * mapsEnd) und keine Ladezeit: dann lieber keine Zeit als eine falsche.
     */
    static String eta(ChargePlanner.Result cp) {
        if (!cp.stops.isEmpty()) return null;
        NavTap.Info nav = DemoMode.navInfo();
        if (nav != null && nav.active && nav.eta != null && !nav.eta.isEmpty()) return nav.eta;
        MapsNavListener.Info m = MapsNavListener.ongoing();
        if (m == null || m.etaMs <= 0) return null;
        return new java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(new java.util.Date(m.etaMs));
    }

    void fill(CarSensors.Snapshot s, RoadInfo.State road, CarCloud.Snapshot car, long nowMs) {
        boolean live = s != null && s.gpsLive();
        if (live) {
            speed = String.format(Locale.getDefault(), "%.0f", Math.max(0, s.speedKmh));
            kw = s.powerKw;
        }
        if (road != null) {
            limit = road.limitKmh;
            limitEstimated = road.limitEstimated;
        }
        if (live && limit > 0) over = s.speedKmh > limit * 1.1 + 2 ? 2 : s.speedKmh > limit + 2 ? 1 : 0;
        soc = RailCarBattery.percent(car, nowMs);
        if (soc >= 0) {
            socText = RailCarBattery.text(soc, car, nowMs);
            double km = car.status.evRangeKm();
            if (!Double.isNaN(km) && km > 0) {
                range = (car.ageMs(nowMs) > CarCloud.SOC_STALE_MS ? "≈" : "") + Math.round(km) + " km";
            }
        }
    }

    void route(String destination, ChargePlanner.Result cp, String eta) {
        String dest = shortPlace(destination);
        if (cp != null) {
            ChargePlanner.Stop st = cp.next();
            boolean stuck = cp.outcome == ChargePlanner.Outcome.NO_CHARGER;
            stopWarn = stuck;
            if (st != null) {
                stopIsCharger = true;
                stopTitle = RoutePlanner.chargerName(st.charger);
                stopSub = stuck ? Str.get(R.string.hql_float_no_charger) : Str.get(R.string.hql_col_arrive_pct, st.arrivePct);
                stopKm = Math.round(cp.kmTo(st)) + " km";
            } else if (stuck) {
                stopTitle = Str.get(R.string.hql_float_no_charger);
                stopSub = cp.arrivalPct < 0.5 ? Str.get(R.string.hql_float_no_charger_none)
                        : Str.get(R.string.hql_float_no_charger_pct, cp.arrivalPct);
            } else {
                stopTitle = dest.isEmpty() ? Str.get(R.string.hql_drive_arrival) : dest;
                stopSub = Str.get(R.string.hql_col_arrive_pct, cp.arrivalPct) + (eta == null ? "" : " · " + eta);
            }
            if (!stuck && !dest.isEmpty() && cp.arrivalPct >= 0) {
                sentence = eta != null ? Str.get(R.string.hql_col_sentence_eta, eta, dest, cp.arrivalPct)
                        : Str.get(R.string.hql_col_sentence, dest, cp.arrivalPct);
                return;
            }
            if (stuck) {
                sentence = stopTitle + ". " + stopSub;
                return;
            }
        }
        if (soc < 0) sentence = Str.get(R.string.hql_col_sentence_none);
        else sentence = range.isEmpty() ? Str.get(R.string.hql_col_sentence_soc, socText)
                : Str.get(R.string.hql_col_sentence_range, socText, range);
    }

    /** Nur der Ortsname vor dem ersten Komma: eine ganze Adresse passt nicht in den Satz. */
    static String shortPlace(String s) {
        if (s == null) return "";
        int i = s.indexOf(',');
        return (i > 0 ? s.substring(0, i) : s).trim();
    }
}
