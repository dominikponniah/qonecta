package com.headqlink.link;

import android.content.Context;
import android.os.SystemClock;

import com.andrerinas.openheadunit.R;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Was Claude im Auto tun darf. Die Werkzeuge lesen den Fahrzeug- und Routenstand, setzen ein Ziel oder legen einen Anruf
 * oder Fahrzeugbefehl in die Sperre (AssistantGate); ausführen können sie keines von beiden. Kontakte und Ziele werden auf
 * dem Handy gesucht: Claude erfährt nur, wie viele Treffer es gibt. Orte und Position nennt die App Claude nur mit der
 * Einwilligung aus den Einstellungen. Das Protokoll enthält weder Namen noch Orte.
 */
final class AssistantTools {
    static final int MAX_CHOICES = 4;
    static final int MAX_CHOICES_MOVING = 3;

    static final String CAR = "get_car_status";
    static final String ROUTE = "get_route";
    static final String LOCATION = "get_location";
    static final String DESTINATION = "set_destination";
    static final String CALL = "propose_call";
    static final String COMMAND = "propose_car_command";
    /** Nur auf dem Handy: Reicht der Akku bis zu einem Ort? */
    static final String CHECK = "check_trip";

    /** Die App dahinter; in Tests eine erfundene. */
    interface Env {
        CarCloud.Snapshot car();

        /** null ohne Route. */
        RouteInfo route();

        List<SavedPlaces.Saved> saved();

        List<RoutePlanner.Place> search(String q) throws Exception;

        void go(RoutePlanner.Place to, List<RoutePlanner.Place> via, boolean round);

        /** null: das Telefon ist im Auto nicht eingeschaltet oder die Kontakte sind nicht erlaubt. */
        List<PhoneBook.Entry> contacts();

        /** Sind Fahrzeugbefehle eingeschaltet und ist die PIN gespeichert? */
        boolean commandsOn();

        /** Unbekannt zählt als fahrend. */
        boolean moving();

        boolean locationAllowed();

        /** Breite, Länge; NaN ohne GPS. */
        double[] position();

        long now();

        /** Rechnet eine Route zur Probe, ohne etwas zu ändern; null: nicht möglich (kein Standort und kein Zuhause). */
        default Trip check(RoutePlanner.Place to) throws Exception {
            return null;
        }
    }

    /** Eine zur Probe gerechnete Route. */
    static final class Trip {
        double km;
        long seconds;
        /** Akku am Ziel ohne Laden, auch negativ; NaN, wenn der Akkustand nicht bekannt ist. */
        double arrivalPct = Double.NaN;
        double startPct = Double.NaN;
        int stops;
        double chargeMinutes;
        /** Auch mit Laden nicht erreichbar. */
        boolean stuck;
        double tempC = Double.NaN;
    }

    /** Woher eine Antwort ihre Zahlen hat; das Handy zeigt es über der Antwort. */
    static final class Source {
        final int icon;
        final int title;
        final String value;

        Source(int icon, int title, String value) {
            this.icon = icon;
            this.title = title;
            this.value = value;
        }
    }

    /** Die geprüfte Route, die der Nutzer mit einem Tippen öffnen kann. */
    static final class Offer {
        final RoutePlanner.Place place;
        final Trip trip;

        Offer(RoutePlanner.Place place, Trip trip) {
            this.place = place;
            this.trip = trip;
        }
    }

    /** Was aus einer bestätigten Aktion wurde: für den Nutzer und, als Hinweis, für Claude. */
    static final class Done {
        final String text;
        final String note;
        final boolean ok;

        Done(String text, String note, boolean ok) {
            this.text = text;
            this.note = note;
            this.ok = ok;
        }
    }

    /** Antwort eines Werkzeugs an Claude. */
    static final class Result {
        final String text;
        final boolean error;

        Result(String text, boolean error) {
            this.text = text;
            this.error = error;
        }
    }

    final AssistantGate gate = new AssistantGate();
    private final Env env;
    /** Auf dem Handy: mit Probe-Route und Antworten zum Lesen. */
    final boolean phone;
    private volatile boolean closed;
    private final java.util.LinkedHashMap<String, Source> sources = new java.util.LinkedHashMap<>();
    private Offer offer;
    private List<RoutePlanner.Place> places;
    private List<PhoneBook.Entry> contacts;
    /** Zuletzt gesetztes Ziel, für die Ansage. */
    private String went;

    AssistantTools(Env env) {
        this(env, false);
    }

    AssistantTools(Env env, boolean phone) {
        this.env = env;
        this.phone = phone;
    }

    /** Quellen der letzten Antwort; danach leer. */
    synchronized List<Source> takeSources() {
        List<Source> l = new ArrayList<>(sources.values());
        sources.clear();
        return l;
    }

    synchronized Offer takeOffer() {
        Offer o = offer;
        offer = null;
        return o;
    }

    private synchronized void source(String key, int icon, int title, String value) {
        if (!value.isEmpty()) sources.put(key, new Source(icon, title, value));
    }

    /** Das Panel ist zu: eine noch laufende Antwort löst nichts mehr aus. */
    void close() {
        closed = true;
        gate.cancel();
        clearChoices();
    }

    synchronized List<RoutePlanner.Place> places() {
        return places;
    }

    synchronized List<PhoneBook.Entry> contacts() {
        return contacts;
    }

    synchronized void clearChoices() {
        places = null;
        contacts = null;
    }

    synchronized String takeWent() {
        String s = went;
        went = null;
        return s;
    }

    boolean locationAllowed() {
        return env.locationAllowed();
    }

    /** Jetzt ist der Nutzer dran (Bestätigung, Auswahl) oder das Ziel steht: Claude muss dazu nichts mehr sagen. */
    synchronized boolean done() {
        return places != null || contacts != null || went != null || gate.current(env.now()) != null;
    }

    Result run(String name, Map<String, Object> in) {
        if (closed) return fail("The assistant was closed.");
        L.i("Assistent: Werkzeug " + (known(name) ? name : "unbekannt"));
        try {
            switch (name) {
                case CAR:
                    return carStatus();
                case ROUTE:
                    return route();
                case LOCATION:
                    return location();
                case CHECK:
                    return check(string(in, "place"));
                case DESTINATION:
                    return destination(string(in, "query"));
                case CALL:
                    return call(string(in, "who"));
                case COMMAND:
                    return command(string(in, "command"), in.get("temperature_c"));
                default:
                    return fail("Unknown tool.");
            }
        } catch (Exception e) {
            L.w("Assistent: Werkzeug fehlgeschlagen: " + Http.safeError(e));
            return fail("The app could not do that right now.");
        }
    }

    private static boolean known(String n) {
        return CHECK.equals(n) || CAR.equals(n) || ROUTE.equals(n) || LOCATION.equals(n) || DESTINATION.equals(n) || CALL.equals(n) || COMMAND.equals(n);
    }

    private static String string(Map<String, Object> in, String key) {
        Object v = in.get(key);
        return v instanceof String ? ((String) v).trim() : "";
    }

    private static Result ok(JSONObject o) {
        return new Result(o.toString(), false);
    }

    private static Result ok(String s) {
        return new Result(s, false);
    }

    private static Result fail(String s) {
        return new Result(s, true);
    }

    // ------------------------------------------------------------------ lesen

    private Result carStatus() throws JSONException {
        CarCloud.Snapshot s = env.car();
        JSONObject o = new JSONObject();
        o.put("moving", env.moving());
        if (s == null || !s.hasData()) return ok(o.put("note", "No data from the car's cloud account."));
        LeapStatus st = s.status;
        number(o, "battery_percent", st.socBest());
        number(o, "range_km", st.evRangeKm());
        number(o, "cabin_temperature_c", st.interiorTempC);
        o.put("charging", st.charging());
        o.put("plugged_in", st.pluggedIn());
        if (st.locked != null) o.put("locked", st.locked.booleanValue());
        boolean low = false;
        for (int i = 0; i < 4; i++) low |= st.tyreWarning(i);
        o.put("tyre_pressure_warning", low);
        double soc = st.socBest();
        double range = st.evRangeKm();
        source("car", R.drawable.hql_ph_car, R.string.hql_menu_car, (Double.isNaN(soc) ? "" : Math.round(soc) + "\u00A0%")
                + (Double.isNaN(soc) || Double.isNaN(range) ? "" : ", ") + (Double.isNaN(range) ? "" : Math.round(range) + "\u00A0km"));
        o.put("data_age_minutes", Math.max(0, s.ageMs(DemoMode.wallClockMs()) / 60_000));
        return ok(o);
    }

    private static void number(JSONObject o, String key, double v) throws JSONException {
        if (!Double.isNaN(v)) o.put(key, Math.round(v));
    }

    private Result route() throws JSONException {
        RouteInfo r = env.route();
        if (r == null) return ok("No route is active.");
        source("route", R.drawable.hql_ph_path, R.string.hql_tab_route, r.left);
        boolean names = env.locationAllowed();
        JSONObject o = new JSONObject();
        o.put("remaining", r.left);
        if (!r.eta.isEmpty()) o.put("arrival_time", r.eta);
        if (!r.soc.isEmpty()) o.put("battery_at_arrival", r.soc);
        o.put("charging_stops_ahead", r.stops.size() + r.stopsMore());
        if (!r.stops.isEmpty()) {
            RouteInfo.Stop s = r.stops.get(0);
            o.put("next_charging_stop", (names ? s.name + ", " : "") + "in " + s.km + ", " + s.detail);
        }
        if (r.socLow) o.put("warning", "The battery gets low before the destination.");
        if (!r.trafficTitle.isEmpty()) {
            o.put("traffic_ahead", r.trafficTitle + ", in " + r.trafficKm + (names ? ", " + r.trafficDetail : ""));
        }
        if (names) o.put("destination", r.destination);
        return ok(o.put("note", "Values with ≈ are estimates."));
    }

    private Result location() throws JSONException {
        if (!env.locationAllowed()) return fail("The user has not allowed sharing the location. It can be switched on in the phone app.");
        double[] p = env.position();
        if (Double.isNaN(p[0])) return fail("There is no GPS position yet.");
        // Auf etwa einen Kilometer gerundet: genug für «Was gibt es hier?».
        return ok(new JSONObject().put("latitude", round2(p[0])).put("longitude", round2(p[1])).put("accuracy", "about 1 km"));
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }

    // ------------------------------------------------------------------ Probe-Route (Handy)

    /** Rechnet die Fahrt an einen Ort durch. Der gefundene Ort steht auf dem Bildschirm; Claude erfährt ihn nur mit Einwilligung. */
    private Result check(String q) throws Exception {
        if (!phone) return fail("Unknown tool.");
        if (q.isEmpty()) return fail("No place given.");
        RoutePlanner.Place to;
        SavedPlaces.Saved s = saved(q);
        if (s != null) {
            to = s.place();
            to.name = name(s);
        } else {
            List<RoutePlanner.Place> f = env.search(q);
            if (f == null || f.isEmpty()) return fail("Nothing found for that place. Ask for the town or a more exact name.");
            double[] me = env.position();
            to = PhoneRoute.pickClear(q, f, me == null || Double.isNaN(me[0]) ? null : me);
            if (to == null) return fail("Several places match. Ask the user for the town or region.");
        }
        if (closed) return fail("The assistant was closed.");
        Trip t = env.check(to);
        if (t == null) return fail("The app does not know where to start: no position and no home address on the phone.");
        synchronized (this) {
            offer = new Offer(to, t);
        }
        source("route", R.drawable.hql_ph_path, R.string.hql_tab_route, to.name + ", " + Math.round(t.km) + "\u00A0km");
        JSONObject o = new JSONObject();
        o.put("distance_km", Math.round(t.km));
        o.put("driving_minutes", Math.round(t.seconds / 60.0));
        if (Double.isNaN(t.arrivalPct)) {
            o.put("note", "The battery level is not known, so there is no estimate of the battery at arrival.");
        } else {
            o.put("battery_now_percent", Math.round(t.startPct));
            o.put("battery_needed_percent", Math.round(t.startPct - t.arrivalPct));
            o.put("battery_at_arrival_without_charging_percent", Math.round(t.arrivalPct));
            o.put("charging_stops_recommended", t.stops);
            if (t.stops > 0) o.put("charging_minutes", Math.round(t.chargeMinutes));
            if (t.stuck) o.put("warning", "No suitable charger was found for this route.");
            o.put("note", "Battery values are estimates.");
        }
        if (!Double.isNaN(t.tempC)) {
            o.put("temperature_at_arrival_c", Math.round(t.tempC));
            source("weather", R.drawable.hql_ph_thermometer_simple, R.string.hql_pa_weather, Math.round(t.tempC) + "\u00A0°C");
        }
        if (env.locationAllowed()) o.put("place_found", to.name);
        return ok(o);
    }

    private SavedPlaces.Saved saved(String q) {
        return RouteInfo.spoken(env.saved(), q, Str.get(R.string.hql_pl_home), Str.get(R.string.hql_pl_work), Str.get(R.string.hql_rt_home_say));
    }

    private static String name(SavedPlaces.Saved s) {
        return SavedPlaces.HOME.equals(s.tag) ? Str.get(R.string.hql_pl_home) : SavedPlaces.WORK.equals(s.tag) ? Str.get(R.string.hql_pl_work) : s.name;
    }

    // ------------------------------------------------------------------ Ziel

    private Result destination(String q) throws Exception {
        if (q.isEmpty()) return fail("No destination given.");
        SavedPlaces.Saved s = saved(q);
        if (s != null) {
            if (closed) return fail("The assistant was closed.");
            env.go(s.place(), s.via, s.roundTrip);
            synchronized (this) {
                went = name(s);
            }
            return ok("Destination set from the saved places. The route is being calculated.");
        }
        List<RoutePlanner.Place> f = env.search(q);
        if (closed) return fail("The assistant was closed.");
        if (f == null || f.isEmpty()) return fail("Nothing found for that place. Ask for the town or a more exact name.");
        List<RoutePlanner.Place> shown = first(f);
        show(shown);
        StringBuilder b = new StringBuilder(shown.size() + " match(es) are shown; the user now picks one.");
        if (env.locationAllowed()) for (int i = 0; i < shown.size(); i++) b.append(" ").append(i + 1).append(": ").append(shown.get(i).name).append(".");
        return ok(b.toString());
    }

    synchronized void show(List<RoutePlanner.Place> l) {
        gate.cancel();
        contacts = null;
        places = l;
    }

    private <T> List<T> first(List<T> all) {
        return new ArrayList<>(all.subList(0, Math.min(all.size(), env.moving() ? MAX_CHOICES_MOVING : MAX_CHOICES)));
    }

    void choose(RoutePlanner.Place p) {
        clearChoices();
        env.go(p, null, false);
    }

    // ------------------------------------------------------------------ vorschlagen, nie ausführen

    private Result call(String who) {
        if (who.isEmpty()) return fail("Nobody given to call.");
        List<PhoneBook.Entry> all = env.contacts();
        if (all == null) return fail("Calls are not switched on. The user can allow calls and contacts in the phone app.");
        String number = PhoneBook.number(who);
        List<PhoneBook.Entry> f;
        if (number != null) {
            PhoneBook.Entry e = new PhoneBook.Entry();
            e.name = e.number = number;
            f = new ArrayList<>();
            f.add(e);
        } else {
            f = first(PhoneBook.find(all, who, Str.get(R.string.hql_ph_fillers), MAX_CHOICES));
        }
        if (closed) return fail("The assistant was closed.");
        if (f.isEmpty()) return fail("No contact with that name on the phone.");
        clearChoices();
        if (f.size() == 1) {
            propose(f.get(0));
            return ok("One match. The app now asks the user to confirm; no call has been made yet.");
        }
        gate.cancel();
        synchronized (this) {
            contacts = f;
        }
        return ok(f.size() + " matches are shown; the user now picks one. No call has been made yet.");
    }

    void propose(PhoneBook.Entry e) {
        clearChoices();
        gate.propose(e, env.now());
    }

    private Result command(String what, Object temperature) {
        CarCommand.Kind kind = kind(what);
        if (kind == null || !AssistantGate.allowed(kind)) {
            return fail("This command is not available to the assistant. Unlocking, trunk, windows and the charging cable are blocked for safety.");
        }
        if (!env.commandsOn()) return fail("Car commands are switched off. They can be switched on in the phone app, in the Leapmotor account settings, together with the car PIN.");
        // Suchen hupt und blinkt: nur im Stand.
        if (kind == CarCommand.Kind.FIND && env.moving()) return fail("Finding the car sounds the horn and flashes the lights; only possible when parked.");
        CarCommand c = new CarCommand(kind);
        if (kind == CarCommand.Kind.CLIMATE_ON) {
            int t = temperature instanceof Number ? ((Number) temperature).intValue() : 0;
            c = new CarCommand(kind, t <= 0 ? CarCommand.TEMP_DEFAULT : Math.max(CarCommand.TEMP_MIN, Math.min(CarCommand.TEMP_MAX, t)),
                    CarCommand.Mode.AUTO);
        }
        clearChoices();
        gate.propose(c, env.now());
        return ok("The app now asks the user to confirm; nothing has been sent to the car yet.");
    }

    private static CarCommand.Kind kind(String what) {
        try {
            return CarCommand.Kind.valueOf(what.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ ausführen, nur nach der Bestätigung

    /** Ruft an; nur mit einem Eintrag, den AssistantGate.take herausgegeben hat. */
    static Done call(Context c, PhoneBook.Entry e) {
        int why;
        switch (PhoneBook.dial(c, e.number)) {
            case OK:
                return new Done(Str.get(R.string.hql_ph_calling, e.name), "The user confirmed; the call was started. ", true);
            case EMERGENCY:
                why = R.string.hql_ph_emergency;
                break;
            case NO_PERMISSION:
                why = R.string.hql_ph_no_dial;
                break;
            default:
                why = R.string.hql_ph_on_phone;
                break;
        }
        return new Done(Str.get(why), "The call could not be started. ", false);
    }

    /** Sendet einen bestätigten Befehl ans Auto; nicht im Hauptthread. */
    static Done command(Context c, CarCommand cmd) {
        try {
            boolean good = CarOrders.send(c, cmd);
            if (cmd.kind == CarCommand.Kind.CLIMATE_ON || cmd.kind == CarCommand.Kind.CLIMATE_OFF || cmd.kind == CarCommand.Kind.DEFROST) {
                CarOrders.noteClimate(c, cmd);
            }
            return good ? new Done(Str.get(R.string.hql_as_done, cmd.label()), "The user confirmed and the car carried out the command. ", true)
                    : new Done(Str.get(R.string.hql_cc_sent, cmd.label()),
                    "The user confirmed and the command was sent, but the car has not acknowledged it. ", true);
        } catch (Exception e) {
            L.w("Assistent: Befehl " + cmd + " fehlgeschlagen: " + Http.safeError(e));
            return new Done(CarControlActivity.failureText(cmd, e), "The user confirmed, but the command failed. ", false);
        }
    }

    // ------------------------------------------------------------------ die echte App

    static Env app(Context c, CarScreen.Host host) {
        return new AppEnv(c) {
            @Override
            public boolean moving() {
                return host.moving();
            }
        };
    }

    /** Was Auto und Handy gemeinsam haben. */
    abstract static class AppEnv implements Env {
        final Context app;

        AppEnv(Context c) {
            app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        }

        @Override
        public CarCloud.Snapshot car() {
            return CarCloud.car();
        }

        @Override
        public RouteInfo route() {
            RoutePlanner r = RoutePlanner.get();
            RoutePlanner.Plan p = r == null ? null : r.plan();
            return p == null || p.n <= 1 ? null : RouteInfo.read(p, r.lastChargePlan(), r.batteryKnown());
        }

        @Override
        public List<SavedPlaces.Saved> saved() {
            return SavedPlaces.parse(new Config(app).savedPlaces());
        }

        @Override
        public List<RoutePlanner.Place> search(String q) throws Exception {
            if (DemoMode.active() && !DemoMode.live()) return DemoMode.searchResults(q);
            double[] pos = position();
            List<RoutePlanner.Place> f = PlaceSearch.search(app, q, pos[0], pos[1]);
            return f.isEmpty() ? RoutePlanner.search(q, pos[0], pos[1]) : f;
        }

        @Override
        public void go(RoutePlanner.Place to, List<RoutePlanner.Place> via, boolean round) {
            RoutePlanner.start(app);
            if (via == null) {
                Config cfg = new Config(app);
                cfg.setRecentPlaces(PlaceSearch.remember(cfg.recentPlaces(), to));
            }
            RoutePlanner.setTrip(to, via, round);
        }

        @Override
        public List<PhoneBook.Entry> contacts() {
            return CallFeed.enabled(app) && PhoneBook.canRead(app) ? PhoneBook.contacts(app) : null;
        }

        @Override
        public boolean commandsOn() {
            return CarCloudStore.supported() && CarOrders.enabled(app);
        }

        @Override
        public boolean locationAllowed() {
            return ClaudeCompanion.location(app);
        }

        @Override
        public double[] position() {
            RoutePlanner r = RoutePlanner.get();
            return r == null ? new double[]{Double.NaN, Double.NaN} : r.position();
        }

        @Override
        public long now() {
            return SystemClock.elapsedRealtime();
        }
    }
}
