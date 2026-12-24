package com.headqlink.link;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;

/** Ein Anruf mit seinen Tasten: als Karte über der Karte (CarUi) und gross im Panel «Telefon». */
final class CallView extends LinearLayout {
    static final int CARD_W = 640;
    /** Grün und Rot als Fläche nur hier, bei Tag und Nacht gleich satt (weisse Schrift darauf über 5:1). */
    private static final int GOOD = 0xFF1C7A43;
    private static final int BAD = 0xFFC22F2B;

    private final CallFeed.Call call;
    private final Look.Colors k = CarTheme.colors();
    private final TextView state;

    CallView(Context c, CallFeed.Call call, boolean card) {
        super(c);
        this.call = call;
        setOrientation(VERTICAL);
        TextView name = text(card ? 40 : 52, k.text, true);
        name.setText(call.name.isEmpty() ? Str.get(R.string.hql_ph_unknown) : call.name);
        state = text(card ? 24 : 28, k.dim, false);
        LinearLayout who = new LinearLayout(c);
        who.setOrientation(VERTICAL);
        who.addView(state);
        who.addView(name);
        if (card && !call.ringing) {
            // Während des Gesprächs nur eine Zeile: die Karte soll frei bleiben.
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(32, 20, 24, 20);
            row.addView(who, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            row.addView(button(R.string.hql_ph_hangup, R.drawable.hql_ph_phone_disconnect_fill, BAD, v -> end()), new LayoutParams(LayoutParams.WRAP_CONTENT, 88));
            addView(row);
        } else {
            setPadding(card ? 32 : 40, card ? 24 : 8, card ? 32 : 40, card ? 28 : 28);
            addView(who);
            if (!card) addView(new View(c), new LayoutParams(1, 0, 1f));
            if (!card && !call.extras.isEmpty()) {
                LinearLayout more = new LinearLayout(c);
                more.setPadding(0, 0, 0, 16);
                for (CallFeed.Extra e : call.extras) {
                    if (more.getChildCount() > 0) more.addView(new View(c), new LayoutParams(16, 1));
                    TextView b = text(28, k.text, true);
                    b.setText(e.label);
                    b.setGravity(Gravity.CENTER);
                    b.setPadding(20, 0, 20, 0);
                    b.setBackground(CarStyle.round(k.card, radius()));
                    b.setOnClickListener(v -> failed(CallFeed.send(getContext(), e.intent)));
                    more.addView(b, new LayoutParams(0, 88, 1f));
                }
                addView(more);
            }
            LinearLayout row = new LinearLayout(c);
            if (card) row.setPadding(0, 24, 0, 0);
            int h = card ? 96 : 112;
            if (call.ringing) {
                row.addView(button(R.string.hql_ph_decline, R.drawable.hql_ph_phone_disconnect_fill, BAD, v -> end()), new LayoutParams(0, h, 1f));
                row.addView(new View(c), new LayoutParams(24, 1));
                row.addView(button(R.string.hql_ph_answer, R.drawable.hql_ph_phone_fill, GOOD,
                        v -> failed(CallFeed.answer(getContext(), call))), new LayoutParams(0, h, 1f));
            } else {
                row.addView(button(R.string.hql_ph_hangup, R.drawable.hql_ph_phone_disconnect_fill, BAD, v -> end()), new LayoutParams(0, h, 1f));
            }
            addView(row);
        }
        tick();
    }

    /** Gleiche Tasten und gleicher Name: die Ansicht kann bleiben. */
    static String id(CallFeed.Call c) {
        return c == null ? "" : c.key + "|" + c.ringing + "|" + c.name + "|" + c.extras.size() + "|" + System.identityHashCode(c);
    }

    void tick() {
        if (told) return;
        String d = CallFeed.duration(call, System.currentTimeMillis());
        String t = Str.get(call.ringing ? R.string.hql_ph_incoming : R.string.hql_ph_active) + (d.isEmpty() ? "" : " · " + d);
        if (!t.contentEquals(state.getText())) state.setText(t);
    }

    private boolean told;

    private void end() {
        failed(CallFeed.end(getContext(), call));
    }

    private void failed(boolean ok) {
        if (ok) return;
        told = true;
        state.setText(Str.get(R.string.hql_ph_on_phone));
        state.setTextColor(k.warn);
    }

    private static int radius() {
        return CarTheme.look() == Look.BOLD ? 44 : 20;
    }

    private TextView text(int size, int color, boolean medium) {
        TextView t = CarStyle.text(getContext(), "", size, color);
        t.setTypeface(medium ? CarKit.MEDIUM : CarKit.REGULAR, Typeface.NORMAL);
        t.setFontFeatureSettings("tnum");
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private View button(int label, int icon, int color, OnClickListener on) {
        int fg = 0xFFFFFFFF;
        LinearLayout b = new LinearLayout(getContext());
        b.setGravity(Gravity.CENTER);
        b.setPadding(28, 0, 28, 0);
        LayoutParams lp = new LayoutParams(40, 40);
        lp.rightMargin = 14;
        b.addView(CarColumn.icon(getContext(), icon, fg), lp);
        TextView t = text(28, fg, true);
        t.setText(Str.get(label));
        b.addView(t);
        b.setBackground(CarStyle.round(color, radius()));
        b.setContentDescription(Str.get(label));
        b.setOnClickListener(on);
        return b;
    }
}
