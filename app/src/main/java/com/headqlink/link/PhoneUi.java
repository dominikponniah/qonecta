package com.headqlink.link;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;
import com.google.android.material.button.MaterialButton;

import java.util.Locale;

/**
 * Lo que comparten las pestañas del móvil (Viajes, Home Assistant, Mi coche y Ruta) para verse iguales (10-11): el
 * margen de la página, el título de arriba y los estados vacíos (icono suave, una frase corta en negrita y la
 * explicación en gris), entre ellos los de la cuenta de Leapmotor: sin cuenta, sesión cerrada o esperando el primer dato.
 */
final class PhoneUi {
    private PhoneUi() {
    }

    /** Margen lateral de todas las pestañas, en dp . */
    static final int SIDE = 20;

    /** Eckenradius der Karten, in dp. */
    static final int RADIUS = 14;

    /** El relleno de la columna de una pestaña. */
    static void pad(LinearLayout col) {
        col.setPadding(dp(col.getContext(), SIDE), dp(col.getContext(), 16), dp(col.getContext(), SIDE), dp(col.getContext(), 28));
    }

    /** El título de arriba de una pestaña; `below` es el hueco hasta lo siguiente, en dp. */
    static TextView title(Context c, String s, int below) {
        TextView t = new TextView(c);
        t.setTextAppearance(R.style.HQL_Type_HeadlineMedium);
        t.setText(s);
        t.setTextColor(PhoneCharts.TEXT);
        t.setPadding(0, 0, 0, dp(c, below));
        return t;
    }

    /** Titel einer Unterseite mit Zurück-Pfeil davor. */
    static LinearLayout backTitle(Context c, String s, int below, Runnable back) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        ImageView iv = new ImageView(c);
        iv.setImageResource(R.drawable.ic_arrow_back);
        iv.setImageTintList(ColorStateList.valueOf(PhoneCharts.TEXT));
        iv.setContentDescription(Str.get(R.string.hql_back));
        int p = dp(c, 12);
        iv.setPadding(p, p, p, p);
        iv.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), null, null));
        iv.setOnClickListener(v -> back.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48));
        lp.setMarginStart(-p);
        r.addView(iv, lp);
        r.addView(title(c, s, 0), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.setPadding(0, 0, 0, dp(c, below));
        return r;
    }

    // ------------------------------------------------------------------ Zeilen, Zahlen, Balken

    /** Haarlinie zwischen Zeilen. */
    static View line(Context c) {
        View v = new View(c);
        v.setBackgroundColor(PhoneCharts.GRID);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.75f))));
        return v;
    }

    static TextView text(Context c, String s, int appearance, int color) {
        TextView t = new TextView(c);
        t.setTextAppearance(appearance);
        t.setText(s);
        t.setTextColor(color);
        return t;
    }

    static android.graphics.drawable.Drawable ripple() {
        return new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), null,
                new android.graphics.drawable.ColorDrawable(0xFFFFFFFF));
    }

    /**
     * Eine Zeile zum Antippen: Symbol, Titel, darunter sub, rechts value und ein Pfeil. sub und value dürfen leer sein;
     * ohne tap ist es eine Zeile zum Lesen, ohne Pfeil.
     */
    static LinearLayout row(Context c, int icon, String title, String sub, String value, Runnable tap) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(c, 60));
        ImageView iv = new ImageView(c);
        iv.setImageResource(icon);
        iv.setImageTintList(ColorStateList.valueOf(PhoneCharts.TEXT));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24));
        ilp.setMarginEnd(dp(c, 14));
        r.addView(iv, ilp);
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(0, dp(c, 9), 0, dp(c, 9));
        t.addView(text(c, title, R.style.HQL_Type_BodyLarge, PhoneCharts.TEXT));
        if (!sub.isEmpty()) t.addView(text(c, sub, R.style.HQL_Type_BodySmall, PhoneCharts.DIM));
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!value.isEmpty()) {
            TextView v = text(c, value, R.style.HQL_Type_BodyLarge, PhoneCharts.DIM);
            v.setPadding(dp(c, 10), 0, 0, 0);
            v.setMaxWidth(dp(c, 170));
            r.addView(v);
        }
        if (tap != null) {
            r.setBackground(ripple());
            r.setOnClickListener(v -> tap.run());
            ImageView go = new ImageView(c);
            go.setImageResource(R.drawable.ic_chevron_right);
            go.setImageTintList(ColorStateList.valueOf(PhoneCharts.DIM));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22));
            glp.setMarginStart(dp(c, 8));
            r.addView(go, glp);
        }
        return r;
    }

    /** Grosse Zahlen nebeneinander, je mit Beschriftung: Wert, Text, Wert, Text… */
    static LinearLayout figures(Context c, String... pairs) {
        LinearLayout r = new LinearLayout(c);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            LinearLayout l = new LinearLayout(c);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setPadding(0, 0, dp(c, 8), 0);
            TextView v = text(c, pairs[i], R.style.HQL_Type_HeadlineSmall, PhoneCharts.TEXT);
            v.setSingleLine(true);
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(v, 16, 24, 1,
                    android.util.TypedValue.COMPLEX_UNIT_SP);
            l.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 34)));
            l.addView(text(c, pairs[i + 1], R.style.HQL_Type_BodySmall, PhoneCharts.DIM));
            r.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return r;
    }

    /** Das runde Feld für Fragen, fest über der Leiste; Inhalt kommt vom Aufrufer. */
    static LinearLayout askBar(Context c) {
        LinearLayout bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(c, 20), dp(c, 4), dp(c, 4), dp(c, 4));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(PhoneCharts.TRACK);
        bg.setCornerRadius(dp(c, 28));
        bar.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 56));
        lp.setMargins(dp(c, SIDE), dp(c, 8), dp(c, SIDE), dp(c, 12));
        bar.setLayoutParams(lp);
        return bar;
    }

    /** Der blaue runde Knopf rechts im Feld. */
    static ImageView askButton(Context c, int icon) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(icon);
        ColorStateList on = ColorStateList.valueOf(c.getColor(R.color.hql_on_primary));
        iv.setImageTintList(on);
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(c.getColor(R.color.hql_primary));
        iv.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), dot, null));
        int p = dp(c, 12);
        iv.setPadding(p, p, p, p);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        return iv;
    }

    /** Der blaue Hauptknopf einer Seite, unten in voller Breite. */
    static MaterialButton primary(Context c, String label, int icon) {
        MaterialButton b = new MaterialButton(c);
        b.setText(label);
        b.setTextAppearance(R.style.HQL_Type_TitleMedium);
        b.setTextColor(c.getColor(R.color.hql_on_primary));
        b.setBackgroundTintList(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{PhoneCharts.TRACK, c.getColor(R.color.hql_primary)}));
        b.setCornerRadius(dp(c, 12));
        b.setInsetTop(0);
        b.setInsetBottom(0);
        if (icon != 0) {
            b.setIconResource(icon);
            b.setIconTint(ColorStateList.valueOf(c.getColor(R.color.hql_on_primary)));
            b.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 54));
        lp.setMargins(dp(c, SIDE), dp(c, 8), dp(c, SIDE), dp(c, 12));
        b.setLayoutParams(lp);
        return b;
    }

    /** Eine Balkenzeile: Name, Balken (0–1) mit Strich bei mark (oder NaN), Wert. */
    static LinearLayout bar(Context c, String name, double part, double mark, String value, boolean strong) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(c, 34));
        TextView n = text(c, name, R.style.HQL_Type_BodyMedium, PhoneCharts.TEXT);
        n.setPadding(0, 0, dp(c, 8), 0);
        if (strong) n.setTypeface(PhoneCharts.MEDIUM);
        r.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 38f));
        r.addView(new Bar(c, part, mark, strong ? PhoneCharts.ACCENT : PhoneCharts.FAINT),
                new LinearLayout.LayoutParams(0, dp(c, 18), 36f));
        TextView v = text(c, value, R.style.HQL_Type_BodyMedium, PhoneCharts.TEXT);
        v.setGravity(Gravity.END);
        if (strong && !Double.isNaN(mark)) v.setTypeface(PhoneCharts.MEDIUM);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 26f));
        return r;
    }

    private static final class Bar extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final double part;
        private final double mark;
        private final int color;

        Bar(Context c, double part, double mark, int color) {
            super(c);
            this.part = part;
            this.mark = mark;
            this.color = color;
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float h = dp(getContext(), 9);
            float top = (getHeight() - h) / 2f;
            float w = Math.max(dp(getContext(), 2), getWidth() * (float) Math.max(0, Math.min(1, part)));
            float r = dp(getContext(), 3);
            p.setColor(color);
            // Links gerade (dort ist null), rechts gerundet.
            cv.drawRoundRect(-r, top, w, top + h, r, r, p);
            if (Double.isNaN(mark)) return;
            p.setColor(PhoneCharts.TEXT);
            float x = getWidth() * (float) Math.max(0, Math.min(1, mark));
            float t = dp(getContext(), 2);
            cv.drawRect(Math.min(getWidth() - t, x), 0, Math.min(getWidth(), x + t), getHeight(), p);
        }
    }

    // ------------------------------------------------------------------ estados vacíos

    /**
     * Un estado vacío centrado: el icono (un vector de la app, teñido) en su círculo, el título en negrita, la explicación
     * en gris y más pequeña y, si lo hay, el botón.
     */
    static LinearLayout empty(Context c, int icon, String title, String body, String button, Runnable tap) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setPadding(dp(c, 6), dp(c, 10), dp(c, 6), dp(c, 6));
        ImageView img = new ImageView(c);
        img.setImageResource(icon);
        img.setImageTintList(ColorStateList.valueOf(PhoneCharts.FAINT));
        img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(PhoneCharts.SOFT);
        img.setBackground(bg);
        int p = dp(c, 12);
        img.setPadding(p, p, p, p);
        v.addView(img, new LinearLayout.LayoutParams(dp(c, 52), dp(c, 52)));
        TextView t = new TextView(c);
        t.setTextAppearance(R.style.HQL_Type_TitleSmall);
        t.setTypeface(PhoneCharts.MEDIUM);
        t.setText(title);
        t.setTextColor(PhoneCharts.TEXT);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(c, 10), 0, 0);
        v.addView(t);
        if (body != null && !body.isEmpty()) {
            TextView b = new TextView(c);
            b.setTextAppearance(R.style.HQL_Type_BodySmall);
            b.setText(body);
            b.setTextColor(PhoneCharts.DIM);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, dp(c, 4), 0, 0);
            v.addView(b);
        }
        if (button != null) {
            MaterialButton go = new MaterialButton(c);
            go.setText(button);
            go.setOnClickListener(x -> tap.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(c, 12);
            v.addView(go, lp);
        }
        return v;
    }

    /** Un texto de «aún no hay…» de los de siempre, como estado vacío: su primera frase de título y el resto debajo. */
    static LinearLayout empty(Context c, int icon, String text) {
        String[] parts = split(text);
        return empty(c, icon, parts[0], parts[1], null, null);
    }

    /**
     * Puro: «Aún no hay recorridos: aquí se guardan los viajes…» en {«Aún no hay recorridos», «Aquí se guardan los
     * viajes…»}. Se corta en los primeros dos puntos o punto y seguido (también los del francés, « : », y los del chino);
     * sin ellos, todo es título.
     */
    static String[] split(String text) {
        String s = text == null ? "" : text.trim();
        int at = -1;
        int len = 0;
        for (String sep : new String[]{" : ", ": ", ". ", "：", "。"}) {
            int i = s.indexOf(sep);
            if (i > 0 && i + sep.length() < s.length() && (at < 0 || i < at)) {
                at = i;
                len = sep.length();
            }
        }
        if (at < 0) return new String[]{s, ""};
        String body = s.substring(at + len).trim();
        return new String[]{s.substring(0, at).trim(), body.substring(0, 1).toUpperCase(Locale.getDefault()) + body.substring(1)};
    }

    // ------------------------------------------------------------------ la cuenta de Leapmotor

    /** Lo que hay de la nube de Leapmotor para pintar: datos o por qué no los hay. */
    enum Cloud {
        DATA,
        /** Sin cuenta configurada (o apagada en el móvil). */
        NO_ACCOUNT,
        /** La sesión caducó o no se puede abrir: hasta volver a entrar no llega nada. */
        CLOSED,
        /** Con cuenta y aún sin el primer dato. */
        WAITING
    }

    /**
     * Puro: qué enseñar. `account` es PhoneInsights.hasAccount y `relogin` que la sesión guardada pide volver a entrar
     * (CarCloudStore.reloginReason, como en CarCloudActivity). Con la sesión cerrada la lectura no llega nunca: no se
     * dice «Leyendo…» para siempre (visto en el móvil).
     */
    static Cloud cloud(boolean account, CarCloud.Snapshot s, boolean relogin) {
        if (!account) return Cloud.NO_ACCOUNT;
        if (s != null && s.hasData()) return Cloud.DATA;
        if (relogin || (s != null && s.state == CarCloud.State.EXPIRED)) return Cloud.CLOSED;
        return Cloud.WAITING;
    }

    static Cloud cloud(Context c, CarCloud.Snapshot s) {
        boolean account = PhoneInsights.hasAccount(c);
        return cloud(account, s, account && new CarCloudStore(c).reloginReason() != null);
    }

    /**
     * El estado vacío de la cuenta: sin cuenta (con `intro`, lo que se gana con ella, y «Conectar la cuenta»), sesión
     * cerrada (con «Volver a entrar») o esperando el primer dato. Los dos botones abren CarCloudActivity.
     */
    static LinearLayout cloudEmpty(Activity act, Cloud st, String intro) {
        Runnable open = () -> act.startActivity(new Intent(act, CarCloudActivity.class));
        switch (st) {
            case NO_ACCOUNT:
                return empty(act, R.drawable.hql_ln_car, Str.get(R.string.hql_cloud_none_title), intro, Str.get(R.string.hql_cloud_connect), open);
            case CLOSED:
                return empty(act, R.drawable.hql_ic_cw_lock, Str.get(R.string.hql_cloud_closed_title), Str.get(R.string.hql_cloud_closed_body),
                        Str.get(R.string.hql_cloud_reenter), open);
            default:
                return empty(act, R.drawable.hql_ln_car, Str.get(R.string.hql_ins_cloud_wait), Str.get(R.string.hql_cloud_waiting_body), null, null);
        }
    }

    private static int dp(Context c, float d) {
        return Math.round(d * c.getResources().getDisplayMetrics().density);
    }
}
