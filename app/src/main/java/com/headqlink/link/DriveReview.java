package com.headqlink.link;

import java.util.ArrayList;
import java.util.List;

/**
 * Auswertung einer Fahrt für das Panel «Fahranalyse»: Vergleich mit den eigenen letzten Fahrten und Tipps mit der Energie,
 * die sie auf genau dieser Fahrt gespart hätten. Alles aus dem Modell des Autos (EnergyModel), also geschätzt; die
 * Annahme steht bei jedem Tipp. Ohne Android, damit es sich am PC testen lässt.
 */
final class DriveReview {
    /** Kürzere Fahrten sagen über den Verbrauch zu wenig. */
    static final double MIN_KM = 2;
    /** Ab hier gilt eine Strecke als schnell; darunter bestimmt meist die Strasse das Tempo. */
    static final double FAST_KMH = 100;
    static final double SLOWER_KMH = 10;
    /** Annahme beim Tipp zum Beschleunigen: ein Drittel weniger. */
    static final double GENTLER_PART = 1 / 3.0;
    /** Annahme beim Tipp zum Klima: so viele Grad näher an der Aussentemperatur. */
    static final double CLIMATE_DEG = 2;
    static final int MAX_TIPS = 3;
    /** So viele gespeicherte Fahrten bilden den Schnitt. */
    static final int COMPARE_TRIPS = 20;
    /** Weniger ist kein Tipp, sondern Rauschen. */
    static final double MIN_SAVING_KWH = 0.05;
    static final double MIN_SAVING_PART = 0.01;
    /** So nah am Schnitt gilt eine Fahrt als gleich. */
    static final double SAME_PCT = 3;

    private DriveReview() {
    }

    /** Ein Tipp für im Stand. kind wie EcoTip (SLOWER, GENTLER, CLIMATE). */
    static final class Tip {
        final int kind;
        final double kwh;
        /** Um so viel länger hätte die Fahrt gedauert (nur SLOWER). */
        final double minutes;

        Tip(int kind, double kwh, double minutes) {
            this.kind = kind;
            this.kwh = kwh;
            this.minutes = minutes;
        }
    }

    /** Die Tipps einer Fahrt, der grösste zuerst. track: [Breite, Länge, Sekunde] oder null; tempC darf NaN sein. */
    static List<Tip> tips(EnergyBreakdown e, List<double[]> track, double tempC) {
        List<Tip> all = new ArrayList<>();
        Tip slower = slower(track, tempC);
        if (slower != null) all.add(slower);
        if (e != null) {
            all.add(new Tip(EcoTip.GENTLER, gentlerKwh(e), 0));
            all.add(new Tip(EcoTip.CLIMATE, climateKwh(e, tempC), 0));
        }
        double min = Math.max(MIN_SAVING_KWH, e == null ? 0 : e.consumed() * MIN_SAVING_PART);
        List<Tip> out = new ArrayList<>();
        for (Tip t : all) if (t.kwh >= min) out.add(t);
        out.sort((a, b) -> Double.compare(b.kwh, a.kwh));
        return out.size() > MAX_TIPS ? new ArrayList<>(out.subList(0, MAX_TIPS)) : out;
    }

    /** Die schnellen Stücke der Fahrt 10 km/h langsamer, eben und ohne Wind gerechnet; null ohne schnelle Stücke. */
    static Tip slower(List<double[]> track, double tempC) {
        if (track == null) return null;
        EnergyModel m = new EnergyModel();
        double kwh = 0;
        double hours = 0;
        for (int i = 1; i < track.size(); i++) {
            double[] a = track.get(i - 1);
            double[] b = track.get(i);
            double sec = b[2] - a[2];
            // Lücken (Tunnel, gesperrtes Handy) und Fahrten ohne Zeiten (NaN) sagen nichts über das Tempo.
            if (!(sec > 0 && sec <= 60)) continue;
            double km = RoadInfo.dist(a[0], a[1], b[0], b[1]) / 1000;
            double v = km / sec * 3600;
            if (v < FAST_KMH || v > 200) continue;
            double w = v - SLOWER_KMH;
            kwh += (m.compute(v, 0, 0, tempC, 0) / v - m.compute(w, 0, 0, tempC, 0) / w) * km;
            hours += km / w - km / v;
        }
        return kwh > 0 ? new Tip(EcoTip.SLOWER, kwh, hours * 60) : null;
    }

    /** Beim Beschleunigen geht nur verloren, was beim Bremsen nicht zurückkommt; davon ein Drittel. */
    static double gentlerKwh(EnergyBreakdown e) {
        return e.part(EnergyBreakdown.ACCEL) * (1 - EnergyModel.DRIVE_EFF * EnergyModel.REGEN_EFF) * GENTLER_PART;
    }

    /** Die Klimatisierung 2 Grad näher an der Aussentemperatur; 0, wenn sie unbekannt ist oder kaum etwas zu tun war. */
    static double climateKwh(EnergyBreakdown e, double tempC) {
        if (Double.isNaN(tempC) || (tempC >= 18 && tempC <= 24)) return 0;
        double now = EnergyModel.hvac(tempC);
        double then = EnergyModel.hvac(tempC < 18 ? Math.min(18, tempC + CLIMATE_DEG) : Math.max(24, tempC - CLIMATE_DEG));
        return now > 0 ? e.part(EnergyBreakdown.CLIMATE) * Math.max(0, 1 - then / now) : 0;
    }

    /** Der eine Tipp während der Fahrt; langsamer nur bei hohem und aktuellem Tempo. */
    static int liveTip(boolean speedLive, double kmh, double headwindKmh, double tempC, EnergyBreakdown trip) {
        return EcoTip.pick(speedLive && kmh >= FAST_KMH ? kmh : 0, headwindKmh, tempC, trip).kind;
    }

    /** Zurückgewonnen, als Teil des Verbrauchten in %, oder NaN. */
    static double recoveredPct(EnergyBreakdown e) {
        return e != null && e.consumed() >= 0.1 ? e.recovered() / e.consumed() * 100 : Double.NaN;
    }

    // ------------------------------------------------------------------ Vergleich

    static final class Row {
        final long startMs;
        final double km;
        final double kwh100;
        final boolean estimated;
        /** Die Fahrt, um die es geht. */
        final boolean current;

        Row(long startMs, double km, double kwh100, boolean estimated, boolean current) {
            this.startMs = startMs;
            this.km = km;
            this.kwh100 = kwh100;
            this.estimated = estimated;
            this.current = current;
        }
    }

    /** Gespeicherte Fahrten mit brauchbarem Verbrauch, ausser der mit skipMs, höchstens max. */
    static List<Row> rows(List<TripLog.Trip> trips, List<CloudHistory.Trip> history, long skipMs, int max) {
        List<Row> out = new ArrayList<>();
        for (TripLog.Trip t : trips) {
            if (out.size() >= max) break;
            double v = TripStats.comparableKwhPer100(t, history);
            if (t.startMs == skipMs || t.km < MIN_KM || Double.isNaN(v) || v <= 0) continue;
            out.add(new Row(t.startMs, t.km, v, TripStats.source(t, history) == TripStats.Source.ESTIMATED, false));
        }
        return out;
    }

    /** Schnitt nach Kilometern, oder NaN ohne Fahrten. */
    static double average(List<Row> rows) {
        double km = 0;
        double kwh = 0;
        for (Row r : rows) {
            km += r.km;
            kwh += r.kwh100 * r.km;
        }
        return km > 0 ? kwh / km : Double.NaN;
    }

    static boolean anyEstimated(List<Row> rows) {
        for (Row r : rows) if (r.estimated) return true;
        return false;
    }

    /** Abweichung vom Schnitt in ganzen %, 0 bei fast gleich oder ohne Vergleich. */
    static int diffPct(double value, double average) {
        if (Double.isNaN(value) || !(average > 0)) return 0;
        double d = (value / average - 1) * 100;
        return Math.abs(d) < SAME_PCT ? 0 : (int) Math.round(d);
    }
}
