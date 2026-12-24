package com.headqlink.link;

import android.content.Context;
import android.graphics.Typeface;

/**
 * Gestaltung der eigenen Oberfläche im Auto: die klassische (Seitenleiste) oder eine der vier neuen mit Fahrspalte
 * (CarColumn) neben Android Auto. Hier stehen nur Werte: Farben für Tag und Nacht, Schriften und Radien. CarTheme setzt
 * sie in CarKit und CarStyle ein, damit auch die bestehenden Bildschirme dazu passen.
 */
final class Look {
    static final int CLASSIC = 0;
    /** Reduziert: Ruhe, Haarlinien, Auto von hinten. */
    static final int CALM = 1;
    /** Kontrast: grosses Tempo, runde Schnelltasten. */
    static final int BOLD = 2;
    /** Text: ganze Sätze, Sprachfeld immer sichtbar. */
    static final int TEXT = 3;
    /** Flächen: klar getrennte Karten. */
    static final int TILES = 4;
    static final int[] ALL = {CLASSIC, CALM, BOLD, TEXT, TILES};

    /** Breite der Fahrspalte und des Panels über Android Auto (px des C10). */
    static final int COLUMN_W = 520;
    static final int SHEET_W = 880;
    /** Bereich Auto: bis er eigene Ansichten für das schmale Panel hat, so breit wie Android Auto (sonst zu kleine Schrift). */
    static final int SHEET_WIDE = 1352;
    /** Dafür sind seine Ansichten gebaut: so breit gezeichnet und auf das Panel verkleinert, damit sich nichts überdeckt. */
    static final int SHEET_WIDE_CANVAS = 1600;
    static final int SHEET_MARGIN = 24;
    /** Darunter (T03 und ähnliche) bleibt es bei der klassischen Oberfläche: Android Auto würde zu schmal. */
    static final int MIN_W = 1700;
    static final int MIN_H = 800;

    /** Spalte, Panel, Karte/Taste, Text, Nebentext, Linie, Akzent (Symbole), Hauptfläche und ihr Text, Warnung, gut, schlecht. */
    static final class Colors {
        final int column, sheet, card, text, dim, line, accent, primary, onPrimary, warn, good, bad;

        Colors(int column, int sheet, int card, int text, int dim, int line, int accent, int primary, int onPrimary, int warn,
               int good, int bad) {
            this.column = 0xFF000000 | column;
            this.sheet = 0xFF000000 | sheet;
            this.card = 0xFF000000 | card;
            this.text = 0xFF000000 | text;
            this.dim = 0xFF000000 | dim;
            this.line = 0xFF000000 | line;
            this.accent = 0xFF000000 | accent;
            this.primary = 0xFF000000 | primary;
            this.onPrimary = 0xFF000000 | onPrimary;
            this.warn = 0xFF000000 | warn;
            this.good = 0xFF000000 | good;
            this.bad = 0xFF000000 | bad;
        }
    }

    private static final Colors[] DAY = {null,
            new Colors(0xFFFFFF, 0xFFFFFF, 0xEFF1F3, 0x16191D, 0x5A5F66, 0xE4E6E9, 0x2B63D9, 0x2B63D9, 0xFFFFFF, 0x8F4E00, 0x1C7A43, 0xC22F2B),
            new Colors(0xF4F4F4, 0xF4F4F4, 0xFFFFFF, 0x191C1F, 0x505A63, 0xDDDFE2, 0x494FDF, 0x191C1F, 0xFFFFFF, 0x8F4E00, 0x1C7A43, 0xC22F2B),
            new Colors(0xFBFBFB, 0xFBFBFB, 0xEFEFEE, 0x0B2833, 0x475D65, 0xDCE0E1, 0x016A71, 0x252525, 0xFBFBFB, 0x8F4E00, 0x1C7A43, 0xC22F2B),
            new Colors(0xF5F5F7, 0xF5F5F7, 0xFFFFFF, 0x1D1D1F, 0x62626A, 0xE3E3E6, 0x0066CC, 0x0066CC, 0xFFFFFF, 0xA34A00, 0x24803F, 0xC5281C)};
    private static final Colors[] NIGHT = {null,
            new Colors(0x131517, 0x282C31, 0x3A4047, 0xF2F3F5, 0xB0B6BE, 0x40464E, 0x8FB3FF, 0x3A6BE0, 0xFFFFFF, 0xF0B35E, 0x63C98B, 0xFF9088),
            new Colors(0x000000, 0x101214, 0x1C1F22, 0xFFFFFF, 0xABB2B9, 0x34383C, 0xA6AAFF, 0xFFFFFF, 0x000000, 0xF5B25C, 0x63C98B, 0xFF9088),
            new Colors(0x15171B, 0x1F2226, 0x31363B, 0xEEF2F2, 0xA6B1B5, 0x3A4046, 0x4FC3CF, 0xEEF2F2, 0x15171B, 0xF0B35E, 0x63C98B, 0xFF9088),
            new Colors(0x000000, 0x151517, 0x242427, 0xFFFFFF, 0xA8A8AF, 0x38383C, 0x4DA3FF, 0x0068D6, 0xFFFFFF, 0xFFB340, 0x34C759, 0xFF8078)};

    private Look() {
    }

    static int valid(int look) {
        return look >= CLASSIC && look <= TILES ? look : CLASSIC;
    }

    /** Welche Gestaltung auf einem Bildschirm dieser Grösse (px der Oberfläche) gilt. */
    static int forScreen(int wanted, int width, int height, boolean small) {
        return small || width < MIN_W || height < MIN_H ? CLASSIC : valid(wanted);
    }

    static Colors colors(int look, boolean night) {
        return (night ? NIGHT : DAY)[valid(look)];
    }

    static String name(int look) {
        switch (look) {
            case CALM:
                return Str.get(com.andrerinas.openheadunit.R.string.hql_look_calm);
            case BOLD:
                return Str.get(com.andrerinas.openheadunit.R.string.hql_look_bold);
            case TEXT:
                return Str.get(com.andrerinas.openheadunit.R.string.hql_look_text);
            case TILES:
                return Str.get(com.andrerinas.openheadunit.R.string.hql_look_tiles);
            default:
                return Str.get(com.andrerinas.openheadunit.R.string.hql_look_classic);
        }
    }

    // ------------------------------------------------------------------ Schriften

    /** Normal, mittel und Überschrift je Gestaltung (Dateien in assets/fonts, alle SIL OFL). */
    private static final String[][] FONTS = {null, {"hanken_400", "hanken_500", "hanken_500"},
            {"intertight_500", "intertight_600", "intertight_600"}, {"inter_400", "inter_500", "newsreader_400"},
            {"inter_400", "inter_600", "inter_600"}};
    private static final java.util.Map<String, Typeface> LOADED = new java.util.HashMap<>();

    /** Lädt die drei Schriften; fehlt eine Datei, die des Systems (die Oberfläche muss immer erscheinen). */
    static synchronized Typeface[] fonts(Context c, int look) {
        String[] names = FONTS[valid(look)];
        Typeface[] out = new Typeface[3];
        for (int i = 0; i < 3 && names != null; i++) {
            Typeface t = LOADED.get(names[i]);
            if (t == null) {
                try {
                    t = Typeface.createFromAsset(c.getAssets(), "fonts/" + names[i] + ".ttf");
                } catch (RuntimeException e) {
                    L.w("Schrift " + names[i] + " fehlt: " + e.getClass().getSimpleName());
                    t = Typeface.create(i == 0 ? "sans-serif" : "sans-serif-medium", Typeface.NORMAL);
                }
                LOADED.put(names[i], t);
            }
            out[i] = t;
        }
        return out;
    }
}
