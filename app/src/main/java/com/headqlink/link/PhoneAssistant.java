package com.headqlink.link;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Der Assistent auf dem Handy: die Frage als Überschrift, woher die Zahlen kommen, die Antwort und was man damit tun kann.
 * Gespräch, Werkzeuge und Sperre sind dieselben wie im Auto (ClaudeCompanion, AssistantTools, AssistantGate). Anrufe und
 * Fahrzeugbefehle laufen nur nach dem Antippen oder einem «Ja». Während der Fahrt nur per Sprache.
 */
final class PhoneAssistant {
    /** Rückfrage nach dem Mikrofon (HomeActivity.onRequestPermissionsResult). */
    static final int REQ_MIC = 72;
    private static final String VOICE = "phone-assistant";
    private static final long TICK_MS = 500;
    /** Zwischen dem Ende der Ansage und dem Zuhören: der Lautsprecher klingt nach. */
    private static final long ECHO_MS = 400;
    /** Solange zählt der Stand aus der Cloud für «fährt gerade». */
    static final long CLOUD_FRESH_MS = 5 * 60_000;
    private static final int LINES_MOVING = 5;

    interface Host {
        /** Öffnet «Route» und rechnet dorthin. */
        void route(RoutePlanner.Place to, List<RoutePlanner.Place> via, boolean round);

        void back();
    }

    /** Letzte Frage und Antwort: überstehen den Wechsel von hell auf dunkel, nicht das Ende der App. */
    private static String keptSaid = "";
    private static String keptAnswer = "";

    private final Activity act;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AssistantTools tools;
    private final VoiceInput voice = new VoiceInput();
    private final DriveState drive = new DriveState();
    private final LinearLayout root;
    private final ScrollView scroll;
    private final LinearLayout col;
    private final LinearLayout bar;
    private final EditText field;
    private final ImageView go;
    private boolean visible;
    private boolean destroyed;
    private boolean busy;
    private boolean failed;
    private volatile boolean moving;
    /** Gesprochen gefragt: dann wird die Antwort auch vorgelesen. */
    private boolean spoken;
    private boolean listenNext;
    private AssistantGate.Pending shown;
    private String said = "";
    private String answer = "";
    private String status = "";
    /** Was die App seit der letzten Frage getan hat; geht mit der nächsten an Claude. */
    private String note = "";
    private List<AssistantTools.Source> sources = Collections.emptyList();
    private AssistantTools.Offer offer;
    private TextView statusView;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            step();
            main.postDelayed(this, TICK_MS);
        }
    };

    PhoneAssistant(Activity act, Host host) {
        this.act = act;
        this.host = host;
        PhoneCharts.use(act);
        tools = new AssistantTools(env(), true);
        said = keptSaid;
        answer = keptAnswer;
        root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(act);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        PhoneUi.pad(col);
        scroll.addView(col);
        bar = PhoneUi.askBar(act);
        field = new EditText(act);
        field.setBackground(null);
        field.setTextAppearance(R.style.HQL_Type_BodyLarge);
        field.setTextColor(PhoneCharts.TEXT);
        field.setHintTextColor(PhoneCharts.DIM);
        field.setPadding(0, 0, dp(8), 0);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setImeOptions(EditorInfo.IME_ACTION_SEND);
        field.setOnEditorActionListener((v, action, ev) -> {
            if (action != EditorInfo.IME_ACTION_SEND && ev == null) return false;
            submit();
            return true;
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                labels();
            }
        });
        bar.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        go = PhoneUi.askButton(act, R.drawable.hql_ph_microphone_fill);
        go.setOnClickListener(v -> tap());
        bar.addView(go);
        root.addView(bar);
        build();
    }

    View view() {
        return root;
    }

    void show() {
        visible = true;
        moving = isMoving();
        build();
        main.removeCallbacks(tick);
        main.postDelayed(tick, TICK_MS);
    }

    /** Nicht mehr zu sehen: still sein und nicht mehr zuhören. Eine Rückfrage verfällt von selbst. */
    void hide() {
        if (!visible) return;
        visible = false;
        main.removeCallbacks(tick);
        quiet();
        hideKeyboard();
    }

    void destroy() {
        destroyed = true;
        hide();
        tools.close();
        if (act.isFinishing()) forget();
    }

    /** Die letzte Frage und Antwort nicht mehr zeigen. */
    static void forget() {
        keptSaid = keptAnswer = "";
    }

    /** Von der Startseite: gleich zuhören oder gleich tippen. */
    void start(boolean listen) {
        if (!ClaudeCompanion.hasKey(act) || busy) return;
        if (listen) {
            if (!voice.listening()) tap();
        } else if (!moving) {
            field.requestFocus();
            field.post(() -> {
                InputMethodManager im = act.getSystemService(InputMethodManager.class);
                if (im != null) im.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
            });
        }
    }

    void onMicAnswer(boolean granted) {
        if (granted) listen();
        else status(Str.get(R.string.hql_search_voice_permission));
    }

    private static long now() {
        return SystemClock.elapsedRealtime();
    }

    // ------------------------------------------------------------------ fährt das Auto?

    /**
     * Mit dem Auto verbunden gilt dieselbe Regel wie dort: ohne sicheren Stillstand «fährt». Ohne Verbindung weiss das Handy
     * nur, was die Cloud zuletzt gemeldet hat; ein frischer Stand «fährt» sperrt, sonst ist man nicht im Auto.
     */
    static boolean moving(boolean linked, DriveState drive, boolean gpsLive, double kmh, boolean cloudDriving, long cloudAgeMs, long nowMs) {
        boolean m = drive.update(gpsLive, kmh, nowMs);
        return linked ? m : cloudDriving && cloudAgeMs >= 0 && cloudAgeMs < CLOUD_FRESH_MS;
    }

    private boolean isMoving() {
        CarSensors.Snapshot s = CarSensors.peek();
        CarCloud.Snapshot cs = CarCloud.car();
        boolean data = cs != null && cs.hasData();
        return moving(LinkState.running, drive, s != null && s.gpsLive(), s == null ? Double.NaN : s.speedKmh,
                data && cs.status.driving(), data ? cs.ageMs(System.currentTimeMillis()) : -1, now());
    }

    private void step() {
        if (shown != null && tools.gate.current(now()) == null) {
            voice.stop();
            finish(R.string.hql_as_expired, "The user did not confirm in time; nothing was done.");
            return;
        }
        boolean m = isMoving();
        if (m != moving) {
            moving = m;
            if (m) hideKeyboard();
            build();
        }
        if (listenNext && !VoiceAlert.speaking(VOICE)) {
            listenNext = false;
            main.postDelayed(() -> {
                if (visible && !busy && !voice.listening() && tools.done()) listen();
            }, ECHO_MS);
        }
        labels();
    }

    // ------------------------------------------------------------------ fragen

    /** Der runde Knopf: senden, was getippt ist; sonst zuhören, oder aufhören. */
    private void tap() {
        if (busy) return;
        listenNext = false;
        if (!typed().isEmpty()) {
            submit();
        } else if (VoiceAlert.speaking(VOICE)) {
            VoiceAlert.stop(act, VOICE);
        } else if (voice.listening()) {
            voice.stop();
            status = "";
        } else if (act.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            act.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } else {
            listen();
        }
        labels();
    }

    private String typed() {
        return moving ? "" : field.getText().toString().trim();
    }

    private void submit() {
        String t = typed();
        if (t.isEmpty() || busy) return;
        field.setText("");
        hideKeyboard();
        quiet();
        spoken = false;
        heard(t);
    }

    private void listen() {
        hideKeyboard();
        voice.start(act, new VoiceInput.Listener() {
            @Override
            public void onStatus(String text) {
                status(text);
            }

            @Override
            public void onText(String text) {
                spoken = true;
                heard(text);
            }

            @Override
            public void onFailed(String message) {
                status(message);
            }
        });
        labels();
    }

    private void status(String text) {
        if (destroyed) return;
        status = text;
        labels();
    }

    /** Wartet eine Aktion oder Auswahl, gilt das Gesagte zuerst ihr und bleibt auf dem Handy; alles andere ist eine neue Frage. */
    void heard(String text) {
        if (destroyed || busy) return;
        status = "";
        AssistantGate.Pending p = tools.gate.current(now());
        if (p != null) {
            AssistantGate.Answer a = AssistantGate.answer(text, Str.get(R.string.hql_as_yes), Str.get(R.string.hql_as_no));
            if (a == AssistantGate.Answer.YES) {
                confirm(p);
                return;
            }
            if (a == AssistantGate.Answer.NO) {
                cancel();
                return;
            }
        }
        List<RoutePlanner.Place> places = tools.places();
        List<PhoneBook.Entry> contacts = tools.contacts();
        if (places != null || contacts != null) {
            if (AssistantGate.answer(text, "", Str.get(R.string.hql_as_no)) == AssistantGate.Answer.NO) {
                cancel();
                return;
            }
            int i = AssistantGate.pick(text, Str.get(R.string.hql_as_ordinals), places != null ? places.size() : contacts.size());
            if (i >= 0) {
                if (places != null) go(places.get(i));
                else ask(contacts.get(i));
                return;
            }
        }
        if (tools.done()) note += "The user did not confirm or choose; nothing was done. ";
        tools.gate.cancel();
        tools.clearChoices();
        shown = null;
        send(text);
    }

    private void send(String text) {
        said = text;
        answer = "";
        failed = false;
        offer = null;
        sources = Collections.emptyList();
        tools.takeSources();
        tools.takeOffer();
        busy = true;
        build();
        scroll.scrollTo(0, 0);
        String ctx = ClaudeCompanion.context(act) + (note.isEmpty() ? "" : "\n(App note: " + note.trim() + ")");
        note = "";
        new Thread(() -> {
            ClaudeCompanion.Reply r;
            try {
                r = ClaudeCompanion.ask(act, text, ctx, tools);
            } catch (Throwable t) {
                L.w("Assistent: Fehler (" + t.getClass().getName() + ")");
                r = new ClaudeCompanion.Reply(ClaudeCompanion.Outcome.FAILED, Str.get(R.string.hql_companion_failed));
            }
            ClaudeCompanion.Reply reply = r;
            main.post(() -> {
                busy = false;
                if (!destroyed) answered(reply);
            });
        }, "hql-assistant").start();
    }

    void answered(ClaudeCompanion.Reply r) {
        failed = r.outcome != ClaudeCompanion.Outcome.OK;
        String went = tools.takeWent();
        sources = tools.takeSources();
        offer = tools.takeOffer();
        shown = tools.gate.current(now());
        answer = "";
        if (failed) {
            // Scheitert die Frage, gilt auch nichts mehr, was sie vorbereitet hat.
            tools.gate.cancel();
            tools.clearChoices();
            shown = null;
            offer = null;
            sources = Collections.emptyList();
            answer = r.text;
            say(answer, false);
        } else if (shown != null) {
            question();
        } else if (tools.places() != null || tools.contacts() != null) {
            say(Str.get(R.string.hql_as_which), true);
        } else if (went != null) {
            answer = Str.get(R.string.hql_as_went, went);
        } else {
            answer = r.text;
            say(answer, false);
        }
        keep();
        build();
    }

    private void keep() {
        keptSaid = answer.isEmpty() ? "" : said;
        keptAnswer = answer;
    }

    /** Vorgelesen wird nur, wer gesprochen gefragt hat, und nur, solange die Seite offen ist. */
    private void say(String text, boolean listenAfter) {
        if (!spoken || !visible) return;
        listenNext = listenAfter;
        VoiceAlert.say(act, text, VOICE);
    }

    // ------------------------------------------------------------------ bestätigen

    private static String title(AssistantGate.Pending p) {
        return p.contact != null ? Str.get(R.string.hql_as_ask_call, p.contact.name) : Str.get(R.string.hql_as_ask_car, p.command.label());
    }

    private void question() {
        say(title(shown) + " " + Str.get(R.string.hql_as_say_yes), true);
    }

    private void ask(PhoneBook.Entry e) {
        tools.propose(e);
        shown = tools.gate.current(now());
        question();
        build();
    }

    private void preheat() {
        quiet();
        spoken = false;
        tools.gate.propose(new CarCommand(CarCommand.Kind.CLIMATE_ON), now());
        shown = tools.gate.current(now());
        build();
    }

    private void go(RoutePlanner.Place p) {
        quiet();
        note += "The user picked a destination; the route is being calculated. ";
        answer = Str.get(R.string.hql_as_went, p.name);
        keep();
        tools.choose(p);
        build();
    }

    private void cancel() {
        quiet();
        tools.gate.cancel();
        tools.clearChoices();
        finish(R.string.hql_as_cancelled, "The user cancelled; nothing was done.");
    }

    private void finish(int text, String forClaude) {
        shown = null;
        listenNext = false;
        note += forClaude + " ";
        result(Str.get(text));
    }

    private void result(String text) {
        answer = text;
        offer = null;
        sources = Collections.emptyList();
        keep();
        build();
    }

    private void quiet() {
        listenNext = false;
        voice.stop();
        VoiceAlert.stop(act, VOICE);
        status = "";
    }

    /** Der einzige Weg zu einem Anruf oder Fahrzeugbefehl: nach dem Antippen oder einem «Ja». */
    private void confirm(AssistantGate.Pending wanted) {
        quiet();
        AssistantGate.Pending p = tools.gate.take(wanted, now());
        shown = null;
        if (p == null) {
            finish(R.string.hql_as_expired, "The user did not confirm in time; nothing was done.");
        } else if (p.contact != null) {
            AssistantTools.Done d = AssistantTools.call(act, p.contact);
            note += d.note;
            result(d.text);
            if (!d.ok) say(d.text, false);
        } else if (p.command.kind == CarCommand.Kind.FIND && isMoving()) {
            // Zwischen Rückfrage und Ja losgefahren.
            finish(R.string.hql_as_parked_only, "The car started moving; nothing was done.");
        } else {
            command(p.command);
        }
    }

    private void command(CarCommand cmd) {
        if (DemoMode.active()) {
            result(Str.get(R.string.hql_as_demo));
            return;
        }
        busy = true;
        result(Str.get(R.string.hql_cc_sending, cmd.label()));
        new Thread(() -> {
            AssistantTools.Done d = AssistantTools.command(act, cmd);
            main.post(() -> {
                busy = false;
                if (destroyed) return;
                note += d.note;
                result(d.text);
                say(d.text, false);
            });
        }, "assistant-command").start();
    }

    private void restart() {
        if (busy) return;
        quiet();
        tools.gate.cancel();
        tools.clearChoices();
        ClaudeCompanion.reset();
        shown = null;
        said = note = "";
        failed = false;
        result("");
    }

    // ------------------------------------------------------------------ aufbauen

    private void build() {
        col.removeAllViews();
        statusView = null;
        boolean ready = ClaudeCompanion.hasKey(act);
        bar.setVisibility(ready ? View.VISIBLE : View.GONE);
        // Während der Fahrt gibt es keine Tastatur, nur das Mikrofon.
        field.setEnabled(!moving && !busy);
        field.setFocusable(!moving);
        field.setFocusableInTouchMode(!moving);
        field.setHint(Str.get(moving ? R.string.hql_pa_driving : said.isEmpty() ? R.string.hql_pa_ask : R.string.hql_pa_more));
        head();
        if (!ready) {
            setup();
            return;
        }
        TextView title = PhoneUi.text(act, said.isEmpty() ? Str.get(R.string.hql_pa_title) : said, R.style.HQL_Type_HeadlineSmall, PhoneCharts.TEXT);
        title.setMaxLines(4);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(0, dp(6), 0, dp(14));
        androidx.core.view.ViewCompat.setAccessibilityHeading(title, true);
        col.addView(title);
        statusView = PhoneUi.text(act, "", R.style.HQL_Type_BodyLarge, PhoneCharts.DIM);
        statusView.setPadding(0, 0, 0, dp(12));
        androidx.core.view.ViewCompat.setAccessibilityLiveRegion(statusView, View.ACCESSIBILITY_LIVE_REGION_POLITE);
        col.addView(statusView);
        List<RoutePlanner.Place> places = tools.places();
        List<PhoneBook.Entry> contacts = tools.contacts();
        if (shown != null) pending();
        else if (!busy && (places != null || contacts != null)) choices(places, contacts);
        else if (!answer.isEmpty()) answer();
        else if (said.isEmpty()) examples();
        labels();
    }

    private void head() {
        LinearLayout r = new LinearLayout(act);
        r.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = icon(R.drawable.ic_arrow_back, Str.get(R.string.hql_back), host::back);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.setMarginStart(-dp(12));
        r.addView(back, lp);
        r.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
        if (!said.isEmpty() && !busy) {
            MaterialButton fresh = new MaterialButton(act, null, androidx.appcompat.R.attr.borderlessButtonStyle);
            fresh.setText(Str.get(R.string.hql_companion_new));
            fresh.setTextColor(PhoneCharts.ACCENT);
            fresh.setMinHeight(dp(48));
            fresh.setOnClickListener(v -> restart());
            r.addView(fresh);
        }
        col.addView(r);
    }

    private ImageView icon(int res, String label, Runnable tap) {
        ImageView iv = new ImageView(act);
        iv.setImageResource(res);
        iv.setImageTintList(ColorStateList.valueOf(PhoneCharts.TEXT));
        iv.setContentDescription(label);
        int p = dp(12);
        iv.setPadding(p, p, p, p);
        iv.setBackground(new RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), null, null));
        iv.setOnClickListener(v -> tap.run());
        return iv;
    }

    /** Ohne Schlüssel: was er bringt und wo man ihn einträgt; die einfachen Sprachbefehle gehen auch so. */
    private void setup() {
        TextView t = PhoneUi.text(act, Str.get(R.string.hql_pa_title), R.style.HQL_Type_HeadlineMedium, PhoneCharts.TEXT);
        t.setPadding(0, dp(6), 0, dp(10));
        col.addView(t);
        boolean old = !ClaudeCompanion.supported();
        TextView b = PhoneUi.text(act, Str.get(old ? R.string.hql_companion_old_android : R.string.hql_pa_need), R.style.HQL_Type_BodyLarge, PhoneCharts.TEXT);
        b.setPadding(0, 0, 0, dp(10));
        col.addView(b);
        if (!old) {
            MaterialButton m = PhoneUi.primary(act, Str.get(R.string.hql_pa_need_button), 0);
            m.setOnClickListener(v -> CompanionSetup.show(act, this::build));
            col.addView(m, wide());
        }
        col.addView(direct());
    }

    private LinearLayout direct() {
        return PhoneUi.row(act, R.drawable.hql_ph_microphone, Str.get(R.string.hql_pa_direct), Str.get(R.string.hql_pa_direct_sub), "", () ->
                act.startActivity(new Intent(act, CarControlActivity.class).putExtra(CarControlActivity.EXTRA_WHAT, CarControlActivity.VOICE)));
    }

    private LinearLayout.LayoutParams wide() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        lp.setMargins(0, dp(10), 0, dp(14));
        return lp;
    }

    private void examples() {
        int[] texts = moving ? new int[]{} : new int[]{R.string.hql_pa_ex_trip, R.string.hql_as_ex_battery, R.string.hql_as_ex_route, R.string.hql_as_ex_climate};
        if (texts.length > 0) col.addView(PhoneUi.text(act, Str.get(R.string.hql_as_examples), R.style.HQL_Type_BodySmall, PhoneCharts.DIM));
        for (int id : texts) {
            TextView t = PhoneUi.text(act, Str.get(id), R.style.HQL_Type_BodyLarge, PhoneCharts.TEXT);
            t.setMinHeight(dp(52));
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setBackground(PhoneUi.ripple());
            // Ins Feld, nicht gleich senden: der Ort im Beispiel ist erfunden.
            t.setOnClickListener(v -> {
                field.setText(Str.get(id));
                field.setSelection(field.length());
                start(false);
            });
            col.addView(t);
            col.addView(PhoneUi.line(act));
        }
        col.addView(direct());
        col.addView(PhoneUi.line(act));
        col.addView(PhoneUi.row(act, R.drawable.hql_ph_gear_six, Str.get(R.string.hql_settings), "", "",
                () -> CompanionSetup.show(act, this::build)));
        TextView n = PhoneUi.text(act, Str.get(ClaudeCompanion.location(act) ? R.string.hql_as_note_location : R.string.hql_as_note),
                R.style.HQL_Type_BodySmall, PhoneCharts.DIM);
        n.setPadding(0, dp(12), 0, 0);
        col.addView(n);
    }

    private void answer() {
        if (!sources.isEmpty() && !moving) col.addView(sources());
        if (failed) {
            col.addView(PhoneUi.text(act, answer, R.style.HQL_Type_BodyLarge, PhoneCharts.WARN));
            return;
        }
        String[] parts = answer.split("\n\n");
        for (int i = 0; i < parts.length && (i == 0 || !moving); i++) {
            // Zuerst die Antwort, dann das Nötigste dazu.
            TextView t = PhoneUi.text(act, parts[i], i == 0 && parts.length > 1 ? R.style.HQL_Type_TitleMedium : R.style.HQL_Type_BodyLarge, PhoneCharts.TEXT);
            t.setLineSpacing(0, 1.12f);
            t.setPadding(0, 0, 0, dp(10));
            t.setTextIsSelectable(!moving);
            if (moving) {
                t.setMaxLines(LINES_MOVING);
                t.setEllipsize(TextUtils.TruncateAt.END);
            }
            col.addView(t);
        }
        if (offer == null) return;
        AssistantTools.Offer o = offer;
        boolean known = !Double.isNaN(o.trip.arrivalPct) && !o.trip.stuck;
        MaterialButton open = PhoneUi.primary(act, Str.get(!known ? R.string.hql_pa_open : o.trip.stops > 0 ? R.string.hql_pa_open_stops
                : R.string.hql_pa_open_direct), R.drawable.hql_ph_path);
        open.setOnClickListener(v -> {
            quiet();
            note += "The user opened the checked trip. ";
            host.route(o.place, null, false);
        });
        col.addView(open, wide());
        if (!moving && CarCloudStore.supported() && CarOrders.enabled(act)) {
            col.addView(PhoneUi.line(act));
            col.addView(PhoneUi.row(act, R.drawable.hql_ph_fan, Str.get(R.string.hql_pa_preheat), "", "", this::preheat));
        }
    }

    /** Woher die Zahlen kommen: höchstens drei schmale Felder nebeneinander. */
    private LinearLayout sources() {
        LinearLayout r = new LinearLayout(act);
        r.setPadding(0, 0, 0, dp(18));
        for (int i = 0; i < 3 && i < sources.size(); i++) {
            AssistantTools.Source s = sources.get(i);
            LinearLayout f = new LinearLayout(act);
            f.setOrientation(LinearLayout.VERTICAL);
            f.setPadding(dp(12), dp(10), dp(8), dp(10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(PhoneCharts.TRACK);
            bg.setCornerRadius(dp(12));
            f.setBackground(bg);
            ImageView iv = new ImageView(act);
            iv.setImageResource(s.icon);
            iv.setImageTintList(ColorStateList.valueOf(PhoneCharts.TEXT));
            f.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView t = PhoneUi.text(act, Str.get(s.title), R.style.HQL_Type_BodyMedium, PhoneCharts.TEXT);
            t.setPadding(0, dp(4), 0, 0);
            f.addView(t);
            TextView v = PhoneUi.text(act, s.value, R.style.HQL_Type_BodySmall, PhoneCharts.DIM);
            v.setMaxLines(3);
            v.setEllipsize(TextUtils.TruncateAt.END);
            f.addView(v);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.setMarginStart(dp(8));
            r.addView(f, lp);
        }
        return r;
    }

    private void choices(List<RoutePlanner.Place> places, List<PhoneBook.Entry> contacts) {
        col.addView(PhoneUi.text(act, Str.get(R.string.hql_as_which), R.style.HQL_Type_TitleMedium, PhoneCharts.TEXT));
        int n = places != null ? places.size() : contacts.size();
        for (int i = 0; i < n; i++) {
            if (i > 0) col.addView(PhoneUi.line(act));
            if (places != null) {
                RoutePlanner.Place p = places.get(i);
                String detail = p.detail == null || p.detail.equals(p.name) ? "" : p.detail;
                col.addView(PhoneUi.row(act, R.drawable.hql_ph_map_pin, (i + 1) + ". " + p.name, detail, "", () -> go(p)));
            } else {
                PhoneBook.Entry e = contacts.get(i);
                col.addView(PhoneUi.row(act, R.drawable.hql_ph_user, (i + 1) + ". " + e.name,
                        e.label.isEmpty() ? e.number : e.label + " · " + e.number, "", () -> {
                            quiet();
                            ask(e);
                        }));
            }
        }
        col.addView(cancelButton());
    }

    private void pending() {
        AssistantGate.Pending p = shown;
        col.addView(PhoneUi.text(act, title(p), R.style.HQL_Type_TitleMedium, PhoneCharts.TEXT));
        String detail = p.contact == null ? Str.get(R.string.hql_as_to_car)
                : p.contact.name.equals(p.contact.number) ? "" : p.contact.label.isEmpty() ? p.contact.number : p.contact.label + " · " + p.contact.number;
        if (!detail.isEmpty()) {
            TextView d = PhoneUi.text(act, detail, R.style.HQL_Type_BodyMedium, PhoneCharts.DIM);
            d.setPadding(0, dp(4), 0, dp(4));
            col.addView(d);
        }
        MaterialButton yes = PhoneUi.primary(act, Str.get(p.contact != null ? R.string.hql_as_call : R.string.hql_as_confirm),
                p.contact != null ? R.drawable.hql_ph_phone : 0);
        yes.setOnClickListener(v -> confirm(p));
        LinearLayout.LayoutParams lp = wide();
        lp.bottomMargin = dp(4);
        col.addView(yes, lp);
        col.addView(cancelButton());
    }

    private View cancelButton() {
        MaterialButton b = new MaterialButton(act, null, androidx.appcompat.R.attr.borderlessButtonStyle);
        b.setText(Str.get(R.string.hql_cancel));
        b.setTextColor(PhoneCharts.ACCENT);
        b.setOnClickListener(v -> cancel());
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        return b;
    }

    /** Was sich ohne Umbau ändert: Statuszeile und der runde Knopf. */
    private void labels() {
        boolean talking = VoiceAlert.speaking(VOICE);
        boolean send = !typed().isEmpty();
        int res = send ? R.drawable.hql_ph_arrow_right : talking || voice.listening() ? R.drawable.hql_ph_x : R.drawable.hql_ph_microphone_fill;
        go.setImageResource(res);
        go.setContentDescription(Str.get(send ? R.string.hql_pa_send : talking || voice.listening() ? R.string.hql_as_stop : R.string.hql_as_speak));
        go.setEnabled(!busy);
        go.setAlpha(busy ? 0.4f : 1f);
        if (statusView == null) return;
        String s = busy && answer.isEmpty() ? Str.get(R.string.hql_as_wait) : status;
        if (!s.contentEquals(statusView.getText())) statusView.setText(s);
        statusView.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void hideKeyboard() {
        field.clearFocus();
        InputMethodManager im = act.getSystemService(InputMethodManager.class);
        if (im != null) im.hideSoftInputFromWindow(field.getWindowToken(), 0);
    }

    private int dp(float d) {
        return Math.round(d * act.getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ die App dahinter

    private AssistantTools.Env env() {
        return new AssistantTools.AppEnv(act) {
            @Override
            public boolean moving() {
                return moving;
            }

            @Override
            public double[] position() {
                double[] me = RoutePlanner.lastKnown(app);
                return me == null ? new double[]{Double.NaN, Double.NaN} : me;
            }

            /** Auf dem Handy öffnet ein Ziel die Seite «Route»; die laufende Fahrt im Auto bleibt, wie sie ist. */
            @Override
            public void go(RoutePlanner.Place to, List<RoutePlanner.Place> via, boolean round) {
                main.post(() -> {
                    if (visible && !destroyed) host.route(to, via, round);
                });
            }

            @Override
            public AssistantTools.Trip check(RoutePlanner.Place to) throws Exception {
                RoutePlanner.Place from = PhoneRoute.origin(app, false);
                if (from == null) return null;
                RoutePlanner d = RoutePlanner.draft(app);
                RoutePlanner.Plan p = d.planDraft(from, to, new ArrayList<>(), false, 0);
                CarCloud.Snapshot cs = CarCloud.car();
                double soc = cs.hasData() && !Double.isNaN(cs.status.socBest()) ? cs.status.socBest() : new Config(app).socPct();
                return trip(p, Double.isNaN(soc) ? null : PhoneRoute.chargeFor(d, soc));
            }
        };
    }

    /** Rein: aus Route und Ladeplan die Zahlen für die Antwort. */
    static AssistantTools.Trip trip(RoutePlanner.Plan p, ChargePlanner.Result cp) {
        AssistantTools.Trip t = new AssistantTools.Trip();
        t.km = p.totalKm;
        t.seconds = p.totalSeconds;
        t.tempC = p.destCode >= 0 ? p.destTemp : Double.NaN;
        if (cp == null || !(cp.capacityKwh > 0) || cp.kwhCum.length == 0) return t;
        t.startPct = cp.socNow;
        t.arrivalPct = cp.socNow - cp.kwhCum[cp.kwhCum.length - 1] / cp.capacityKwh * 100;
        t.stops = cp.stops.size();
        t.chargeMinutes = cp.chargeMinutes;
        t.stuck = cp.outcome == ChargePlanner.Outcome.NO_CHARGER;
        return t;
    }
}
