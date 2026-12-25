package com.headqlink.link;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Reiter „Mehr" der Handy-App: alles, was früher im Zahnrad-Menü und in den Reitern „Verbindung" und „Zuhause" lag, in
 * Gruppen mit dem aktuellen Stand rechts. Was eine Zeile auslöst, entscheidet HomeActivity (dieselben Nummern wie im
 * früheren Menü). Die Inhalte fürs Auto liegen auf einer Unterseite.
 */
final class PhoneMore {
    /** Seiten der App (HomeActivity.openPage), als eigene Nummern neben denen des Menüs. */
    static final int PAGE_CONNECTION = 100;
    static final int PAGE_HOME = 101;
    static final int LOOK = 102;
    private static final int CONTENT = 103;

    interface Host {
        void onMore(int id);

        /** Unterseite auf oder zu: Die Zurück-Taste gehört dann „Mehr". */
        void onMoreMoved();
    }

    /** Eine Zeile: Nummer, Symbol, Text und Stand (leer: keiner). */
    static final class Item {
        final int id;
        final int icon;
        final int label;
        final String value;

        Item(int id, int icon, int label, String value) {
            this.id = id;
            this.icon = icon;
            this.label = label;
            this.value = value;
        }
    }

    private final Activity act;
    private final Host host;
    private final ScrollView root;
    private final LinearLayout col;
    private boolean content;

    PhoneMore(Activity act, Host host) {
        this.act = act;
        this.host = host;
        PhoneCharts.use(act);
        root = new ScrollView(act);
        root.setFillViewport(true);
        col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        PhoneUi.pad(col);
        root.addView(col);
    }

    View view() {
        return root;
    }

    void show() {
        render();
    }

    /** Offene Unterseite. */
    boolean deep() {
        return content;
    }

    /** Zurück zur Übersicht; false, wenn sie schon zu sehen ist. */
    boolean back() {
        if (!content) return false;
        open(false);
        return true;
    }

    private void open(boolean c) {
        content = c;
        render();
        root.scrollTo(0, 0);
        host.onMoreMoved();
    }

    // ------------------------------------------------------------------ was wo steht

    static boolean extended(Config cfg) {
        return Config.MODE_AA_EXT.equals(cfg.mode());
    }

    static List<Item> home(Activity a) {
        List<Item> l = new ArrayList<>();
        l.add(new Item(PAGE_HOME, R.drawable.hql_ph_house, R.string.hql_ha_title,
                new HomeAssistant(a).configured() ? Str.get(R.string.hql_connected) : ""));
        return l;
    }

    static List<Item> car(Config cfg, boolean key) {
        List<Item> l = new ArrayList<>();
        if (extended(cfg)) {
            l.add(new Item(LOOK, R.drawable.hql_ph_squares_four, R.string.hql_look, Look.name(cfg.carLook())));
            l.add(new Item(CONTENT, R.drawable.hql_ph_television_simple, R.string.hql_more_content, ""));
        }
        l.add(new Item(22, R.drawable.hql_ph_microphone, R.string.hql_companion_menu, key ? "Claude" : ""));
        l.add(new Item(11, R.drawable.hql_ph_monitor_play, R.string.hql_sim_menu, ""));
        return l;
    }

    static List<Item> link(Activity a, Config cfg) {
        List<Item> l = new ArrayList<>();
        l.add(new Item(PAGE_CONNECTION, R.drawable.hql_ph_plugs, R.string.hql_tab_connection, Ui.linkTitle(cfg.linkMode())));
        l.add(new Item(7, R.drawable.hql_ln_shield, R.string.hql_req_title, ""));
        l.add(new Item(10, R.drawable.hql_ph_car, R.string.hql_cloud_menu,
                PhoneInsights.hasAccount(a) ? Str.get(R.string.hql_connected) : ""));
        l.add(new Item(15, R.drawable.hql_ph_navigation_arrow,
                MapsNavListener.granted(a) ? R.string.hql_maps_read_on : R.string.hql_maps_read, ""));
        l.add(new Item(6, R.drawable.hql_ph_gauge, R.string.hql_diagnostics, ""));
        l.add(new Item(24, R.drawable.hql_ph_warning, R.string.hql_issue_menu, ""));
        return l;
    }

    static List<Item> app(int sdk) {
        List<Item> l = new ArrayList<>();
        l.add(new Item(19, R.drawable.hql_ph_gear_six, R.string.hql_settings, ""));
        if (sdk >= 33) l.add(new Item(4, R.drawable.hql_ph_globe, R.string.hql_language, ""));
        if (sdk >= 26) l.add(new Item(8, 0, R.string.hql_w_add_widget, ""));
        if (sdk >= 33) l.add(new Item(9, 0, R.string.hql_w_add_tile, ""));
        l.add(new Item(18, 0, R.string.hql_backup_menu, ""));
        l.add(new Item(13, 0, R.string.hql_update_check, ""));
        l.add(new Item(17, 0, R.string.hql_terms_title, ""));
        l.add(new Item(21, 0, R.string.hql_about_menu, ""));
        return l;
    }

    /** Inhalte des erweiterten Modus: Listen, Ordner und Lesezeichen fürs Auto. */
    static List<Item> content() {
        List<Item> l = new ArrayList<>();
        l.add(new Item(2, R.drawable.hql_ph_television_simple, R.string.hql_tv_list, ""));
        l.add(new Item(3, R.drawable.hql_ph_radio, R.string.hql_radio_list, ""));
        l.add(new Item(23, R.drawable.hql_ph_music_note, R.string.hql_radio_favs, ""));
        l.add(new Item(20, R.drawable.hql_ph_monitor_play, R.string.hql_video_folder, ""));
        l.add(new Item(12, R.drawable.hql_ph_globe, R.string.hql_web_bookmarks, ""));
        l.add(new Item(14, R.drawable.hql_ph_game_controller, R.string.hql_nes_folder, ""));
        return l;
    }

    // ------------------------------------------------------------------ zeichnen

    private void render() {
        Config cfg = new Config(act);
        if (content && !extended(cfg)) content = false;
        col.removeAllViews();
        if (content) {
            col.addView(PhoneUi.backTitle(act, Str.get(R.string.hql_more_content), 16, this::back));
            group(null, content());
            return;
        }
        col.addView(PhoneUi.title(act, Str.get(R.string.hql_tab_more), 16));
        group(Str.get(R.string.hql_tab_home), home(act));
        group(Str.get(R.string.hql_more_car), car(cfg, ClaudeCompanion.hasKey(act)));
        group(Str.get(R.string.hql_tab_connection), link(act, cfg));
        group(Str.get(R.string.hql_menu_app), app(android.os.Build.VERSION.SDK_INT));
        TextView version = new TextView(act);
        version.setTextAppearance(R.style.HQL_Type_BodySmall);
        version.setTextColor(PhoneCharts.FAINT);
        version.setText(About.versionByline(act));
        version.setMinHeight(dp(48));
        version.setGravity(Gravity.CENTER_VERTICAL);
        version.setPadding(dp(16), 0, dp(16), 0);
        version.setOnClickListener(v -> host.onMore(21));
        col.addView(version);
    }

    private void group(String title, List<Item> items) {
        if (title != null) {
            TextView t = new TextView(act);
            t.setTextAppearance(R.style.HQL_Type_BodySmall);
            t.setTextColor(PhoneCharts.DIM);
            t.setText(title);
            t.setPadding(dp(16), 0, dp(16), dp(6));
            androidx.core.view.ViewCompat.setAccessibilityHeading(t, true);
            col.addView(t);
        }
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(act.getColor(R.color.hql_group));
        bg.setCornerRadius(dp(PhoneUi.RADIUS));
        box.setBackground(bg);
        box.setClipToOutline(true);
        boolean icons = false;
        for (Item i : items) icons |= i.icon != 0;
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                View line = new View(act);
                line.setBackgroundColor(PhoneCharts.GRID);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.max(1, dp(0.75f)));
                lp.setMarginStart(dp(icons ? 54 : 16));
                box.addView(line, lp);
            }
            box.addView(row(items.get(i), icons));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(22);
        col.addView(box, lp);
    }

    private View row(Item it, boolean icons) {
        LinearLayout r = new LinearLayout(act);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(54));
        r.setPadding(dp(16), dp(8), dp(12), dp(8));
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), null,
                new android.graphics.drawable.ColorDrawable(0xFFFFFFFF)));
        if (icons) {
            ImageView iv = new ImageView(act);
            if (it.icon != 0) iv.setImageResource(it.icon);
            iv.setImageTintList(ColorStateList.valueOf(PhoneCharts.TEXT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(24), dp(24));
            lp.setMarginEnd(dp(14));
            r.addView(iv, lp);
        }
        TextView t = new TextView(act);
        t.setTextAppearance(R.style.HQL_Type_BodyLarge);
        t.setTextColor(PhoneCharts.TEXT);
        t.setText(Str.get(it.label));
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!it.value.isEmpty()) {
            TextView v = new TextView(act);
            v.setTextAppearance(R.style.HQL_Type_BodyMedium);
            v.setTextColor(PhoneCharts.DIM);
            v.setText(it.value);
            v.setMaxWidth(dp(130));
            v.setGravity(Gravity.END);
            v.setPadding(dp(10), 0, 0, 0);
            r.addView(v);
        }
        ImageView go = new ImageView(act);
        go.setImageResource(R.drawable.ic_chevron_right);
        go.setImageTintList(ColorStateList.valueOf(PhoneCharts.FAINT));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(20), dp(20));
        glp.setMarginStart(dp(6));
        r.addView(go, glp);
        r.setOnClickListener(v -> {
            if (it.id == CONTENT) open(true);
            else host.onMore(it.id);
        });
        return r;
    }

    private int dp(float d) {
        return Math.round(d * act.getResources().getDisplayMetrics().density);
    }
}
