package com.headqlink.link;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Panel «Route» der neuen Oberfläche: ohne Ziel Sprache, gespeicherte und letzte Ziele; mit Ziel Ankunft, Akku am Ziel und
 * Ladestopps. Karte, Höhenprofil, Filter und Reisen bleiben im Reiter Route des Bereichs Auto («Details und Filter»).
 * Während der Fahrt wird nicht getippt, und es stehen höchstens drei Ziele zur Wahl.
 */
final class RouteSheet implements CarScreen {
    private static final long TICK_MS = 1000;
    private static final int MAX_MOVING = 3;
    private static final int MAX_PARKED = 4;

    private Host host;
    private Context c;
    private Look.Colors k;
    private FrameLayout root;
    private RoutePlanner planner;
    private final VoiceInput voice = new VoiceInput();
    private boolean destroyed;
    /** Treffer der letzten Suche, oder null. */
    private List<RoutePlanner.Place> found;
    private String status = "";
    private int search;
    /** Woraus die Ansicht gebaut ist; bleibt es gleich, ändern sich nur Texte. */
    private String built = "";

    private TextView statusView;
    private TextView eta;
    private TextView etaNote;
    private TextView soc;
    private TextView left;
    private TextView notice;
    private TextView[] traffic;
    private final List<TextView[]> stopViews = new ArrayList<>();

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
        planner = RoutePlanner.start(c);
        root = new FrameLayout(c);
        refresh();
        root.postDelayed(tick, TICK_MS);
        return root;
    }

    @Override
    public void destroy() {
        destroyed = true;
        search++;
        voice.stop();
        root.removeCallbacks(tick);
        // Der Planer läuft weiter: er gehört der Fahrt, nicht dem Panel.
    }

    @Override
    public boolean keepOnThemeChange() {
        return voice.listening();
    }

    private void refresh() {
        RoutePlanner.Plan p = planner.plan();
        boolean moving = host.moving();
        if (p != null && p.n > 1 && found == null && !voice.listening()) {
            planner.demoCharge();
            RouteInfo r = RouteInfo.read(p, planner.lastChargePlan(), planner.batteryKnown());
            String key = "route|" + moving + "|" + r.destination + "|" + r.stopsTitle + "|" + r.stops.size() + "|" + !r.notice.isEmpty()
                    + r.noticeWarn + r.trafficTitle.isEmpty() + r.trafficSerious;
            if (!key.equals(built)) {
                built = key;
                showRoute(r, moving);
            }
            fill(r);
            return;
        }
        RoutePlanner.Place dest = RoutePlanner.manualDestination();
        String key = "search|" + moving + "|" + (dest == null) + "|" + (found == null ? "" : System.identityHashCode(found));
        if (!key.equals(built)) {
            built = key;
            showSearch(moving, dest != null);
        }
        // Ein Ziel ohne Route: der Planer sagt, worauf er wartet.
        set(statusView, !status.isEmpty() ? status : dest != null && planner.status() != null ? planner.status() : "");
    }

    // ------------------------------------------------------------------ mit Ziel

    private void showRoute(RouteInfo r, boolean moving) {
        LinearLayout col = column();
        TextView d = text(34, k.text, true);
        d.setText(r.destination);
        oneLine(d);
        col.addView(d);
        LinearLayout f = row();
        f.setPadding(0, 16, 0, 0);
        eta = figure(f, R.string.hql_drive_arrival);
        soc = figure(f, R.string.hql_rt_soc);
        left = figure(f, R.string.hql_rt_left);
        col.addView(f);
        etaNote = text(24, k.dim, false);
        etaNote.setPadding(0, 8, 0, 0);
        oneLine(etaNote);
        col.addView(etaNote);
        notice = text(26, r.noticeWarn ? k.warn : k.dim, r.noticeWarn);
        notice.setPadding(0, 12, 0, 0);
        notice.setMaxLines(2);
        notice.setVisibility(r.notice.isEmpty() ? View.GONE : View.VISIBLE);
        col.addView(notice);
        traffic = null;
        if (!r.trafficTitle.isEmpty()) {
            LinearLayout t = row();
            t.setPadding(0, 10, 0, 0);
            traffic = item(t, R.drawable.hql_ph_warning, r.trafficSerious ? k.warn : k.dim);
            col.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 98));
        }
        stopViews.clear();
        if (!r.stopsTitle.isEmpty()) {
            TextView t = text(24, k.dim, false);
            t.setText(r.stopsTitle);
            t.setPadding(0, 22, 0, 4);
            col.addView(t);
        }
        for (int i = 0; i < r.stops.size(); i++) {
            if (i > 0) col.addView(line());
            LinearLayout s = row();
            stopViews.add(item(s, R.drawable.hql_ph_charging_station, k.accent));
            col.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 88));
        }
        col.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
        LinearLayout a = row();
        a.addView(button(R.string.hql_rt_start, R.drawable.hql_ph_navigation_arrow_fill, true, true, v -> startMaps()), weight());
        col.addView(a);
        LinearLayout b = row();
        b.setPadding(0, 12, 0, 0);
        b.addView(button(R.string.hql_route_end, 0, false, true, v -> {
            RoutePlanner.endRoute("Panel Route");
            refresh();
        }), weight());
        b.addView(new View(c), new LinearLayout.LayoutParams(12, 1));
        b.addView(button(R.string.hql_rt_details, 0, false, !moving, v -> details(false)), weight());
        col.addView(b);
        swap(col);
    }

    /** Symbol, Name mit Zusatz und Kilometer in einer Zeile. */
    private TextView[] item(LinearLayout to, int icon, int color) {
        to.addView(CarColumn.icon(c, icon, color), new LinearLayout.LayoutParams(44, 44));
        TextView n = text(28, k.text, true);
        TextView sub = text(24, k.dim, false);
        TextView km = text(28, k.text, true);
        to.addView(twoLines(n, sub), weight());
        to.addView(km);
        return new TextView[]{n, sub, km};
    }

    private void fill(RouteInfo r) {
        if (traffic != null) {
            set(traffic[0], r.trafficTitle);
            set(traffic[1], r.trafficDetail);
            set(traffic[2], r.trafficKm);
        }
        set(eta, r.eta);
        set(etaNote, r.etaNote);
        set(soc, r.soc);
        soc.setTextColor(r.socLow ? k.warn : k.text);
        set(left, r.left);
        set(notice, r.notice);
        for (int i = 0; i < stopViews.size() && i < r.stops.size(); i++) {
            RouteInfo.Stop s = r.stops.get(i);
            set(stopViews.get(i)[0], s.name);
            set(stopViews.get(i)[1], s.detail);
            set(stopViews.get(i)[2], s.km);
        }
    }

    /** Wie «Mit Google Maps navigieren» im Reiter Route: mit den Ladestopps, die noch vor uns liegen. */
    private void startMaps() {
        RoutePlanner.Plan p = planner.plan();
        if (p == null) return;
        ChargePlanner.Result cp = planner.lastChargePlan();
        if ((cp != null && cp.next() != null) || p.multi()) RoutePlanner.navigateWithStops(c, p, cp);
        else NavApps.go(c, p.destLat, p.destLon);
        host.open("aa");
    }

    private void details(boolean typing) {
        RouteTab.searchOnOpen = typing;
        CarHubScreen.selectTab(CarColumn.TAB_ROUTE);
        host.open("car");
    }

    // ------------------------------------------------------------------ ohne Ziel

    private void showSearch(boolean moving, boolean waiting) {
        LinearLayout col = column();
        col.addView(button(R.string.hql_rt_say, R.drawable.hql_ph_microphone_fill, true, true, v -> listen()),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 104));
        statusView = text(26, k.dim, false);
        statusView.setPadding(4, 14, 4, 0);
        statusView.setMaxLines(3);
        col.addView(statusView);
        int max = moving ? MAX_MOVING : MAX_PARKED;
        if (found != null) {
            for (int i = 0; i < found.size() && i < max; i++) {
                RoutePlanner.Place pl = found.get(i);
                if (i > 0) col.addView(line());
                col.addView(place(R.drawable.hql_ph_map_pin, pl.name, pl.detail, km(pl), v -> go(pl)), itemLp());
            }
        } else {
            List<SavedPlaces.Saved> saved = SavedPlaces.parse(new Config(c).savedPlaces());
            LinearLayout quick = row();
            quick.setPadding(0, 14, 0, 6);
            for (String tag : new String[]{SavedPlaces.HOME, SavedPlaces.WORK}) {
                SavedPlaces.Saved s = SavedPlaces.tagged(saved, tag);
                if (s == null) continue;
                if (quick.getChildCount() > 0) quick.addView(new View(c), new LinearLayout.LayoutParams(12, 1));
                quick.addView(button(SavedPlaces.HOME.equals(tag) ? R.string.hql_pl_home : R.string.hql_pl_work,
                        0, false, true, v -> go(s)), weight());
            }
            if (quick.getChildCount() > 0) col.addView(quick);
            int n = 0;
            for (SavedPlaces.Saved s : saved) {
                if (!s.tag.isEmpty() || n >= max) continue;
                if (n++ > 0) col.addView(line());
                col.addView(place(R.drawable.hql_ph_map_pin, s.name, s.detail, km(s.place()), v -> go(s)), itemLp());
            }
            for (RoutePlanner.Place pl : PlaceSearch.recents(new Config(c).recentPlaces())) {
                if (n >= max) break;
                if (known(saved, pl)) continue;
                if (n++ > 0) col.addView(line());
                col.addView(place(R.drawable.hql_ph_path, pl.name, pl.detail, km(pl), v -> go(pl)), itemLp());
            }
        }
        col.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
        if (moving) {
            TextView t = text(24, k.dim, false);
            t.setText(Str.get(R.string.hql_rt_type_parked));
            t.setPadding(4, 0, 4, 12);
            t.setMaxLines(2);
            col.addView(t);
        }
        LinearLayout b = row();
        if (found != null) {
            b.addView(button(R.string.hql_back, 0, false, true, v -> {
                found = null;
                status = "";
                refresh();
            }), weight());
        } else if (waiting) {
            b.addView(button(R.string.hql_route_end, 0, false, true, v -> {
                RoutePlanner.endRoute("Panel Route");
                refresh();
            }), weight());
        } else {
            b.addView(button(R.string.hql_rt_type, 0, false, !moving, v -> details(true)), weight());
        }
        b.addView(new View(c), new LinearLayout.LayoutParams(12, 1));
        b.addView(button(R.string.hql_rt_details, 0, false, !moving, v -> details(false)), weight());
        col.addView(b);
        swap(col);
    }

    private static boolean known(List<SavedPlaces.Saved> saved, RoutePlanner.Place pl) {
        for (SavedPlaces.Saved s : saved) if (RoadInfo.dist(s.lat, s.lon, pl.lat, pl.lon) < SavedPlaces.SAME_M) return true;
        return false;
    }

    private void listen() {
        if (voice.listening()) {
            voice.stop();
            say("");
            return;
        }
        search++;
        found = null;
        voice.start(c, new VoiceInput.Listener() {
            @Override
            public void onStatus(String text) {
                say(text);
            }

            @Override
            public void onText(String text) {
                find(text);
            }

            @Override
            public void onFailed(String message) {
                say(message);
            }
        });
    }

    private void say(String text) {
        if (destroyed) return;
        status = text;
        refresh();
    }

    /** Ein gespeichertes Ziel beim Namen startet sofort; sonst stehen die Treffer zur Wahl. */
    private void find(String q) {
        if (destroyed) return;
        SavedPlaces.Saved s = RouteInfo.spoken(SavedPlaces.parse(new Config(c).savedPlaces()), q, Str.get(R.string.hql_pl_home),
                Str.get(R.string.hql_pl_work), Str.get(R.string.hql_rt_home_say));
        if (s != null) {
            go(s);
            return;
        }
        L.i("Route: Ziel gesprochen"); // ohne den Text: das Protokoll wird exportiert
        say(Str.get(R.string.hql_searching));
        int my = ++search;
        double[] pos = planner.position();
        new Thread(() -> {
            List<RoutePlanner.Place> f;
            String note = "";
            try {
                f = DemoMode.active() && !DemoMode.live() ? DemoMode.searchResults(q) : PlaceSearch.search(c, q, pos[0], pos[1]);
                if (f.isEmpty()) f = RoutePlanner.search(q, pos[0], pos[1]);
            } catch (Exception e) {
                L.w("Route: Suche fehlgeschlagen: " + Http.safeError(e));
                f = new ArrayList<>();
                note = Str.get(R.string.hql_rt_search_failed);
            }
            List<RoutePlanner.Place> r = f;
            String n = !note.isEmpty() ? note : r.isEmpty() ? Str.get(R.string.hql_no_results) : "«" + q + "»";
            host.post(() -> {
                if (destroyed || my != search) return;
                found = r.isEmpty() ? null : r;
                say(n);
            });
        }, "route-sheet-search").start();
    }

    private void go(RoutePlanner.Place pl) {
        Config cfg = new Config(c);
        cfg.setRecentPlaces(PlaceSearch.remember(cfg.recentPlaces(), pl));
        start(pl, null, false);
    }

    private void go(SavedPlaces.Saved s) {
        start(s.place(), s.via, s.roundTrip);
    }

    private void start(RoutePlanner.Place pl, List<RoutePlanner.Place> via, boolean round) {
        L.i("Route: Ziel im Panel gewählt");
        search++;
        voice.stop();
        found = null;
        status = "";
        RoutePlanner.setTrip(pl, via, round);
        built = "";
        refresh();
    }

    private String km(RoutePlanner.Place pl) {
        double[] pos = planner.position();
        if (Double.isNaN(pos[0])) return "";
        double d = RoadInfo.dist(pos[0], pos[1], pl.lat, pl.lon) / 1000;
        return String.format(java.util.Locale.getDefault(), d < 10 ? "%.1f km" : "%.0f km", d);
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

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private static LinearLayout.LayoutParams itemLp() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 92);
    }

    private TextView figure(LinearLayout to, int label) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        TextView n = text(52, k.text, true);
        n.setIncludeFontPadding(false);
        oneLine(n);
        TextView l = text(24, k.dim, false);
        l.setText(Str.get(label));
        oneLine(l);
        v.addView(n);
        v.addView(l);
        to.addView(v, weight());
        return n;
    }

    private View twoLines(TextView a, TextView b) {
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(20, 0, 16, 0);
        for (TextView v : new TextView[]{a, b}) {
            v.setIncludeFontPadding(false);
            oneLine(v);
            t.addView(v);
        }
        return t;
    }

    private View place(int icon, String name, String detail, String km, View.OnClickListener on) {
        LinearLayout r = row();
        r.addView(CarColumn.icon(c, icon, k.dim), new LinearLayout.LayoutParams(40, 40));
        TextView n = text(28, k.text, true);
        n.setText(name);
        TextView d = text(24, k.dim, false);
        d.setText(detail);
        d.setVisibility(detail == null || detail.isEmpty() ? View.GONE : View.VISIBLE);
        r.addView(twoLines(n, d), weight());
        TextView t = text(26, k.dim, false);
        t.setText(km);
        r.addView(t);
        r.setOnClickListener(on);
        return r;
    }

    private View button(int label, int icon, boolean primary, boolean enabled, View.OnClickListener on) {
        LinearLayout b = row();
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(84);
        b.setPadding(24, 0, 24, 0);
        int fg = primary ? k.onPrimary : enabled ? k.text : k.dim;
        if (icon != 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(36, 36);
            lp.rightMargin = 14;
            b.addView(CarColumn.icon(c, icon, fg), lp);
        }
        TextView t = text(28, fg, true);
        t.setText(Str.get(label));
        oneLine(t);
        b.addView(t);
        int radius = CarTheme.look() == Look.BOLD ? 42 : 20;
        // Gesperrt: nur die Umrisslinie, damit der Unterschied nicht allein an der Farbe hängt.
        b.setBackground(primary ? CarStyle.round(k.primary, radius) : enabled ? CarStyle.round(k.card, radius)
                : CarKit.outlined(k.sheet, k.line, radius));
        b.setEnabled(enabled);
        b.setContentDescription(Str.get(label));
        if (enabled) b.setOnClickListener(on);
        return b;
    }

    private static void set(TextView t, String s) {
        if (t != null && !s.contentEquals(t.getText())) t.setText(s);
    }
}
