package com.headqlink.link;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.text.format.DateFormat;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.andrerinas.openheadunit.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.Date;

/** Handy: der eigene Schlüssel für die Schweizer Verkehrsmeldungen (AstraTraffic); er wird nie wieder angezeigt. */
final class AstraSetup {
    private AstraSetup() {
    }

    /** Eine Zeile für die Einstellungen: eingerichtet oder nicht, und ob der Dienst antwortet. */
    static String summary(Context c) {
        switch (AstraTraffic.state(c)) {
            case OK:
                return Str.get(R.string.hql_ch_ok, DateFormat.getTimeFormat(c).format(new Date(AstraTraffic.loadedAtMs())));
            case BAD_KEY:
                return Str.get(R.string.hql_ch_bad_key);
            case LIMIT:
                return Str.get(R.string.hql_ch_limit);
            case OFFLINE:
                return Str.get(R.string.hql_ch_offline);
            case WAITING:
                return Str.get(R.string.hql_ch_waiting);
            default:
                return Str.get(R.string.hql_ch_setting_sum);
        }
    }

    static void show(Activity a, Runnable changed) {
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(22 * d);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, Math.round(8 * d), pad, 0);
        TextView text = new TextView(a);
        text.setText(Str.get(R.string.hql_ch_setup_text));
        text.setTextColor(a.getColor(R.color.hql_text_dim));
        col.addView(text);
        TextInputLayout box = new TextInputLayout(a);
        box.setHint(Str.get(AstraTraffic.hasKey(a) ? R.string.hql_companion_key_saved : R.string.hql_ch_key));
        box.setEndIconMode(TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        TextInputEditText key = new TextInputEditText(box.getContext());
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSingleLine(true);
        box.addView(key);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(12 * d);
        col.addView(box, lp);
        TextView get = new TextView(a);
        get.setText(Str.get(R.string.hql_ch_get_key));
        get.setTextColor(a.getColor(R.color.hql_accent));
        get.setMinHeight(Math.round(48 * d));
        get.setGravity(android.view.Gravity.CENTER_VERTICAL);
        get.setOnClickListener(v -> {
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AstraTraffic.KEYS_URL)));
            } catch (RuntimeException e) {
                L.w("ASTRA-Verkehr: Seite für den Schlüssel nicht geöffnet");
            }
        });
        col.addView(get);
        ScrollView sv = new ScrollView(a);
        sv.addView(col);
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(a)
                .setTitle(Str.get(R.string.hql_ch_setting))
                .setView(sv)
                .setPositiveButton(Str.get(R.string.hql_companion_save), null)
                .setNegativeButton(android.R.string.cancel, null);
        if (AstraTraffic.hasKey(a)) {
            b.setNeutralButton(Str.get(R.string.hql_companion_delete), (x, w) -> {
                AstraTraffic.saveKey(a, "");
                changed.run();
            });
        }
        AlertDialog dlg = b.show();
        dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String k = key.getText() == null ? "" : key.getText().toString().trim();
            if (!AstraTraffic.looksLikeKey(k)) {
                box.setError(Str.get(R.string.hql_ch_key_invalid));
                return;
            }
            if (!AstraTraffic.saveKey(a, k)) {
                box.setError(Str.get(R.string.hql_ch_key_failed));
                return;
            }
            changed.run();
            dlg.dismiss();
        });
    }
}
