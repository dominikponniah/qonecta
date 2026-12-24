package com.headqlink.link;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;

import java.util.List;

/**
 * «Apps» der neuen Oberfläche: oben, was auch während der Fahrt geht, darunter, was erst im Stand öffnet. Reihenfolge und
 * Auswahl folgen den gewählten Tasten der klassischen Leiste nicht: hier ist alles erreichbar.
 */
final class AppsSheet implements CarScreen {
    static final String[] ALWAYS = {"trips", "gauges", "efficiency", "home", "radio", "guide"};
    static final String[] PARKED = {"web", "tv", "videos", "photos", "games", "karaoke", "settings"};
    private static final int COLUMNS = 4;

    @Override
    public View create(Host h) {
        Context c = h.context();
        Look.Colors k = CarTheme.colors();
        boolean moving = h.moving();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(32, 4, 32, 24);
        grid(c, col, java.util.Arrays.asList(ALWAYS), h, k, true);
        View line = new View(c);
        line.setBackgroundColor(k.line);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        llp.setMargins(8, 16, 8, 16);
        col.addView(line, llp);
        TextView t = CarStyle.text(c, Str.get(moving ? R.string.hql_col_parked_wait : R.string.hql_col_parked), 24, k.dim);
        t.setPadding(8, 0, 8, 4);
        col.addView(t);
        grid(c, col, java.util.Arrays.asList(PARKED), h, k, !moving);
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(col);
        return sv;
    }

    private static void grid(Context c, LinearLayout to, List<String> names, Host h, Look.Colors k, boolean enabled) {
        LinearLayout row = null;
        for (int i = 0; i < names.size() || i % COLUMNS != 0; i++) {
            if (i % COLUMNS == 0) {
                row = new LinearLayout(c);
                to.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 140));
            }
            View v = i < names.size() ? item(c, names.get(i), h, k, enabled) : new View(c);
            row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
    }

    private static View item(Context c, String name, Host h, Look.Colors k, boolean enabled) {
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        int color = enabled ? k.text : k.dim;
        ImageView i = CarColumn.icon(c, icon(name), color);
        b.addView(i, new LinearLayout.LayoutParams(54, 54));
        TextView t = CarStyle.text(c, title(name), 26, color);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(4, 12, 4, 0);
        t.setGravity(Gravity.CENTER);
        b.addView(t);
        b.setEnabled(enabled);
        b.setTag(name);
        if (enabled) b.setOnClickListener(v -> {
            if ("trips".equals(name)) {
                CarHubScreen.selectTab(CarColumn.TAB_TRIPS);
                h.open("car");
            } else {
                h.open(name);
            }
        });
        return b;
    }

    static String title(String name) {
        switch (name) {
            case "trips":
                return Str.get(R.string.hql_tab_trips);
            case "gauges":
                return Str.get(R.string.hql_tab_gauges);
            case "efficiency":
                return Str.get(R.string.hql_tab_efficiency);
            case "home":
                return Str.get(R.string.hql_tab_home);
            case "settings":
                return Str.get(R.string.hql_settings);
            default:
                return CarUi.navLabel(name);
        }
    }

    private static int icon(String name) {
        switch (name) {
            case "trips":
                return R.drawable.hql_ph_road_horizon;
            case "gauges":
                return R.drawable.hql_ph_gauge;
            case "efficiency":
                return R.drawable.hql_ph_chart_line;
            case "home":
                return R.drawable.hql_ph_house;
            case "radio":
                return R.drawable.hql_ph_radio;
            case "guide":
                return R.drawable.hql_ph_book_open;
            case "web":
                return R.drawable.hql_ph_globe;
            case "tv":
                return R.drawable.hql_ph_television_simple;
            case "videos":
                return R.drawable.hql_ph_monitor_play;
            case "photos":
                return R.drawable.hql_ph_image;
            case "games":
                return R.drawable.hql_ph_game_controller;
            case "karaoke":
                return R.drawable.hql_ph_microphone_stage;
            default:
                return R.drawable.hql_ph_gear_six;
        }
    }
}
