package com.headqlink.link;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;

/** Handy: «Telefon im Auto» einschalten und die Berechtigungen dazu erteilen; vorher liest die App keine Anrufe. */
final class PhoneAccess {
    static final int REQ = 71;
    private static final String[] PERMISSIONS = {Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
            Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_CALL_LOG};

    private PhoneAccess() {
    }

    static List<String> missing(Context c) {
        List<String> out = new ArrayList<>();
        for (String p : PERMISSIONS) {
            if (p.equals(Manifest.permission.ANSWER_PHONE_CALLS) && Build.VERSION.SDK_INT < 26) continue;
            if (!PhoneBook.granted(c, p)) out.add(p);
        }
        return out;
    }

    static String summary(Context c) {
        if (!CallFeed.enabled(c)) return Str.get(R.string.hql_ph_set_sum);
        return Str.get(!MapsNavListener.granted(c) ? R.string.hql_ph_set_no_access : missing(c).isEmpty() ? R.string.hql_ph_set_on
                : R.string.hql_ph_set_partly);
    }

    static void show(Activity a, Runnable changed) {
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(22 * d);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, Math.round(8 * d), pad, 0);
        TextView text = new TextView(a);
        text.setText(Str.get(R.string.hql_ph_set_text));
        text.setTextColor(a.getColor(R.color.hql_text_dim));
        col.addView(text);
        MaterialSwitch on = new MaterialSwitch(a);
        on.setText(Str.get(R.string.hql_ph_switch));
        on.setMinHeight(Math.round(56 * d));
        on.setChecked(CallFeed.enabled(a));
        col.addView(on, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        MaterialButton access = step(a, col);
        access.setOnClickListener(v -> openAccess(a));
        MaterialButton perms = step(a, col);
        perms.setOnClickListener(v -> a.requestPermissions(missing(a).toArray(new String[0]), REQ));
        Runnable sync = () -> {
            label(access, R.string.hql_ph_access, on.isChecked(), MapsNavListener.granted(a));
            label(perms, R.string.hql_ph_perms, on.isChecked(), missing(a).isEmpty());
        };
        // Zurück aus den Systemeinstellungen oder der Rückfrage: neuer Stand.
        col.getViewTreeObserver().addOnWindowFocusChangeListener(f -> {
            if (f) sync.run();
        });
        sync.run();
        on.setOnCheckedChangeListener((b, v) -> {
            new Config(a).setCarPhone(v);
            if (!v) CallFeed.clear();
            L.i("Telefon im Auto: " + (v ? "ein" : "aus"));
            sync.run();
            changed.run();
        });
        ScrollView sv = new ScrollView(a);
        sv.addView(col);
        new MaterialAlertDialogBuilder(a).setTitle(Str.get(R.string.hql_ph_set)).setView(sv)
                .setPositiveButton(Str.get(R.string.hql_close), null).setOnDismissListener(x -> changed.run()).show();
    }

    private static void label(MaterialButton b, int label, boolean on, boolean done) {
        b.setText(Str.get(label) + (done ? " (" + Str.get(R.string.hql_ph_done) + ")" : ""));
        b.setEnabled(on && !done);
    }

    /** Endgültig abgelehnt: Android fragt nicht mehr, es bleibt nur die App-Info. */
    static void onResult(Activity a) {
        for (String p : missing(a)) {
            if (a.shouldShowRequestPermissionRationale(p)) return;
        }
        if (missing(a).isEmpty()) return;
        a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", a.getPackageName(), null)));
    }

    private static MaterialButton step(Activity a, LinearLayout col) {
        MaterialButton b = new MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        col.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private static void openAccess(Activity a) {
        Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        if (Build.VERSION.SDK_INT >= 30) {
            i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, new ComponentName(a, MapsNavListener.class).flattenToString());
        }
        try {
            a.startActivity(i);
        } catch (RuntimeException e) {
            a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        }
    }
}
