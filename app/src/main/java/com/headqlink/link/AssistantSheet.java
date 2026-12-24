package com.headqlink.link;

import android.content.Context;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextUtils;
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
 * Panel «Assistent»: sprechen, kurze Antwort hören und sehen, und eine Karte mit der Aktion, die noch bestätigt werden
 * muss. Nach der Rückfrage hört das Panel einmal selbst zu, damit ein gesprochenes «Ja» genügt. Getippt wird nie.
 */
final class AssistantSheet implements CarScreen {
    private static final String VOICE = "companion";
    private static final long TICK_MS = 500;
    /** Zwischen dem Ende der Ansage und dem Zuhören: der Lautsprecher klingt nach. */
    private static final long ECHO_MS = 400;
    private static final int LINES_MOVING = 5;
    private static final int LINES_PARKED = 9;

    /** Erfundener Stand für Vorschaubilder: «leer», «antwort», «anruf», «fahrzeug», «auswahl»; null im Betrieb. */
    static String preview;

    private Host host;
    private Context c;
    private Look.Colors k;
    private FrameLayout root;
    private AssistantTools tools;
    private final VoiceInput voice = new VoiceInput();
    private boolean destroyed;
    private boolean busy;
    private boolean failed;
    private boolean ready;
    private boolean moving;
    /** Nach der Ansage einmal zuhören. */
    private boolean listenNext;
    private AssistantGate.Pending shown;
    private String said = "";
    private String answer = "";
    private String status = "";
    /** Was die App seit der letzten Frage getan hat; geht mit der nächsten an Claude. */
    private String note = "";
    private TextView statusView;
    private TextView micLabel;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            step();
            root.postDelayed(this, TICK_MS);
        }
    };

    @Override
    public View create(Host h) {
        host = h;
        c = h.context();
        k = CarTheme.colors();
        root = new FrameLayout(c);
        tools = new AssistantTools(AssistantTools.app(c, h));
        ready = preview != null || ClaudeCompanion.hasKey(c);
        moving = h.moving();
        if (preview != null) fake(preview);
        build();
        root.postDelayed(tick, TICK_MS);
        return root;
    }

    @Override
    public void destroy() {
        destroyed = true;
        tools.close();
        voice.stop();
        root.removeCallbacks(tick);
        VoiceAlert.stop(c, VOICE);
    }

    /** Ein Gespräch oder eine Rückfrage überlebt den Wechsel von Tag auf Nacht. */
    @Override
    public boolean keepOnThemeChange() {
        return busy || voice.listening() || VoiceAlert.speaking(VOICE) || tools.done();
    }

    private static long now() {
        return SystemClock.elapsedRealtime();
    }

    private void step() {
        AssistantGate.Pending p = tools.gate.current(now());
        if (shown != null && p == null) {
            // Verfallen: nicht bestätigt heisst abgebrochen.
            voice.stop();
            finish(R.string.hql_as_expired, "The user did not confirm in time; nothing was done.");
            return;
        }
        if (moving != host.moving()) {
            moving = !moving;
            build();
        }
        if (listenNext && !VoiceAlert.speaking(VOICE)) {
            listenNext = false;
            root.postDelayed(() -> {
                if (!destroyed && !busy && !voice.listening() && tools.done()) listen();
            }, ECHO_MS);
        }
        labels();
    }

    // ------------------------------------------------------------------ sprechen

    /** Tippen: spricht der Assistent, verstummt er; hört er zu, hört er auf; sonst hört er zu. */
    private void tap() {
        if (busy) return;
        listenNext = false;
        if (VoiceAlert.speaking(VOICE)) {
            VoiceAlert.stop(c, VOICE);
        } else if (voice.listening()) {
            voice.stop();
            status = "";
        } else {
            listen();
        }
        labels();
    }

    private void listen() {
        voice.start(c, new VoiceInput.Listener() {
            @Override
            public void onStatus(String text) {
                status(text);
            }

            @Override
            public void onText(String text) {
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
    private void heard(String text) {
        if (destroyed || busy) return;
        status = "";
        AssistantGate.Pending p = tools.gate.current(now());
        if (p != null) {
            switch (AssistantGate.answer(text, Str.get(R.string.hql_as_yes), Str.get(R.string.hql_as_no))) {
                case YES:
                    confirm(p);
                    return;
                case NO:
                    cancel();
                    return;
                default:
                    break;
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
        busy = true;
        build();
        String ctx = ClaudeCompanion.context(c) + (note.isEmpty() ? "" : "\n(App note: " + note.trim() + ")");
        note = "";
        new Thread(() -> {
            ClaudeCompanion.Reply r;
            try {
                r = ClaudeCompanion.ask(c, text, ctx, tools);
            } catch (Throwable t) {
                L.w("compañero: fallo (" + t.getClass().getName() + ")");
                r = new ClaudeCompanion.Reply(ClaudeCompanion.Outcome.FAILED, Str.get(R.string.hql_companion_failed));
            }
            ClaudeCompanion.Reply reply = r;
            host.post(() -> {
                busy = false;
                if (!destroyed) answered(reply);
            });
        }, "hql-assistant").start();
    }

    private void answered(ClaudeCompanion.Reply r) {
        failed = r.outcome != ClaudeCompanion.Outcome.OK;
        String went = tools.takeWent();
        shown = tools.gate.current(now());
        if (failed) {
            // Scheitert die Frage, gilt auch nichts mehr, was sie vorbereitet hat.
            tools.gate.cancel();
            tools.clearChoices();
            shown = null;
            answer = r.text;
            say(answer, false);
        } else if (shown != null) {
            answer = "";
            question();
        } else if (tools.places() != null || tools.contacts() != null) {
            answer = "";
            say(choices(), true);
        } else if (went != null) {
            answer = Str.get(R.string.hql_as_went, went);
            say(answer, false);
        } else {
            answer = r.text;
            say(answer, false);
        }
        build();
    }

    private void say(String text, boolean listenAfter) {
        listenNext = listenAfter;
        VoiceAlert.say(c, text, VOICE);
    }

    private String choices() {
        StringBuilder b = new StringBuilder(Str.get(R.string.hql_as_which));
        List<RoutePlanner.Place> places = tools.places();
        List<PhoneBook.Entry> contacts = tools.contacts();
        for (int i = 0; places != null && i < places.size(); i++) b.append(' ').append(i + 1).append(": ").append(places.get(i).name).append('.');
        for (int i = 0; contacts != null && i < contacts.size(); i++) {
            PhoneBook.Entry e = contacts.get(i);
            b.append(' ').append(i + 1).append(": ").append(e.name).append(e.label.isEmpty() ? "" : ", " + e.label).append('.');
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ bestätigen

    private String title(AssistantGate.Pending p) {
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

    private void go(RoutePlanner.Place p) {
        quiet();
        tools.choose(p);
        note += "The user picked a destination; the route is being calculated. ";
        answer = Str.get(R.string.hql_as_went, p.name);
        say(answer, false);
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
        answer = Str.get(text);
        build();
    }

    private void quiet() {
        listenNext = false;
        voice.stop();
        VoiceAlert.stop(c, VOICE);
        status = "";
    }

    /** Der einzige Weg zu einem Anruf oder Fahrzeugbefehl: nach dem Antippen oder einem gesprochenen «Ja». */
    private void confirm(AssistantGate.Pending wanted) {
        quiet();
        AssistantGate.Pending p = tools.gate.take(wanted, now());
        shown = null;
        if (p == null) {
            finish(R.string.hql_as_expired, "The user did not confirm in time; nothing was done.");
        } else if (p.contact != null) {
            call(p.contact);
        } else if (p.command.kind == CarCommand.Kind.FIND && host.moving()) {
            // Zwischen Rückfrage und Ja losgefahren.
            finish(R.string.hql_as_parked_only, "The car started moving; nothing was done.");
        } else {
            command(p.command);
        }
    }

    private void call(PhoneBook.Entry e) {
        switch (PhoneBook.dial(c, e.number)) {
            case OK:
                note += "The user confirmed; the call was started. ";
                answer = Str.get(R.string.hql_ph_calling, e.name);
                build();
                return;
            case EMERGENCY:
                answer = Str.get(R.string.hql_ph_emergency);
                break;
            case NO_PERMISSION:
                answer = Str.get(R.string.hql_ph_no_dial);
                break;
            default:
                answer = Str.get(R.string.hql_ph_on_phone);
                break;
        }
        note += "The call could not be started. ";
        say(answer, false);
        build();
    }

    private void command(CarCommand cmd) {
        if (DemoMode.active()) {
            // In der Vorführung ist auch das Auto erfunden: nichts senden.
            answer = Str.get(R.string.hql_as_demo);
            build();
            return;
        }
        busy = true;
        answer = Str.get(R.string.hql_cc_sending, cmd.label());
        build();
        new Thread(() -> {
            String result;
            boolean good = false;
            boolean sent = true;
            try {
                good = CarOrders.send(c, cmd);
                result = good ? Str.get(R.string.hql_as_done, cmd.label()) : Str.get(R.string.hql_cc_sent, cmd.label());
                if (cmd.kind == CarCommand.Kind.CLIMATE_ON || cmd.kind == CarCommand.Kind.CLIMATE_OFF || cmd.kind == CarCommand.Kind.DEFROST) {
                    CarOrders.noteClimate(c, cmd);
                }
            } catch (Exception e) {
                sent = false;
                L.w("Assistent: Befehl " + cmd + " fehlgeschlagen: " + Http.safeError(e));
                result = CarControlActivity.failureText(cmd, e);
            }
            String text = result;
            String forClaude = good ? "The user confirmed and the car carried out the command. "
                    : sent ? "The user confirmed and the command was sent, but the car has not acknowledged it. "
                    : "The user confirmed, but the command failed. ";
            host.post(() -> {
                busy = false;
                if (destroyed) return;
                note += forClaude;
                answer = text;
                say(text, false);
                build();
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
        said = answer = note = "";
        failed = false;
        build();
    }

    // ------------------------------------------------------------------ aufbauen

    private void build() {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(40, 4, 40, 28);
        statusView = micLabel = null;
        List<RoutePlanner.Place> places = tools.places();
        List<PhoneBook.Entry> contacts = tools.contacts();
        if (!ready) {
            col.addView(paragraph(30, k.text, Str.get(ClaudeCompanion.supported() ? R.string.hql_companion_no_key : R.string.hql_companion_old_android), 8));
            swap(col);
            return;
        }
        // Wartet eine Aktion, ist ihre Bestätigung die Hauptaktion, nicht das Mikrofon.
        LinearLayout mic = button("", R.drawable.hql_ph_microphone_fill, shown == null, v -> tap());
        micLabel = (TextView) mic.getChildAt(1);
        col.addView(mic, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 104));
        statusView = paragraph(26, k.dim, "", 2);
        statusView.setPadding(4, 14, 4, 0);
        col.addView(statusView);
        if (!said.isEmpty()) {
            TextView y = paragraph(26, k.dim, "«" + said + "»", 2);
            y.setPadding(4, 14, 4, 0);
            col.addView(y);
        }
        if (shown != null) {
            pendingCard(col);
        } else if (places != null || contacts != null) {
            TextView t = paragraph(30, k.text, Str.get(R.string.hql_as_which), 2);
            t.setPadding(4, 14, 4, 6);
            col.addView(t);
            for (int i = 0; places != null && i < places.size(); i++) {
                RoutePlanner.Place p = places.get(i);
                if (i > 0) col.addView(line());
                col.addView(choice(i, p.name, p.detail, v -> go(p)));
            }
            for (int i = 0; contacts != null && i < contacts.size(); i++) {
                PhoneBook.Entry e = contacts.get(i);
                if (i > 0) col.addView(line());
                col.addView(choice(i, e.name, e.label.isEmpty() ? e.number : e.label + " · " + e.number, v -> ask(e)));
            }
        } else if (!answer.isEmpty()) {
            TextView a = paragraph(32, failed ? k.warn : k.text, answer, moving ? LINES_MOVING : LINES_PARKED);
            a.setLineSpacing(0, 1.15f);
            a.setPadding(4, 14, 4, 0);
            col.addView(a);
        } else if (said.isEmpty()) {
            examples(col);
        }
        col.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1f));
        if (shown == null && (places != null || contacts != null)) {
            col.addView(button(Str.get(R.string.hql_cancel), 0, false, v -> cancel()), wide());
        } else if (shown == null && !said.isEmpty() && !busy) {
            col.addView(button(Str.get(R.string.hql_companion_new), 0, false, v -> restart()), wide());
        } else if (said.isEmpty()) {
            col.addView(paragraph(22, k.dim, Str.get(preview != null || !ClaudeCompanion.location(c) ? R.string.hql_as_note : R.string.hql_as_note_location), 4));
        }
        swap(col);
        labels();
    }

    private void pendingCard(LinearLayout col) {
        AssistantGate.Pending p = shown;
        TextView t = paragraph(36, k.text, title(p), 3);
        t.setTypeface(CarKit.MEDIUM, Typeface.NORMAL);
        t.setPadding(4, 26, 4, 0);
        col.addView(t);
        String detail = p.contact == null ? Str.get(R.string.hql_as_to_car)
                : p.contact.name.equals(p.contact.number) ? "" : p.contact.label.isEmpty() ? p.contact.number : p.contact.label + " · " + p.contact.number;
        if (!detail.isEmpty()) {
            TextView d = paragraph(26, k.dim, detail, 2);
            d.setPadding(4, 8, 4, 0);
            col.addView(d);
        }
        LinearLayout r = new LinearLayout(c);
        r.setPadding(0, 26, 0, 0);
        r.addView(button(Str.get(p.contact != null ? R.string.hql_as_call : R.string.hql_as_confirm),
                p.contact != null ? R.drawable.hql_ph_phone : 0, true, v -> confirm(p)), new LinearLayout.LayoutParams(0, 104, 1f));
        r.addView(new View(c), new LinearLayout.LayoutParams(12, 1));
        r.addView(button(Str.get(R.string.hql_cancel), 0, false, v -> cancel()), new LinearLayout.LayoutParams(0, 104, 1f));
        col.addView(r);
        TextView hint = paragraph(26, k.dim, Str.get(R.string.hql_as_say_yes), 1);
        hint.setPadding(4, 18, 4, 0);
        col.addView(hint);
    }

    private void examples(LinearLayout col) {
        TextView h = paragraph(24, k.dim, Str.get(R.string.hql_as_examples), 1);
        h.setPadding(4, 16, 4, 6);
        col.addView(h);
        int[] texts = {R.string.hql_as_ex_battery, R.string.hql_as_ex_route, R.string.hql_as_ex_call, R.string.hql_as_ex_climate};
        for (int i = 0; i < texts.length; i++) {
            if (i > 0) col.addView(line());
            TextView t = paragraph(28, k.text, Str.get(texts[i]), 2);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(4, 0, 4, 0);
            col.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 76));
        }
    }

    /** Was sich ohne Umbau ändert: Beschriftung des Mikrofons und Statuszeile. */
    private void labels() {
        if (micLabel == null) return;
        boolean talking = VoiceAlert.speaking(VOICE);
        String m = Str.get(busy ? R.string.hql_as_wait : talking || voice.listening() ? R.string.hql_as_stop : R.string.hql_as_speak);
        if (!m.contentEquals(micLabel.getText())) micLabel.setText(m);
        String s = voice.listening() || !status.isEmpty() ? status : "";
        if (!s.contentEquals(statusView.getText())) statusView.setText(s);
        statusView.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------------ Bausteine

    private void swap(View v) {
        root.removeAllViews();
        root.addView(v, CarStyle.match());
    }

    private static LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 84);
    }

    private TextView paragraph(int size, int color, String s, int lines) {
        TextView t = CarStyle.text(c, s, size, color);
        t.setTypeface(CarKit.REGULAR, Typeface.NORMAL);
        t.setFontFeatureSettings("tnum");
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private TextView oneLine(int size, int color, String s, boolean medium) {
        TextView t = paragraph(size, color, s, 1);
        t.setTypeface(medium ? CarKit.MEDIUM : CarKit.REGULAR, Typeface.NORMAL);
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        return t;
    }

    private View line() {
        View v = new View(c);
        v.setBackgroundColor(k.line);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    private View choice(int i, String name, String detail, View.OnClickListener on) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = oneLine(30, k.accent, String.valueOf(i + 1), true);
        r.addView(n, new LinearLayout.LayoutParams(44, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(oneLine(28, k.text, name, true));
        if (detail != null && !detail.isEmpty()) t.addView(oneLine(24, k.dim, detail, false));
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 88));
        r.setContentDescription(name);
        r.setOnClickListener(v -> {
            quiet();
            on.onClick(v);
        });
        return r;
    }

    private LinearLayout button(String label, int icon, boolean primary, View.OnClickListener on) {
        LinearLayout b = new LinearLayout(c);
        b.setGravity(Gravity.CENTER);
        b.setPadding(20, 0, 20, 0);
        int fg = primary ? k.onPrimary : k.text;
        if (icon != 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(36, 36);
            lp.rightMargin = 14;
            b.addView(CarColumn.icon(c, icon, fg), lp);
        }
        b.addView(oneLine(28, fg, label, true));
        b.setBackground(CarStyle.round(primary ? k.primary : k.card, CarTheme.look() == Look.BOLD ? 42 : 20));
        b.setOnClickListener(on);
        return b;
    }

    private void fake(String state) {
        switch (state) {
            case "anruf":
                said = "Rufe Anna an";
                PhoneBook.Entry e = new PhoneBook.Entry();
                e.name = "Anna Muster";
                e.number = "079 000 00 00";
                e.label = "Mobil";
                tools.propose(e);
                break;
            case "fahrzeug":
                said = "Mach die Klimaanlage an";
                tools.gate.propose(new CarCommand(CarCommand.Kind.CLIMATE_ON), now());
                break;
            case "auswahl":
                said = "Navigiere zum Bahnhof";
                List<RoutePlanner.Place> l = new ArrayList<>();
                for (String n : new String[]{"Bahnhof Beispielstadt", "Bahnhof Musterhausen Nord", "Bahnhofplatz"}) {
                    RoutePlanner.Place p = new RoutePlanner.Place();
                    p.name = n;
                    p.detail = "Beispielstadt";
                    l.add(p);
                }
                tools.show(l);
                break;
            case "antwort":
                said = "Reicht der Akku bis ans Ziel?";
                answer = "Ja, mit einem Ladestopp. Du kommst mit etwa 18 Prozent an und bist ungefähr um 16:40 Uhr dort.";
                break;
            default:
                break;
        }
        shown = tools.gate.current(now());
    }
}
