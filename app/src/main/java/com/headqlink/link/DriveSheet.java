package com.headqlink.link;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Panel «Fahranalyse» der neuen Oberfläche. Während der Fahrt: ein kurzer Tipp und drei Zahlen. Im Stand: wohin die Energie
 * ging, der Vergleich mit den letzten eigenen Fahrten und Tipps mit geschätzter Ersparnis. Leistungskurve, Wind, Kosten
 * gegenüber Benzin und CO₂ bleiben im Reiter Effizienz des Bereichs Auto («Alle Werte»). Geschätztes trägt ein ≈.
 */
final class DriveSheet implements CarScreen {
    static final int TRIP = 0;
    static final int COMPARE = 1;
    static final int TIPS = 2;
    private static final int[] TABS = {R.string.hql_dr_tab_trip, R.string.hql_dr_tab_compare, R.string.hql_dr_tab_tips};
    private static final int[] PARTS = {R.string.hql_air, R.string.hql_rolling, R.string.hql_climbs, R.string.hql_acceleration,
            R.string.hql_hvac, R.string.hql_electronics};
    private static final long TICK_MS = 1000;
    /** So lange bleibt ein Tipp während der Fahrt mindestens stehen. */
    private static final long TIP_HOLD_MS = 30_000;
    /** Ab hier zählt die laufende Fahrt; vorher die letzte gespeicherte. */
    private static final double LIVE_KM = 1;
    private static final int MAX_ROWS = 5;
    private static final int TRIPS_READ = 20;

    /** Offene Seite im Stand; bleibt beim Wechsel von Tag und Nacht. */
    static int page = TRIP;
    /** Nur für die Vorschau: eine Strecke für die laufende Fahrt, die der Vorführmodus nicht hat. */
    static List<double[]> previewTrack;

    private Host host;
    private Context c;
    private Look.Colors k;
    private FrameLayout root;
    private CarSensors sensors;
    private Config cfg;
    private boolean destroyed;
    private List<TripLog.Trip> trips;
    private String built = "";
    private int tip = -1;
    private long tipAtMs;

    // Die Fahrt, um die es geht (read).
    private final EnergyBreakdown model = new EnergyBreakdown();
    private final EnergyBreakdown split = new EnergyBreakdown();
    private boolean live;
    private boolean hasTrip;
    private boolean hasSplit;
    private boolean real;
    private long startMs;
    private double km;
    private double kwh100;
    private double tempC;
    private double cost;
    private int smooth;

    private TextView use;
    private TextView back;
    private TextView style;
    private TextView note;
    private TextView tipView;
    private final List<TextView> partValues = new ArrayList<>();
    private final List<Bar> partBars = new ArrayList<>();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            refresh();
            root.postDelayed(this, TICK_MS);
        }
    };

    @Override
    public View create(Host h) {
        host = h;
        c = h.context();
        k = CarTheme.colors();
        cfg = new Config(c);
        sensors = CarSensors.start(c);
        root = new FrameLayout(c);
        if (DemoMode.active()) {
            trips = TripLog.recent(c, TRIPS_READ);
        } else {
            new Thread(() -> {
                List<TripLog.Trip> t = TripLog.recent(c, TRIPS_READ);
                host.post(() -> {
                    if (destroyed) return;
                    trips = t;
                    built = "";
                    refresh();
                });
            }, "drive-sheet-trips").start();
        }
        refresh();
        root.postDelayed(tick, TICK_MS);
        return root;
    }

    @Override
    public void destroy() {
        destroyed = true;
        root.removeCallbacks(tick);
        CarSensors.stop();
    }

    // ------------------------------------------------------------------ Daten

    private void read(CarSensors.Snapshot s) {
        live = s.tripKmEnergy >= LIVE_KM;
        hasTrip = hasSplit = real = false;
        kwh100 = cost = Double.NaN;
        smooth = -1;
        if (live) {
            CarCloud.Snapshot cloud = CarCloud.car();
            sensors.tripBreakdown(model);
            LiveEnergy e = LiveEnergy.of(s.tripKwh, s.tripKmEnergy, TripLog.liveReal(cloud), TripLog.liveFuelUsedL(cloud));
            e.fit(model, e.real ? CarCloud.tripSplit(c, TripLog.liveStartMs()) : null, split);
            hasTrip = true;
            hasSplit = split.consumed() >= 0.05;
            real = e.real;
            startMs = TripLog.liveStartMs();
            km = s.tripKmEnergy;
            kwh100 = e.totalKwh() / km * 100;
            tempC = s.tempC;
            cost = e.cost(cfg.electricityPrice(), cfg.fuelPrice());
            smooth = s.smoothScore;
            return;
        }
        TripLog.Trip t = last();
        if (t == null) return;
        List<CloudHistory.Trip> history = CarCloud.history();
        hasTrip = true;
        startMs = t.startMs;
        km = t.km;
        kwh100 = TripStats.comparableKwhPer100(t, history);
        real = TripStats.source(t, history) != TripStats.Source.ESTIMATED;
        tempC = t.tempC;
        cost = TripStats.cost(t, history, cfg.electricityPrice(), cfg.fuelPrice());
        smooth = t.smooth;
        if (t.energy != null) {
            model.fromArray(t.energy);
            split.fitTo(model, kwh100 * km / 100);
            hasSplit = split.consumed() >= 0.05;
        }
    }

    /** Die letzte gespeicherte Fahrt, die lang genug ist, oder null. */
    private TripLog.Trip last() {
        if (trips != null) for (TripLog.Trip t : trips) if (t.km >= DriveReview.MIN_KM) return t;
        return null;
    }

    private List<double[]> track() {
        if (previewTrack != null) return previewTrack;
        if (live) return TripLog.liveTrack();
        TripLog.Trip t = last();
        return t == null ? null : Arrays.asList(t.track);
    }

    private void refresh() {
        CarSensors.Snapshot s = sensors.snapshot();
        read(s);
        boolean moving = host.moving();
        String key = moving + "|" + page + "|" + live + hasTrip + hasSplit + "|" + (trips == null);
        // Vergleich und Tipps zeigen eine fertige Rechnung; sie wird nur beim Öffnen gemacht.
        if (!key.equals(built)) {
            built = key;
            use = back = style = note = tipView = null;
            partValues.clear();
            partBars.clear();
            if (moving) showMoving();
            else showParked();
        }
        fill(s);
    }

    // ------------------------------------------------------------------ während der Fahrt

    private void showMoving() {
        LinearLayout col = column();
        TextView l = text(26, k.dim, false);
        l.setText(Str.get(R.string.hql_tip));
        col.addView(l);
        tipView = text(40, k.text, true);
        tipView.setTypeface(CarKit.HEADLINE);
        tipView.setMaxLines(3);
        tipView.setPadding(0, 4, 0, 0);
        col.addView(tipView);
        View line = line();
        col.addView(space(32));
        col.addView(line);
        col.addView(space(28));
        figures(col);
        col.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
        TextView p = text(26, k.dim, false);
        p.setText(Str.get(R.string.hql_dr_parked));
        p.setMaxLines(2);
        col.addView(p);
        swap(col);
    }

    private static int liveText(int kind) {
        switch (kind) {
            case EcoTip.SLOWER:
                return R.string.hql_dr_live_slower;
            case EcoTip.GENTLER:
                return R.string.hql_dr_live_gentler;
            case EcoTip.CLIMATE:
                return R.string.hql_dr_live_climate;
            case EcoTip.REGEN:
                return R.string.hql_dr_live_regen;
            default:
                return R.string.hql_dr_live_steady;
        }
    }

    // ------------------------------------------------------------------ im Stand

    private void showParked() {
        LinearLayout col = column();
        LinearLayout tabs = row();
        for (int i = 0; i < TABS.length; i++) tabs.addView(tab(i), weight());
        col.addView(tabs);
        col.addView(line());
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 20, 0, 0);
        if (!hasTrip) {
            TextView t = text(30, k.text, false);
            t.setText(trips == null ? "" : Str.get(R.string.hql_dr_none));
            t.setMaxLines(4);
            body.addView(t);
        } else if (page == COMPARE) {
            showCompare(body);
        } else if (page == TIPS) {
            showTips(body);
        } else {
            showTrip(body);
        }
        col.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        col.addView(space(16));
        LinearLayout b = row();
        b.addView(button(R.string.hql_dr_all_trips, v -> car(CarColumn.TAB_TRIPS)), new LinearLayout.LayoutParams(0, 84, 1f));
        b.addView(new View(c), new LinearLayout.LayoutParams(12, 1));
        b.addView(button(R.string.hql_dr_all_values, v -> car(CarColumn.TAB_EFFICIENCY)), new LinearLayout.LayoutParams(0, 84, 1f));
        col.addView(b);
        swap(col);
    }

    private void car(int tab) {
        CarHubScreen.selectTab(tab);
        host.open("car");
    }

    private View tab(int i) {
        boolean on = i == page;
        FrameLayout f = new FrameLayout(c);
        TextView t = text(28, on ? k.text : k.dim, on);
        t.setText(Str.get(TABS[i]));
        t.setGravity(Gravity.CENTER);
        oneLine(t);
        f.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 80));
        if (on) {
            View u = new View(c);
            u.setBackgroundColor(k.accent);
            f.addView(u, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 4, Gravity.BOTTOM));
        }
        f.setSelected(on);
        f.setOnClickListener(v -> {
            page = i;
            refresh();
        });
        return f;
    }

    private void showTrip(LinearLayout to) {
        figures(to);
        if (!hasSplit) {
            TextView t = text(26, k.dim, false);
            t.setText(Str.get(R.string.hql_dr_no_split));
            t.setPadding(0, 20, 0, 0);
            t.setMaxLines(3);
            to.addView(t);
            return;
        }
        to.addView(space(16));
        for (int i = 0; i <= PARTS.length; i++) {
            LinearLayout r = row();
            TextView n = text(26, k.text, false);
            n.setText(Str.get(i < PARTS.length ? PARTS[i] : R.string.hql_recovered));
            oneLine(n);
            r.addView(n, new LinearLayout.LayoutParams(250, ViewGroup.LayoutParams.WRAP_CONTENT));
            Bar b = new Bar(c, i < PARTS.length ? k.accent : k.dim, k.line);
            r.addView(b, new LinearLayout.LayoutParams(0, 16, 1f));
            partBars.add(b);
            TextView v = text(26, k.text, false);
            v.setGravity(Gravity.END);
            oneLine(v);
            partValues.add(v);
            r.addView(v, new LinearLayout.LayoutParams(170, ViewGroup.LayoutParams.WRAP_CONTENT));
            to.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
    }

    private void showCompare(LinearLayout to) {
        List<DriveReview.Row> old = DriveReview.rows(trips == null ? new ArrayList<>() : trips, CarCloud.history(), startMs, TRIPS_READ);
        double avg = DriveReview.average(old);
        TextView head = text(34, k.text, true);
        head.setMaxLines(2);
        to.addView(head);
        if (old.isEmpty()) {
            head.setText(Str.get(R.string.hql_dr_no_compare));
            return;
        }
        int d = DriveReview.diffPct(kwh100, avg);
        head.setText(d == 0 ? Str.get(R.string.hql_dr_same) : Str.get(d < 0 ? R.string.hql_dr_less : R.string.hql_dr_more, Math.abs(d)));
        TextView sub = text(26, k.dim, false);
        sub.setText(Str.get(R.string.hql_dr_average, old.size(), num(avg, 1, DriveReview.anyEstimated(old))));
        sub.setMaxLines(2);
        sub.setPadding(0, 4, 0, 8);
        to.addView(sub);
        List<DriveReview.Row> rows = new ArrayList<>();
        rows.add(new DriveReview.Row(startMs, km, kwh100, !real, true));
        rows.addAll(old.subList(0, Math.min(MAX_ROWS, old.size())));
        double max = avg;
        for (DriveReview.Row r : rows) max = Math.max(max, r.kwh100);
        SimpleDateFormat day = new SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdM"),
                Locale.getDefault());
        for (DriveReview.Row r : rows) {
            LinearLayout l = row();
            TextView n = text(26, k.text, r.current);
            n.setText(r.current ? Str.get(live ? R.string.hql_dr_this : R.string.hql_dr_last)
                    : day.format(new Date(r.startMs)) + " · " + num(r.km, 0, false) + " km");
            oneLine(n);
            l.addView(n, new LinearLayout.LayoutParams(280, ViewGroup.LayoutParams.WRAP_CONTENT));
            Bar b = new Bar(c, r.current ? k.accent : k.dim, 0);
            b.set(r.kwh100 / max);
            b.mark(avg / max, k.text);
            l.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            TextView v = text(28, k.text, r.current);
            v.setText(num(r.kwh100, 1, r.estimated));
            v.setGravity(Gravity.END);
            l.addView(v, new LinearLayout.LayoutParams(130, ViewGroup.LayoutParams.WRAP_CONTENT));
            to.addView(l, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 56));
        }
    }

    private void showTips(LinearLayout to) {
        List<DriveReview.Tip> tips = DriveReview.tips(hasSplit ? split : null, track(), tempC);
        if (tips.isEmpty()) {
            TextView t = text(34, k.text, true);
            t.setText(Str.get(hasSplit ? R.string.hql_dr_tips_none : R.string.hql_dr_no_split));
            t.setMaxLines(4);
            to.addView(t);
            return;
        }
        double price = cfg.electricityPrice();
        for (int i = 0; i < tips.size(); i++) {
            DriveReview.Tip t = tips.get(i);
            if (i > 0) to.addView(line());
            LinearLayout r = row();
            LinearLayout l = new LinearLayout(c);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setPadding(0, 0, 24, 0);
            TextView n = text(30, k.text, true);
            n.setText(Str.get(t.kind == EcoTip.SLOWER ? R.string.hql_dr_slower : t.kind == EcoTip.GENTLER ? R.string.hql_dr_gentler
                    : R.string.hql_dr_climate));
            oneLine(n);
            TextView w = text(24, k.dim, false);
            w.setText(t.kind == EcoTip.SLOWER ? Str.get(R.string.hql_dr_slower_why, Math.max(1, (int) Math.round(t.minutes)))
                    : Str.get(t.kind == EcoTip.GENTLER ? R.string.hql_dr_gentler_why : R.string.hql_dr_climate_why));
            w.setMaxLines(2);
            l.addView(n);
            l.addView(w);
            r.addView(l, weight());
            LinearLayout e = new LinearLayout(c);
            e.setOrientation(LinearLayout.VERTICAL);
            TextView a = text(32, k.text, true);
            a.setText(num(t.kwh, 2, true) + " kWh");
            a.setGravity(Gravity.END);
            TextView m = text(24, k.dim, false);
            m.setText("≈ " + Money.format(t.kwh * price));
            m.setGravity(Gravity.END);
            e.addView(a);
            e.addView(m);
            r.addView(e);
            to.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 124));
        }
        TextView b = text(24, k.dim, false);
        b.setText(Str.get(live ? R.string.hql_dr_basis_this : R.string.hql_dr_basis_last, num(km, 0, false))
                + (tips.size() > 1 ? " " + Str.get(R.string.hql_dr_no_sum) : ""));
        b.setPadding(0, 12, 0, 0);
        b.setMaxLines(2);
        to.addView(b);
    }

    // ------------------------------------------------------------------ Werte

    private void figures(LinearLayout to) {
        LinearLayout f = row();
        use = figure(f, "kWh/100 km");
        back = figure(f, Str.get(R.string.hql_recovered));
        style = figure(f, Str.get(R.string.hql_dr_style));
        to.addView(f);
        note = text(24, k.dim, false);
        note.setPadding(0, 8, 0, 0);
        oneLine(note);
        to.addView(note);
    }

    private void fill(CarSensors.Snapshot s) {
        set(use, hasTrip ? num(kwh100, 1, !real) : "–");
        double r = hasSplit ? DriveReview.recoveredPct(split) : Double.NaN;
        // Mit geschütztem Abstand, damit Zahl und Zeichen zusammenbleiben.
        set(back, Double.isNaN(r) ? "–" : num(r, 0, true) + "\u00A0%");
        set(style, smooth < 0 ? "–" : String.valueOf(smooth));
        if (note != null) {
            String n = !hasTrip ? "" : Str.get(live ? R.string.hql_dr_this : R.string.hql_dr_last) + " · " + num(km, 1, false) + " km";
            if (hasTrip && !Double.isNaN(cost)) n += " · " + (real ? "" : "≈ ") + Money.format(cost);
            if (hasTrip) n += " · " + Str.get(real ? R.string.hql_dr_from_car : R.string.hql_dr_estimated);
            set(note, n);
        }
        if (tipView != null) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (tip < 0 || now - tipAtMs >= TIP_HOLD_MS) {
                int t = DriveReview.liveTip(s.gpsLive(), s.speedKmh, s.headwindKmh, s.tempC, live && hasSplit ? split : null);
                if (t != tip) tipAtMs = now;
                tip = t;
            }
            set(tipView, Str.get(liveText(tip)));
        }
        if (partBars.isEmpty()) return;
        double max = split.recovered();
        for (int i = 0; i < EnergyBreakdown.PARTS; i++) max = Math.max(max, split.part(i));
        for (int i = 0; i < partBars.size(); i++) {
            boolean rec = i == EnergyBreakdown.PARTS;
            double v = rec ? split.recovered() : split.part(i);
            partBars.get(i).set(max > 0 ? v / max : 0);
            set(partValues.get(i), "≈ " + (rec ? "−" : "") + num(v, 2, false) + " kWh");
        }
    }

    private static String num(double v, int decimals, boolean estimated) {
        if (Double.isNaN(v)) return "–";
        return (estimated ? "≈ " : "") + String.format(Locale.getDefault(), "%." + decimals + "f", v);
    }

    /** Ein waagrechter Balken ab null, bei Bedarf mit einer Marke für den Schnitt. */
    private static final class Bar extends View {
        private static final float THICK = 16;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int color;
        private final int track;
        private double part;
        private double mark = Double.NaN;
        private int markColor;

        Bar(Context c, int color, int track) {
            super(c);
            this.color = color;
            this.track = track;
        }

        void set(double v) {
            part = Math.max(0, Math.min(1, v));
            invalidate();
        }

        void mark(double at, int color) {
            mark = at;
            markColor = color;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float y = getHeight() / 2f;
            if (track != 0) {
                p.setColor(track);
                cv.drawRect(0, y - 0.5f, getWidth(), y + 0.5f, p);
            }
            float w = (float) (part * getWidth());
            if (part > 0) {
                w = Math.max(w, 3);
                p.setColor(color);
                float r = Math.min(4, w / 2);
                cv.drawRoundRect(0, y - THICK / 2, w, y + THICK / 2, r, r, p);
                // Der Anfang liegt an der Nulllinie an und bleibt eckig.
                cv.drawRect(0, y - THICK / 2, w - r, y + THICK / 2, p);
            }
            if (!Double.isNaN(mark)) {
                float x = Math.min(getWidth() - 3, (float) (mark * getWidth()));
                p.setColor(markColor);
                cv.drawRect(x, 0, x + 2, getHeight(), p);
            }
        }
    }

    // ------------------------------------------------------------------ Bausteine

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(40, 4, 40, 28);
        return col;
    }

    private void swap(View v) {
        root.removeAllViews();
        root.addView(v, CarStyle.match());
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView text(int size, int color, boolean medium) {
        TextView t = CarStyle.text(c, "", size, color);
        t.setTypeface(medium ? CarKit.MEDIUM : CarKit.REGULAR, Typeface.NORMAL);
        t.setFontFeatureSettings("tnum");
        return t;
    }

    private static void oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
    }

    private View line() {
        View v = new View(c);
        v.setBackgroundColor(k.line);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    private View space(int h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, h));
        return v;
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private TextView figure(LinearLayout to, String label) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        TextView n = text(52, k.text, true);
        n.setIncludeFontPadding(false);
        oneLine(n);
        TextView l = text(24, k.dim, false);
        l.setText(label);
        oneLine(l);
        v.addView(n);
        v.addView(l);
        to.addView(v, weight());
        return n;
    }

    private View button(int label, View.OnClickListener on) {
        TextView t = text(28, k.text, true);
        t.setText(Str.get(label));
        t.setGravity(Gravity.CENTER);
        t.setPadding(24, 0, 24, 0);
        oneLine(t);
        t.setBackground(CarStyle.round(k.card, CarTheme.look() == Look.BOLD ? 42 : 20));
        t.setOnClickListener(on);
        return t;
    }

    private static void set(TextView t, String s) {
        if (t != null && !s.contentEquals(t.getText())) t.setText(s);
    }
}
