package com.headqlink.link;

/**
 * Fährt das Auto? Für die Sperren der neuen Oberfläche (Video, Spiele, Einstellungen nur im Stand). Im Zweifel ja: ohne
 * GPS beim Start gilt «fährt». Nach einem sicheren Stillstand darf das GPS kurz ausfallen (Garage), dann gilt wieder
 * «fährt». Ohne Android, am PC geprüft.
 */
class DriveState {
    static final double STOPPED_KMH = 1;
    static final double MOVING_KMH = 5;
    /** So lange hält ein sicherer Stillstand ohne neue Position. */
    static final long LOST_MS = 60_000;

    private boolean moving = true;
    private long liveAtMs;

    /** live: die Position ist aktuell; nowMs: Uhr seit dem Start. Gibt zurück, ob das Auto fährt. */
    boolean update(boolean live, double kmh, long nowMs) {
        if (live && !Double.isNaN(kmh)) {
            liveAtMs = nowMs;
            // Dazwischen (1 bis 5 km/h) bleibt es, wie es war: GPS-Rauschen im Stand schliesst nichts.
            if (kmh < STOPPED_KMH) moving = false;
            else if (kmh >= MOVING_KMH) moving = true;
        } else if (nowMs - liveAtMs > LOST_MS) {
            moving = true;
        }
        return moving;
    }

    boolean moving() {
        return moving;
    }

    /** Bildschirme, die nur im Stand offen sein dürfen. */
    static boolean parkedOnly(String screen) {
        switch (screen == null ? "" : screen) {
            case "web":
            case "tv":
            case "videos":
            case "photos":
            case "games":
            case "karaoke":
            case "settings":
                return true;
            default:
                return false;
        }
    }
}
