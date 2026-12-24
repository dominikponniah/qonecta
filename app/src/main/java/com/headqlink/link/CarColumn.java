package com.headqlink.link;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;

/**
 * Die Fahrspalte der neuen Oberfläche, fest neben Android Auto: Tempo und Limit, Akku, nächster Ladestopp und die
 * Hauptnavigation mit sechs Zielen. Vier Gestaltungen (Look) mit denselben Werten (DriveInfo). Es wird nur neu
 * gezeichnet, was sich ändert: jedes Bild geht durch den Videokodierer.
 */
final class CarColumn extends LinearLayout {
    interface Actions {
        /** Öffnet ein Ziel (Name eines Bildschirms wie in CarUi.open; «aa» ist die Karte). */
        void go(String name);

        /** Öffnet einen Reiter des Bereichs Auto. */
        void tab(int tab);
    }

    static final String[] NAV = {"aa", "car", "phone", "radio", "companion", "apps"};
    static final int TAB_ROUTE = 0;
    static final int TAB_TRIPS = 2;
    static final int TAB_GAUGES = 3;
    static final int TAB_EFFICIENCY = 4;
    static final int TAB_STATUS = 5;
    private static final long TICK_MS = 500;

    private final int look;
    private final Look.Colors k;
    private final Actions actions;
    private final ImageView[] nav = new ImageView[NAV.length];
    private String selected = "aa";

    private TextView speed;
    private LimitSign sign;
    private TextView soc;
    private TextView range;
    private Bar socBar;
    private Bar powerBar;
    private TextView power;
    private View stop;
    private ImageView stopIcon;
    private TextView stopTitle;
    private TextView stopSub;
    private TextView stopKm;
    private TextView sentence;

    private CarSensors sensors;
    private RoadInfo road;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            postDelayed(this, TICK_MS);
        }
    };

    CarColumn(Context c, Actions actions) {
        super(c);
        this.actions = actions;
        look = CarTheme.look();
        k = CarTheme.colors();
        setOrientation(VERTICAL);
        setBackgroundColor(k.column);
        // Was zwischen den Tasten liegt, geht nicht an etwas darunter.
        setClickable(true);
        switch (look) {
            case Look.BOLD:
                buildBold(c);
                break;
            case Look.TEXT:
                buildText(c);
                break;
            case Look.TILES:
                buildTiles(c);
                break;
            default:
                buildCalm(c);
        }
        select("aa");
        show(new DriveInfo());
    }

    // ------------------------------------------------------------------ Lebenszyklus

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        sensors = CarSensors.start(getContext());
        road = RoadInfo.start(getContext());
        post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(tick);
        if (sensors != null) CarSensors.stop();
        // RoadInfo gehört CarUi (stop beendet es für alle).
        sensors = null;
        road = null;
    }

    private void refresh() {
        if (sensors == null || road == null) return;
        show(DriveInfo.read(sensors.snapshot(), road.state()));
    }

    /** Hebt das gewählte Ziel hervor (null: keines, etwa bei einem Bildschirm aus Apps). */
    void select(String name) {
        selected = name;
        for (int i = 0; i < NAV.length; i++) {
            boolean on = NAV[i].equals(name);
            nav[i].setImageResource(icon(NAV[i], on));
            int color = on ? look == Look.BOLD ? k.onPrimary : k.accent : k.dim;
            nav[i].setImageTintList(ColorStateList.valueOf(color));
            nav[i].setBackground(on && look == Look.BOLD ? CarStyle.round(k.primary, 40) : null);
            nav[i].setSelected(on);
        }
    }

    String selected() {
        return selected;
    }

    // ------------------------------------------------------------------ Werte

    void show(DriveInfo d) {
        set(speed, d.speed);
        speed.setTextColor(d.over == 2 ? k.bad : d.over == 1 ? k.warn : k.text);
        sign.set(d.limit);
        sign.setContentDescription(d.limit > 0 ? Str.get(R.string.hql_col_limit, d.limit)
                + (d.limitEstimated ? ", " + Str.get(R.string.hql_estimated) : "") : null);
        // «Kontrast» und «Text» zeigen Akku und Reichweite in einer Zeile.
        if (range == null) set(soc, d.range.isEmpty() ? d.socText : d.socText + " · " + d.range);
        else {
            set(soc, d.socText);
            set(range, d.range);
        }
        if (socBar != null) socBar.set(0, d.soc < 0 ? 0 : d.soc / 100f, d.soc >= 0 && d.soc < 15 ? k.warn : barColor());
        if (powerBar != null) {
            boolean known = !Double.isNaN(d.kw);
            float from = 0.3f;
            // Links vom Strich lädt das Auto zurück (bis 60 kW), rechts verbraucht es (bis 140 kW).
            float to = !known ? from : (float) Math.max(0, Math.min(1, from + d.kw / 200));
            powerBar.set(Math.min(from, to), Math.max(from, to), d.kw < 0 ? k.good : k.text);
            set(power, known ? "≈ " + Math.round(d.kw) + " kW" : "");
        }
        if (stop != null) {
            boolean has = !d.stopTitle.isEmpty();
            set(stopTitle, has ? d.stopTitle : Str.get(R.string.hql_col_plan));
            set(stopSub, has ? d.stopSub : Str.get(R.string.hql_col_plan_sub));
            set(stopKm, d.stopKm);
            stopSub.setTextColor(d.stopWarn ? k.warn : k.dim);
            if (stopIcon != null) {
                int res = d.stopIsCharger ? look == Look.BOLD ? R.drawable.hql_ph_lightning_fill : R.drawable.hql_ph_charging_station_fill
                        : R.drawable.hql_ph_map_pin;
                if (!Integer.valueOf(res).equals(stopIcon.getTag())) {
                    stopIcon.setTag(res);
                    stopIcon.setImageResource(res);
                }
            }
        }
        if (sentence != null) set(sentence, d.sentence.replace(" %", "\u00a0%"));
    }

    private int barColor() {
        return look == Look.TILES ? k.good : k.text;
    }

    /** Setzt den Text nur, wenn er sich ändert (sonst zeichnet Android die Zeile neu). */
    private static void set(TextView t, String s) {
        if (t != null && !s.contentEquals(t.getText())) t.setText(s);
    }

    // ------------------------------------------------------------------ A: Reduziert

    private void buildCalm(Context c) {
        setPadding(20, 24, 20, 16);
        addView(inset(speedRow(c, 136, 28, 92), 20));
        gap(c);
        LinearLayout p = row(c);
        powerBar = new Bar(c, 4, k.line, 0.3f, k.dim);
        p.addView(powerBar, new LayoutParams(0, 16, 1f));
        power = text(c, 22, k.dim, false);
        power.setGravity(Gravity.END);
        p.addView(power, new LayoutParams(124, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(inset(p, 20));
        gap(c);
        addView(car(c, R.drawable.hql_c10_rear), new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300));
        gap(c);
        LinearLayout s = row(c);
        soc = text(c, 44, k.text, true);
        range = text(c, 44, k.text, true);
        s.addView(soc);
        s.addView(space(c), new LayoutParams(0, 1, 1f));
        s.addView(range);
        addView(inset(s, 20));
        socBar = new Bar(c, 6, k.line, -1, 0);
        LayoutParams blp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 6);
        blp.setMargins(20, 10, 20, 0);
        addView(socBar, blp);
        gap(c);
        View st = stopRow(c, 0);
        st.setPadding(20, 0, 20, 0);
        addView(st, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 84));
        gap(c);
        addView(navRow(c, 80));
    }

    // ------------------------------------------------------------------ B: Kontrast

    private void buildBold(Context c) {
        setPadding(28, 20, 28, 20);
        LinearLayout top = row(c);
        LinearLayout chip = row(c);
        chip.setPadding(24, 0, 24, 0);
        chip.setBackground(CarStyle.round(k.card, 32));
        chip.addView(icon(c, R.drawable.hql_ph_battery_medium, k.text), new LayoutParams(36, 36));
        soc = text(c, 26, k.text, true);
        soc.setPadding(12, 0, 0, 0);
        chip.addView(soc);
        chip.setOnClickListener(v -> actions.tab(TAB_STATUS));
        top.addView(chip, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 76));
        top.addView(space(c), new LayoutParams(0, 1, 1f));
        sign = new LimitSign(c);
        top.addView(sign, new LayoutParams(88, 88));
        addView(top);
        gap(c);
        speed = text(c, 176, k.text, true);
        speed.setGravity(Gravity.CENTER);
        speed.setLetterSpacing(-0.04f);
        addView(speed, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 192));
        TextView unit = text(c, 26, k.dim, false);
        unit.setText("km/h");
        unit.setGravity(Gravity.CENTER);
        addView(unit, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        gap(c);
        addView(car(c, R.drawable.hql_c10_side), new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 144));
        gap(c);
        LinearLayout q = row(c);
        quick(c, q, R.drawable.hql_ph_path, R.string.hql_tab_route, TAB_ROUTE);
        quick(c, q, R.drawable.hql_ph_road_horizon, R.string.hql_tab_trips, TAB_TRIPS);
        quick(c, q, R.drawable.hql_ph_chart_line, R.string.hql_tab_efficiency, TAB_EFFICIENCY);
        quick(c, q, R.drawable.hql_ph_car_profile, R.string.hql_tab_status, TAB_STATUS);
        addView(q);
        gap(c);
        LinearLayout st = stopRow(c, 72);
        stopIcon.setBackground(CarStyle.round(0xFF494FDF, 36));
        stopIcon.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        stopIcon.setPadding(19, 19, 19, 19);
        st.setPadding(20, 0, 20, 0);
        st.setBackground(CarStyle.round(k.card, 20));
        addView(st, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 100));
        gap(c);
        LinearLayout n = navRow(c, 80);
        n.setPadding(4, 4, 4, 4);
        n.setBackground(CarStyle.round(k.card, 44));
        addView(n);
    }

    private void quick(Context c, LinearLayout to, int icon, int label, int tab) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(VERTICAL);
        b.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView i = icon(c, icon, k.text);
        i.setPadding(25, 25, 25, 25);
        i.setBackground(CarStyle.round(k.card, 44));
        b.addView(i, new LayoutParams(88, 88));
        TextView t = text(c, 22, k.text, false);
        t.setText(Str.get(label));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(0, 6, 0, 0);
        t.setGravity(Gravity.CENTER);
        b.addView(t);
        b.setOnClickListener(v -> actions.tab(tab));
        to.addView(b, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    // ------------------------------------------------------------------ C: Text

    private void buildText(Context c) {
        setPadding(32, 28, 32, 16);
        addView(speedRow(c, 124, 26, 88));
        gap(c);
        sentence = text(c, 44, k.text, false);
        sentence.setTypeface(CarKit.HEADLINE);
        sentence.setLineSpacing(0, 1.02f);
        sentence.setMaxLines(4);
        sentence.setEllipsize(android.text.TextUtils.TruncateAt.END);
        addView(sentence);
        gap(c);
        TextView a = text(c, 24, k.dim, false);
        a.setText(Str.get(R.string.hql_cloud_battery));
        addView(a);
        soc = text(c, 28, k.text, true);
        addView(soc);
        gap(c);
        // Statt der nächsten Station als Karte: eine Zeile, die zum Ladeplan führt, und eine zur Auswertung.
        LinearLayout st = stopRow(c, 0);
        addView(line(c));
        addView(st, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 92));
        addView(line(c));
        LinearLayout ask = row(c);
        TextView t = text(c, 26, k.text, false);
        t.setText(Str.get(R.string.hql_col_review));
        ask.addView(t, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ask.addView(icon(c, R.drawable.hql_ph_arrow_right, k.dim), new LayoutParams(30, 30));
        ask.setOnClickListener(v -> actions.tab(TAB_EFFICIENCY));
        addView(ask, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 80));
        gap(c);
        LinearLayout talk = row(c);
        talk.setPadding(26, 0, 14, 0);
        talk.setBackground(CarKit.outlined(k.sheet, k.line, 20));
        TextView h = text(c, 26, k.dim, false);
        h.setText(Str.get(R.string.hql_col_ask));
        h.setMaxLines(2);
        talk.addView(h, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView mic = icon(c, R.drawable.hql_ph_microphone_fill, k.onPrimary);
        mic.setPadding(20, 20, 20, 20);
        mic.setBackground(CarStyle.round(k.primary, 38));
        talk.addView(mic, new LayoutParams(76, 76));
        talk.setOnClickListener(v -> actions.go("companion"));
        addView(talk, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 104));
        gap(c);
        addView(navRow(c, 80));
    }

    // ------------------------------------------------------------------ D: Flächen

    private void buildTiles(Context c) {
        setPadding(20, 20, 20, 20);
        LinearLayout top = speedRow(c, 124, 26, 92);
        top.setPadding(28, 18, 28, 18);
        top.setBackground(CarStyle.round(k.card, 24));
        addView(top);
        gap(c);
        LinearLayout mid = new LinearLayout(c);
        mid.setOrientation(VERTICAL);
        mid.setPadding(28, 16, 28, 24);
        mid.setBackground(CarStyle.round(k.card, 24));
        mid.addView(car(c, R.drawable.hql_c10_rear34), new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 230));
        LinearLayout s = row(c);
        s.setPadding(0, 6, 0, 8);
        soc = text(c, 44, k.text, true);
        range = text(c, 30, k.dim, false);
        s.addView(soc);
        s.addView(space(c), new LayoutParams(0, 1, 1f));
        s.addView(range);
        mid.addView(s);
        socBar = new Bar(c, 14, k.line, -1, 0);
        mid.addView(socBar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 14));
        mid.setOnClickListener(v -> actions.tab(TAB_STATUS));
        addView(mid);
        gap(c);
        LinearLayout st = stopRow(c, 48);
        stopIcon.setImageTintList(ColorStateList.valueOf(k.good));
        st.setPadding(28, 0, 28, 0);
        st.setBackground(CarStyle.round(k.card, 24));
        addView(st, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 112));
        gap(c);
        LinearLayout n = navRow(c, 80);
        n.setPadding(8, 4, 8, 4);
        n.setBackground(CarStyle.round(k.card, 24));
        addView(n);
    }

    // ------------------------------------------------------------------ Bausteine

    private LinearLayout speedRow(Context c, int size, int unitSize, int signSize) {
        LinearLayout r = row(c);
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(HORIZONTAL);
        v.setBaselineAligned(true);
        speed = text(c, size, k.text, true);
        speed.setLetterSpacing(-0.03f);
        v.addView(speed);
        TextView u = text(c, unitSize, k.dim, false);
        u.setText("km/h");
        u.setPadding(14, 0, 0, 0);
        v.addView(u);
        r.addView(v, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sign = new LimitSign(c);
        r.addView(sign, new LayoutParams(signSize, signSize));
        return r;
    }

    private LinearLayout stopRow(Context c, int iconSize) {
        LinearLayout r = row(c);
        if (iconSize > 0) {
            stopIcon = icon(c, R.drawable.hql_ph_map_pin, k.text);
            r.addView(stopIcon, new LayoutParams(iconSize, iconSize));
        }
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(VERTICAL);
        t.setPadding(iconSize > 0 ? 20 : 0, 0, 16, 0);
        stopTitle = text(c, 28, k.text, true);
        stopSub = text(c, 24, k.dim, false);
        for (TextView v : new TextView[]{stopTitle, stopSub}) {
            v.setSingleLine(true);
            v.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.addView(v);
        }
        r.addView(t, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stopKm = text(c, 28, k.text, true);
        r.addView(stopKm);
        r.setOnClickListener(v -> actions.tab(TAB_ROUTE));
        stop = r;
        return r;
    }

    private LinearLayout navRow(Context c, int h) {
        LinearLayout r = row(c);
        for (int i = 0; i < NAV.length; i++) {
            String name = NAV[i];
            ImageView b = new ImageView(c);
            b.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int pad = (h - 42) / 2;
            b.setPadding(0, pad, 0, pad);
            b.setContentDescription(label(name));
            b.setOnClickListener(v -> actions.go(name));
            nav[i] = b;
            r.addView(b, new LayoutParams(0, h, 1f));
        }
        return r;
    }

    static String label(String name) {
        switch (name) {
            case "aa":
                return Str.get(R.string.hql_col_map);
            case "car":
                return Str.get(R.string.hql_car);
            case "phone":
                return Str.get(R.string.hql_col_phone);
            case "radio":
                return Str.get(R.string.hql_col_media);
            case "companion":
                return Str.get(R.string.hql_col_assistant);
            default:
                return Str.get(R.string.hql_col_apps);
        }
    }

    private static int icon(String name, boolean on) {
        switch (name) {
            case "aa":
                return on ? R.drawable.hql_ph_navigation_arrow_fill : R.drawable.hql_ph_navigation_arrow;
            case "car":
                return on ? R.drawable.hql_ph_car_fill : R.drawable.hql_ph_car;
            case "phone":
                return on ? R.drawable.hql_ph_phone_fill : R.drawable.hql_ph_phone;
            case "radio":
                return on ? R.drawable.hql_ph_music_note_fill : R.drawable.hql_ph_music_note;
            case "companion":
                return on ? R.drawable.hql_ph_microphone_fill : R.drawable.hql_ph_microphone;
            default:
                return on ? R.drawable.hql_ph_squares_four_fill : R.drawable.hql_ph_squares_four;
        }
    }

    private static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private static TextView text(Context c, int size, int color, boolean medium) {
        TextView t = CarStyle.text(c, "", size, color);
        t.setIncludeFontPadding(false);
        t.setTypeface(medium ? CarKit.MEDIUM : CarKit.REGULAR, Typeface.NORMAL);
        // Ziffern gleich breit: das Tempo wackelt nicht.
        t.setFontFeatureSettings("tnum");
        return t;
    }

    static ImageView icon(Context c, int res, int color) {
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(color));
        return i;
    }

    private ImageView car(Context c, int res) {
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        i.setOnClickListener(v -> actions.tab(TAB_STATUS));
        i.setContentDescription(Str.get(R.string.hql_tab_status));
        return i;
    }

    private static View space(Context c) {
        return new View(c);
    }

    private View line(Context c) {
        View v = new View(c);
        v.setBackgroundColor(k.line);
        v.setLayoutParams(new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    /** Verteilt den freien Platz gleichmässig zwischen die Gruppen. */
    private void gap(Context c) {
        addView(space(c), new LayoutParams(1, 0, 1f));
    }

    private static View inset(View v, int side) {
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(side, 0, side, 0);
        v.setLayoutParams(lp);
        return v;
    }

    /** Balken von a bis b (0 bis 1), wahlweise mit einem Strich bei mark. */
    private static final class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int thick;
        private final int back;
        private final float mark;
        private final int markColor;
        private float a;
        private float b;
        private int color;

        Bar(Context c, int thick, int back, float mark, int markColor) {
            super(c);
            this.thick = thick;
            this.back = back;
            this.mark = mark;
            this.markColor = markColor;
        }

        void set(float from, float to, int c) {
            // Auf ganze Prozent: sonst zeichnet jedes Rauschen den Balken neu.
            float na = Math.round(from * 100) / 100f;
            float nb = Math.round(to * 100) / 100f;
            if (na == a && nb == b && c == color) return;
            a = na;
            b = nb;
            color = c;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth();
            float y = (getHeight() - thick) / 2f;
            float r = thick > 8 ? thick / 2f : 0;
            p.setColor(back);
            cv.drawRoundRect(0, y, w, y + thick, r, r, p);
            p.setColor(color);
            if (b > a) cv.drawRoundRect(a * w, y, b * w, y + thick, r, r, p);
            if (mark >= 0) {
                p.setColor(markColor);
                cv.drawRect(mark * w - 1, 0, mark * w + 1, getHeight(), p);
            }
        }
    }

    /** Verkehrszeichen mit dem Tempolimit; ohne bekanntes Limit leer. */
    private static final class LimitSign extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int limit = -1;

        LimitSign(Context c) {
            super(c);
        }

        void set(int l) {
            if (l == limit) return;
            limit = l;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            if (limit <= 0 && limit != RoadInfo.UNLIMITED) return;
            CarKit.limitSign(cv, getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) / 2f - 1, limit, 0, p);
        }
    }

    /** Für die Überschrift eines Panels: gross und in der Schrift der Gestaltung. */
    static TextView headline(Context c, String s) {
        TextView t = CarStyle.text(c, s, CarTheme.look() == Look.TEXT ? 48 : 44, CarTheme.colors().text);
        t.setTypeface(CarKit.HEADLINE);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    static FrameLayout.LayoutParams fill() {
        return CarStyle.match();
    }
}
