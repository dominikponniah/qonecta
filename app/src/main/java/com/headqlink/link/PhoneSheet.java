package com.headqlink.link;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.text.format.DateUtils;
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
 * Panel «Telefon»: läuft ein Anruf, seine Tasten; sonst Kontakt sagen, vier Favoriten und die drei letzten Anrufe. Die
 * Listen sind fest so kurz, dass sie auch während der Fahrt gehen; getippt wird nie. Gewählt wird erst mit einer
 * Berührung, auch nach der Spracheingabe.
 */
final class PhoneSheet implements CarScreen {
    static final int MAX_FAVORITES = 4;
    static final int MAX_RECENTS = 3;
    static final int MAX_FOUND = 4;
    private static final long TICK_MS = 1000;

    private Host host;
    private Context c;
    private Look.Colors k;
    private FrameLayout root;
    private final VoiceInput voice = new VoiceInput();
    private boolean destroyed;
    private List<PhoneBook.Entry> all;
    private List<PhoneBook.Entry> recents = new ArrayList<>();
    private List<PhoneBook.Entry> found;
    private String status = "";
    private String built = "";
    private TextView statusView;
    private CallView callView;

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
        root = new FrameLayout(c);
        load();
        refresh();
        root.postDelayed(tick, TICK_MS);
        return root;
    }

    @Override
    public void destroy() {
        destroyed = true;
        voice.stop();
        root.removeCallbacks(tick);
    }

    @Override
    public boolean keepOnThemeChange() {
        return voice.listening();
    }

    /** Erfundene Kontakte für Vorschaubilder. */
    static List<List<PhoneBook.Entry>> preview;

    private void load() {
        if (preview != null) {
            all = preview.get(0);
            recents = preview.get(1);
            return;
        }
        if (!CallFeed.enabled(c)) return;
        new Thread(() -> {
            List<PhoneBook.Entry> a = PhoneBook.contacts(c);
            List<PhoneBook.Entry> r = PhoneBook.recents(c, MAX_RECENTS);
            host.post(() -> {
                if (destroyed) return;
                all = a;
                recents = r;
                built = "";
                refresh();
            });
        }, "phone-sheet-load").start();
    }

    private void refresh() {
        CallFeed.Call call = CallFeed.current();
        String key;
        if (call != null) {
            voice.stop();
            key = "call|" + CallView.id(call);
            if (!key.equals(built)) {
                built = key;
                status = "";
                callView = new CallView(c, call, false);
                swap(callView);
            }
            callView.tick();
            return;
        }
        // Nach einem Anruf steht er in der Liste.
        if (built.startsWith("call|")) load();
        boolean on = preview != null || CallFeed.enabled(c);
        key = on + "|" + (all == null) + "|" + (found == null ? "" : System.identityHashCode(found));
        if (!key.equals(built)) {
            built = key;
            if (on) showBook();
            else showOff();
        }
        if (statusView != null && !status.contentEquals(statusView.getText())) statusView.setText(status);
    }

    private void showOff() {
        statusView = null;
        TextView t = text(30, k.text, false);
        t.setSingleLine(false);
        t.setText(Str.get(R.string.hql_ph_off));
        t.setPadding(40, 16, 40, 24);
        t.setLineSpacing(0, 1.2f);
        swap(t);
    }

    private void showBook() {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(40, 4, 40, 28);
        LinearLayout say = button(Str.get(R.string.hql_ph_say), R.drawable.hql_ph_microphone_fill, true, v -> listen());
        col.addView(say, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 104));
        statusView = text(26, k.dim, false);
        statusView.setPadding(4, 12, 4, 0);
        col.addView(statusView);
        if (found != null) {
            for (PhoneBook.Entry e : found) {
                if (e != found.get(0)) col.addView(line());
                col.addView(entry(e, R.drawable.hql_ph_user, e.label.isEmpty() ? e.number : e.label + " · " + e.number, k.dim));
            }
            col.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
            col.addView(button(Str.get(R.string.hql_back), 0, false, v -> {
                found = null;
                say("");
            }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 84));
            swap(col);
            return;
        }
        List<PhoneBook.Entry> fav = all == null ? new ArrayList<>() : PhoneBook.favorites(all, MAX_FAVORITES);
        if (all != null) {
            col.addView(heading(R.string.hql_ph_favs));
            if (fav.isEmpty()) {
                TextView t = text(26, k.dim, false);
                t.setSingleLine(false);
                t.setText(Str.get(preview != null || PhoneBook.canRead(c) ? R.string.hql_ph_no_favs : R.string.hql_ph_no_contacts));
                col.addView(t);
            }
            for (int i = 0; i < fav.size(); i += 2) {
                LinearLayout r = new LinearLayout(c);
                r.setPadding(0, i == 0 ? 4 : 12, 0, 0);
                for (int j = i; j < i + 2; j++) {
                    if (j > i) r.addView(new View(c), new LinearLayout.LayoutParams(12, 1));
                    PhoneBook.Entry e = j < fav.size() ? fav.get(j) : null;
                    r.addView(e == null ? new View(c) : button(e.name, 0, false, v -> call(e)), new LinearLayout.LayoutParams(0, 84, 1f));
                }
                col.addView(r);
            }
        }
        if (!recents.isEmpty()) {
            col.addView(heading(R.string.hql_ph_recent));
            for (PhoneBook.Entry e : recents) {
                if (e != recents.get(0)) col.addView(line());
                int icon = e.missed ? R.drawable.hql_ph_phone_x : e.outgoing ? R.drawable.hql_ph_phone_outgoing : R.drawable.hql_ph_phone_incoming;
                CharSequence when = DateUtils.formatSameDayTime(e.atMs, System.currentTimeMillis(), java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
                col.addView(entry(e, icon, e.missed ? Str.get(R.string.hql_ph_missed) + " · " + when : when.toString(), e.missed ? k.bad : k.dim));
            }
        }
        swap(col);
    }

    private void listen() {
        if (voice.listening()) {
            voice.stop();
            say("");
            return;
        }
        if (all == null) return;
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

    private void find(String text) {
        if (destroyed) return;
        String number = PhoneBook.number(text);
        List<PhoneBook.Entry> r;
        if (number != null) {
            PhoneBook.Entry e = new PhoneBook.Entry();
            e.name = text;
            e.number = number;
            r = new ArrayList<>();
            r.add(e);
        } else {
            r = PhoneBook.find(all, text, Str.get(R.string.hql_ph_fillers), MAX_FOUND);
        }
        L.i("Telefon: Kontakt gesprochen, " + r.size() + " Treffer"); // ohne Namen
        found = r.isEmpty() ? null : r;
        say(r.isEmpty() ? Str.get(R.string.hql_ph_not_found, text) : "«" + text + "»");
    }

    private void say(String text) {
        if (destroyed) return;
        status = text;
        refresh();
    }

    private void call(PhoneBook.Entry e) {
        voice.stop();
        found = null;
        switch (PhoneBook.dial(c, e.number)) {
            case OK:
                say(Str.get(R.string.hql_ph_calling, e.name));
                break;
            case EMERGENCY:
                say(Str.get(R.string.hql_ph_emergency));
                break;
            case NO_PERMISSION:
                say(Str.get(R.string.hql_ph_no_dial));
                break;
            default:
                say(Str.get(R.string.hql_ph_on_phone));
                break;
        }
    }

    // ------------------------------------------------------------------ Bausteine

    private void swap(View v) {
        root.removeAllViews();
        root.addView(v, CarStyle.match());
    }

    private TextView text(int size, int color, boolean medium) {
        TextView t = CarStyle.text(c, "", size, color);
        t.setTypeface(medium ? CarKit.MEDIUM : CarKit.REGULAR, Typeface.NORMAL);
        t.setFontFeatureSettings("tnum");
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private TextView heading(int label) {
        TextView t = text(24, k.dim, false);
        t.setText(Str.get(label));
        t.setPadding(0, 16, 0, 6);
        return t;
    }

    private View line() {
        View v = new View(c);
        v.setBackgroundColor(k.line);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    private View entry(PhoneBook.Entry e, int icon, String detail, int color) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(CarColumn.icon(c, icon, color), new LinearLayout.LayoutParams(40, 40));
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(20, 0, 16, 0);
        TextView n = text(28, k.text, true);
        n.setText(e.name);
        n.setIncludeFontPadding(false);
        TextView d = text(24, color, false);
        d.setText(detail);
        d.setIncludeFontPadding(false);
        t.addView(n);
        t.addView(d);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(CarColumn.icon(c, R.drawable.hql_ph_phone, k.accent), new LinearLayout.LayoutParams(40, 40));
        r.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 88));
        r.setContentDescription(e.name);
        r.setOnClickListener(v -> call(e));
        return r;
    }

    private LinearLayout button(String label, int icon, boolean primary, View.OnClickListener on) {
        LinearLayout b = new LinearLayout(c);
        b.setGravity(Gravity.CENTER);
        b.setPadding(24, 0, 24, 0);
        int fg = primary ? k.onPrimary : k.text;
        if (icon != 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(36, 36);
            lp.rightMargin = 14;
            b.addView(CarColumn.icon(c, icon, fg), lp);
        }
        TextView t = text(28, fg, true);
        t.setText(label);
        b.addView(t);
        b.setBackground(CarStyle.round(primary ? k.primary : k.card, CarTheme.look() == Look.BOLD ? 42 : 20));
        b.setContentDescription(label);
        b.setOnClickListener(on);
        return b;
    }
}
