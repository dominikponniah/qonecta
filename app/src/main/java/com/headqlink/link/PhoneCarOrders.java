package com.headqlink.link;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;

/**
 * Die Befehle auf „Auto": ein Schloss-Knopf (oder zwei, solange der Zustand unbekannt ist), Klima, Laden und Suchen;
 * alle Befehle gehen durch CarControlActivity mit Rückfrage und PIN. Das Schloss-Symbol zeigt, wie das Auto steht, der
 * Text, was der Knopf tut; offen ist er bernsteinfarben. Während des Sendens zeigt er den Fortschritt, danach den neuen
 * Zustand (CarOrders meldet ihn). Kofferraum und Sprache stehen unter „Zustand" und im Feld unten.
 */
final class PhoneCarOrders {
    private final Activity act;
    private final LinearLayout row;
    /** Lo pintado (las órdenes activadas y CarOrders.LockButton.key): si no cambia, no se rehace la fila. */
    private String painted;
    private final Runnable onChange = this::refresh;
    /** „Laden": die Unterseite, kein Befehl. */
    Runnable onCharge = () -> { };

    PhoneCarOrders(Activity act) {
        PhoneCharts.use(act);
        this.act = act;
        row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(14), 0, dp(12));
        // Solo escucha mientras está en pantalla (la ventanita de la orden va encima: la fila sigue a la vista).
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                CarOrders.addListener(onChange);
                refresh();
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                CarOrders.removeListener(onChange);
            }
        });
        refresh();
    }

    View view() {
        return row;
    }

    /** Repinta la fila si ha cambiado lo que enseña (PhoneCar, con cada dato; CarOrders, con cada orden). */
    void refresh() {
        boolean on = CarOrders.enabled(act);
        CarOrders.LockButton lock = CarOrders.lockButton(act);
        String key = (on ? "o" : "-") + lock.key();
        if (key.equals(painted)) return;
        painted = key;
        row.removeAllViews();
        if (lock.single()) {
            add(icon(lock.what().equals("unlock")), label(lock.what()), Str.get(lock.description()), lockColor(lock), lock.busy(lock.what()),
                    () -> order(lock.what()));
        } else {
            addLock(lock, on, "unlock");
            addLock(lock, on, "lock");
        }
        int color = on ? PhoneCharts.TEXT : PhoneCharts.FAINT;
        String climate = Str.get(R.string.hql_cw_climate);
        add(R.drawable.hql_ph_fan, climate, climate, color, false, () -> order("climate"));
        String charge = Str.get(R.string.hql_car_charge_title);
        add(R.drawable.hql_ph_lightning, charge, charge, PhoneCharts.TEXT, false, () -> onCharge.run());
        String find = Str.get(R.string.hql_cw_find);
        add(R.drawable.hql_ph_map_pin, find, find, color, false, () -> order("find"));
    }

    private static int icon(boolean locked) {
        return locked ? R.drawable.hql_ph_lock : R.drawable.hql_ph_lock_open;
    }

    private static String label(String what) {
        return Str.get(what.equals("unlock") ? R.string.hql_pc_unlock : R.string.hql_pc_lock);
    }

    /** Beide Knöpfe sichtbar: der, der zum Zustand des Autos gehört, trägt dessen Farbe. */
    private void addLock(CarOrders.LockButton lock, boolean on, String what) {
        String name = label(what);
        int color = !on ? PhoneCharts.FAINT : lock.current(what) ? lockColor(lock) : PhoneCharts.TEXT;
        add(icon(what.equals("lock")), name, name, color, lock.busy(what), () -> order(what));
    }

    /** Offen fällt auf, verriegelt ist der ruhige Normalfall. */
    private static int lockColor(CarOrders.LockButton lock) {
        return lock.color() == CarOrders.LOCKED_COLOR ? PhoneCharts.TEXT : PhoneCharts.WARN;
    }

    /** Ein Knopf ohne Rahmen: Symbol (oder der Fortschritt) und der Name darunter; alle teilen sich die Breite. */
    private void add(int icon, String label, String description, int color, boolean busy, Runnable tap) {
        LinearLayout v = new LinearLayout(act);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout box = new FrameLayout(act);
        android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(14));
        box.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), null, mask));
        box.setContentDescription(description);
        if (busy) {
            ProgressBar p = new ProgressBar(act);
            p.setIndeterminate(true);
            p.setIndeterminateTintList(ColorStateList.valueOf(color));
            box.addView(p, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        } else {
            // Während des Sendens nicht noch einmal senden.
            box.setOnClickListener(x -> tap.run());
            v.setOnClickListener(x -> tap.run());
            v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            ImageView img = new ImageView(act);
            img.setImageResource(icon);
            img.setImageTintList(ColorStateList.valueOf(color));
            box.addView(img, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        }
        v.addView(box, new LinearLayout.LayoutParams(dp(64), dp(48)));
        TextView t = new TextView(act);
        t.setTextAppearance(R.style.HQL_Type_BodySmall);
        t.setText(label);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        // setMaxLines, nicht setSingleLine: Sonst verkleinert Android lange Namen bei grosser Schrift nicht.
        t.setMaxLines(1);
        // Der Knopf sagt es schon (mit dem Zustand, falls bekannt).
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        t.setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, TypedValue.COMPLEX_UNIT_SP);
        int line = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 20, act.getResources().getDisplayMetrics()));
        v.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, line + dp(4)));
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    /** Una orden: la ventanita del widget (confirma lo que abre, pide el clima, enseña el resultado). */
    private void order(String what) {
        act.startActivity(new Intent(act, CarControlActivity.class).putExtra(CarControlActivity.EXTRA_WHAT, what));
    }

    private int dp(float v) {
        return Math.round(v * act.getResources().getDisplayMetrics().density);
    }
}
