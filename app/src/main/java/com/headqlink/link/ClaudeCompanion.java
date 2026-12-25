package com.headqlink.link;

import android.content.Context;
import android.os.Build;

import com.andrerinas.openheadunit.R;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.InternalServerException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.core.JsonValue;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTool;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.anthropic.models.beta.messages.MessageCreateParams;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * El compañero de voz: una conversación hablada con Claude (la API de Anthropic, con la clave del propio usuario), para
 * los viajes largos. Lo que se dice se manda con un poco de contexto del coche (hora, batería, autonomía, en marcha o
 * parado; nunca la posición) y la respuesta, corta y para decirla en voz alta, vuelve por la voz de la app.
 * - Modelo: Claude Opus 5.5 (o Claude Haiku 5.5, más rápido y barato, si se elige), con esfuerzo bajo: respuestas
 *   rápidas. Con Opus, las negativas de seguridad se reintentan en el modelo que Anthropic recomiende (fallbacks
 *   «default», beta server-side-fallback-2026-07-01).
 * - La conversación solo crece (el historial no se edita): al llegar a MAX_TURNS, empieza otra.
 * - La clave va cifrada con el Keystore de Android (como la cuenta de Leapmotor), fuera de las copias de seguridad.
 * - El SDK usa java.time: solo Android 8 o más (supported()).
 * - Im neuen Panel (AssistantSheet) und auf dem Handy (PhoneAssistant) darf Claude Werkzeuge benutzen (AssistantTools); die klassische Ansicht bleibt reine
 *   Unterhaltung.
 * El registro no lleva lo que se dice ni lo que contesta.
 */
final class ClaudeCompanion {
    static final String MODEL = "claude-opus-5-5";
    static final String MODEL_FAST = "claude-haiku-5-5";
    /** Preguntas por conversación; después, una nueva (así el historial nunca se recorta). */
    static final int MAX_TURNS = 12;
    static final long MAX_TOKENS = 2048;
    private static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    private static final String F_KEY = "companion-key.bin";
    private static final String ALIAS = "hql_companion_v1";
    private static final String PREFS = "hql_companion";
    private static final String K_FAST = "fast";
    private static final String K_LOCATION = "location";
    /** So oft darf Claude für eine Frage Werkzeuge benutzen; danach gilt sie als gescheitert. */
    static final int MAX_ROUNDS = 4;

    /** Qué ha pasado con una pregunta. */
    enum Outcome { OK, NO_KEY, BAD_KEY, RATE_LIMIT, OVERLOADED, OFFLINE, REFUSED, FAILED }

    static final class Reply {
        final Outcome outcome;
        final String text;

        Reply(Outcome outcome, String text) {
            this.outcome = outcome;
            this.text = text;
        }
    }

    private static final List<BetaMessageParam> history = new ArrayList<>();
    private static int turns;
    /** Womit das laufende Gespräch begann (Modell, Werkzeuge, Einwilligung): ändert es sich, beginnt ein neues. */
    private static String setup = "";
    private static AnthropicClient client;
    private static String clientKey;

    private ClaudeCompanion() {
    }

    /** El SDK necesita java.time (Android 8+). */
    static boolean supported() {
        return Build.VERSION.SDK_INT >= 26;
    }

    // ------------------------------------------------------------------ la clave y el modelo

    static File keyFile(Context c) {
        return new File(c.getNoBackupFilesDir(), F_KEY);
    }

    static boolean hasKey(Context c) {
        return supported() && keyFile(c).isFile();
    }

    /** Guarda la clave (cifrada); vacía, la borra. */
    static boolean saveKey(Context c, String key) {
        String k = key == null ? "" : key.trim();
        File f = keyFile(c);
        if (k.isEmpty()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            new CarCloudStore.KeystoreBox(ALIAS).destroy();
            reset();
            L.i("compañero: clave borrada");
            return true;
        }
        try {
            Files.write(f.toPath(), new CarCloudStore.KeystoreBox(ALIAS).seal(k.getBytes(StandardCharsets.UTF_8)));
            reset();
            L.i("compañero: clave guardada");
            return true;
        } catch (Exception e) {
            L.w("compañero: no se pudo guardar la clave (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    private static String key(Context c) {
        try {
            byte[] sealed = Files.readAllBytes(keyFile(c).toPath());
            return new String(new CarCloudStore.KeystoreBox(ALIAS).open(sealed), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean fast(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_FAST, false);
    }

    static void setFast(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_FAST, on).apply();
    }

    /** Darf der Assistent Orte und die ungefähre Position an Anthropic senden? Von Haus aus nicht. */
    static boolean location(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_LOCATION, false);
    }

    static void setLocation(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_LOCATION, on).apply();
    }

    /** Puro: «sk-ant-…» con algo detrás. */
    static boolean looksLikeKey(String k) {
        return k != null && k.trim().startsWith("sk-ant-") && k.trim().length() > 20;
    }

    // ------------------------------------------------------------------ la conversación

    /** Empieza de cero (botón «Nueva conversación» o clave nueva). */
    static synchronized void reset() {
        history.clear();
        turns = 0;
    }

    static synchronized int turns() {
        return turns;
    }

    /** Eine Anfrage an Claude; in Tests eine erfundene Antwort. */
    interface Sender {
        BetaMessage send(MessageCreateParams p);
    }

    /** Pregunta (fuera del hilo principal): lo dicho, con el contexto del coche de ahora. */
    static Reply ask(Context c, String said, String context) {
        return ask(c, said, context, null);
    }

    /** Mit tools darf Claude in der App nachsehen und Aktionen vorschlagen; null: nur Unterhaltung. */
    static synchronized Reply ask(Context c, String said, String context, AssistantTools tools) {
        if (!supported()) return new Reply(Outcome.FAILED, Str.get(R.string.hql_companion_old_android));
        String key = key(c);
        if (key == null || key.isEmpty()) return new Reply(Outcome.NO_KEY, Str.get(R.string.hql_companion_no_key));
        if (client == null || !key.equals(clientKey)) {
            client = AnthropicOkHttpClient.builder().apiKey(key).maxRetries(1).timeout(Duration.ofSeconds(45)).build();
            clientKey = key;
        }
        AnthropicClient api = client;
        return converse(p -> api.beta().messages().create(p), fast(c), said, context, tools);
    }

    static synchronized Reply converse(Sender sender, boolean fast, String said, String context, AssistantTools tools) {
        boolean location = tools != null && tools.locationAllowed();
        boolean phone = tools != null && tools.phone;
        String now = fast + "|" + (tools != null) + "|" + location + "|" + phone;
        // Werkzeuge und Anweisungen gehören zum Gespräch: mitten darin dürfen sie sich nicht ändern.
        if (turns >= MAX_TURNS || !now.equals(setup)) reset();
        setup = now;
        int start = history.size();
        boolean answered = false;
        long t0 = System.currentTimeMillis();
        try {
            history.add(BetaMessageParam.ofUser(context.isEmpty() ? said : context + "\n\n" + said));
            for (int round = 0; round <= MAX_ROUNDS; round++) {
                BetaMessage msg = sender.send(request(fast, tools != null, location, phone));
                BetaStopReason stop = msg.stopReason().orElse(null);
                if (BetaStopReason.REFUSAL.equals(stop)) {
                    L.i("compañero: Claude no responde a eso (negativa)");
                    return new Reply(Outcome.REFUSED, Str.get(R.string.hql_companion_refused));
                }
                StringBuilder text = new StringBuilder();
                List<BetaToolUseBlock> uses = new ArrayList<>();
                for (BetaContentBlock block : msg.content()) {
                    block.text().ifPresent(t -> text.append(text.length() > 0 ? " " : "").append(t.text()));
                    block.toolUse().ifPresent(uses::add);
                }
                // La conversación solo crece: la pregunta y la respuesta entera (con sus bloques de pensamiento).
                history.add(msg.toParam());
                if (!uses.isEmpty()) {
                    // Nur ein vollständiger Aufruf wird ausgeführt: abgeschnittene (max_tokens) nicht.
                    if (tools == null || !BetaStopReason.TOOL_USE.equals(stop)) break;
                    List<BetaContentBlockParam> results = new ArrayList<>();
                    for (BetaToolUseBlock u : uses) {
                        AssistantTools.Result r = tools.run(u.name(), input(u._input()));
                        results.add(BetaContentBlockParam.ofToolResult(BetaToolResultBlockParam.builder()
                                .toolUseId(u.id()).content(r.text).isError(r.error).build()));
                    }
                    history.add(BetaMessageParam.ofUserOfContentBlockParams(results));
                    if (!tools.done()) continue;
                }
                String out = uses.isEmpty() ? (phone ? readable(text.toString()) : speakable(text.toString())) : "";
                if (out.isEmpty() && uses.isEmpty()) break;
                answered = true;
                turns++;
                L.i(String.format(Locale.US, "compañero: respuesta en %d ms (%s, %d caracteres, pregunta %d de %d)",
                        System.currentTimeMillis() - t0, fast ? "rápido" : "Opus", out.length(), turns, MAX_TURNS));
                return new Reply(Outcome.OK, out);
            }
            L.w("compañero: sin respuesta utilizable");
            return new Reply(Outcome.FAILED, Str.get(R.string.hql_companion_failed));
        } catch (UnauthorizedException | PermissionDeniedException e) {
            L.w("compañero: la clave no vale (" + e.getClass().getSimpleName() + ")");
            return new Reply(Outcome.BAD_KEY, Str.get(R.string.hql_companion_bad_key));
        } catch (RateLimitException e) {
            L.w("compañero: demasiadas peticiones");
            return new Reply(Outcome.RATE_LIMIT, Str.get(R.string.hql_companion_rate));
        } catch (InternalServerException e) {
            L.w("compañero: Claude saturado o con un fallo (" + e.statusCode() + ")");
            return new Reply(Outcome.OVERLOADED, Str.get(R.string.hql_companion_busy));
        } catch (AnthropicServiceException e) {
            L.w("compañero: error " + e.statusCode() + " " + e.errorType().map(Object::toString).orElse(""));
            return new Reply(e.statusCode() == 529 ? Outcome.OVERLOADED : Outcome.FAILED,
                    Str.get(e.statusCode() == 529 ? R.string.hql_companion_busy : R.string.hql_companion_failed));
        } catch (AnthropicIoException e) {
            L.w("compañero: sin conexión con Claude (" + e.getClass().getSimpleName() + ")");
            return new Reply(Outcome.OFFLINE, Str.get(R.string.hql_companion_offline));
        } catch (Throwable e) {
            // También los Error (la reflexión de Kotlin del SDK lanza KotlinReflectionInternalError): nunca tumban la app.
            L.w("compañero: fallo (" + e.getClass().getName() + ": " + e.getMessage() + ")");
            return new Reply(Outcome.FAILED, Str.get(R.string.hql_companion_failed));
        } finally {
            // Eine gescheiterte Frage verschwindet ganz: ein Werkzeugaufruf ohne Ergebnis machte jede weitere ungültig.
            if (!answered) while (history.size() > start) history.remove(history.size() - 1);
        }
    }

    private static MessageCreateParams request(boolean fast, boolean tools, boolean location, boolean phone) {
        MessageCreateParams.Builder b = MessageCreateParams.builder()
                .model(fast ? MODEL_FAST : MODEL)
                .maxTokens(MAX_TOKENS)
                .system(tools ? assistantPrompt(location, phone) : systemPrompt())
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build());
        // Con Opus, una negativa de seguridad se reintenta en el modelo que recomiende Anthropic (Haiku no tiene).
        if (!fast) b.addBeta(FALLBACK_BETA).fallbacksDefault();
        if (tools) for (BetaTool t : tools(location, phone)) b.addTool(t);
        for (BetaMessageParam m : history) b.addMessage(m);
        return b.build();
    }

    /** Nur Text und Zahlen: mehr verlangt kein Werkzeug. (JsonValue ist aus Java gesehen ein roher Typ.) */
    @SuppressWarnings("unchecked")
    static Map<String, Object> input(JsonValue v) {
        Map<String, Object> out = new HashMap<>();
        Map<String, JsonValue> o = (Map<String, JsonValue>) v.asObject().orElse(null);
        if (o == null) return out;
        for (Map.Entry<String, JsonValue> e : o.entrySet()) {
            Object x = e.getValue().asString().orElse(null);
            if (x == null) x = e.getValue().asNumber().orElse(null);
            if (x != null) out.put(e.getKey(), x);
        }
        return out;
    }

    // ------------------------------------------------------------------ die Werkzeuge

    /** Immer in derselben Reihenfolge und mit demselben Wortlaut, solange die Einwilligung gleich bleibt. */
    static List<BetaTool> tools(boolean location, boolean phone) {
        List<BetaTool> t = new ArrayList<>();
        t.add(tool(AssistantTools.CAR, "Reads the car: battery percent, range, charging, locked, cabin temperature, tyre pressure warning, "
                + "moving. Use it for any question about the state of the car.", new HashMap<>()));
        t.add(tool(AssistantTools.ROUTE, "Reads the active route: remaining distance, arrival time, estimated battery at arrival, charging "
                + "stops and traffic messages ahead. Use it for questions about the trip.", new HashMap<>()));
        if (location) {
            t.add(tool(AssistantTools.LOCATION, "Reads the approximate position of the car, rounded to about 1 km. Use it only when the "
                    + "question depends on where the car is.", new HashMap<>()));
        }
        if (phone) {
            Map<String, Object> place = new HashMap<>();
            place.put("place", schema("string", "The place as the user said it: a saved place such as home or work, an address, a business or "
                    + "a town. No filler words."));
            t.add(tool(AssistantTools.CHECK, "Calculates a trip from here to a place without changing anything: distance, driving time, battery "
                    + "at arrival without charging, recommended charging stops and the temperature there. Use it for questions such as "
                    + "whether the battery is enough for a trip or how long it takes.", place));
        }
        Map<String, Object> q = new HashMap<>();
        q.put("query", schema("string", "The place as the user said it: a saved place such as home or work, an address, a business or a town. "
                + "No filler words."));
        t.add(tool(AssistantTools.DESTINATION, "Searches a destination and plans the route with charging stops. Saved places are set at once; "
                + "otherwise the app shows the matches and the user picks one.", q));
        Map<String, Object> who = new HashMap<>();
        who.put("who", schema("string", "The contact name or the phone number as the user said it."));
        t.add(tool(AssistantTools.CALL, "Prepares a phone call. The app looks up the contact on the phone and asks the user to confirm. "
                + "This tool never places the call itself.", who));
        Map<String, Object> cmd = new HashMap<>();
        Map<String, Object> kinds = schema("string", "What to do. find sounds the horn and flashes the lights.");
        kinds.put("enum", Arrays.asList("lock", "climate_on", "climate_off", "defrost", "find"));
        cmd.put("command", kinds);
        cmd.put("temperature_c", schema("integer", "Only for climate_on: 18 to 32. Use 0 if the user named no temperature, and for all other commands."));
        t.add(tool(AssistantTools.COMMAND, "Prepares a command to the car. The app asks the user to confirm. This tool never sends the "
                + "command itself.", cmd));
        return t;
    }

    private static Map<String, Object> schema(String type, String description) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", type);
        m.put("description", description);
        return m;
    }

    private static BetaTool tool(String name, String description, Map<String, Object> properties) {
        BetaTool.InputSchema.Properties.Builder p = BetaTool.InputSchema.Properties.builder();
        List<String> names = new ArrayList<>(properties.keySet());
        java.util.Collections.sort(names);
        for (String n : names) p.putAdditionalProperty(n, JsonValue.from(properties.get(n)));
        return BetaTool.builder().name(name).description(description).strict(true)
                .inputSchema(BetaTool.InputSchema.builder().properties(p.build()).required(names)
                        .putAdditionalProperty("additionalProperties", JsonValue.from(false)).build())
                .build();
    }

    /**
     * Las instrucciones: en el idioma de la app, corto y para oírlo en el coche (sin listas, sin formato, sin enlaces),
     * con la seguridad del conductor por delante. Fijas (no llevan la hora: eso va con cada pregunta).
     */
    static String systemPrompt() {
        return prompt("You cannot control the car, the app, "
                + "the navigation or the phone; if asked to, say so and suggest how they can do it themselves when parked.\n");
    }

    /** Wie systemPrompt, aber mit Werkzeugen. Die Bestätigung erzwingt die App (AssistantGate), nicht dieser Text. */
    static String assistantPrompt(boolean location, boolean phone) {
        String abilities = "Use the tools for facts about the car and the trip instead of guessing, and to set a destination, prepare a call "
                + "or prepare a car command, but only when the user asks for it.\n"
                + "You only prepare calls and car commands: the app asks the user to confirm and carries them out. Never say that a call "
                + "was made or a command was sent unless an app note says so. Unlocking, the trunk, the windows, the charging cable and "
                + "driving functions are not available to you; if asked, say so briefly.\n"
                + "Names of contacts and places found are kept on the phone and not shown to you."
                + (location ? " The user allows you to see place names and the approximate position."
                : " The user has not allowed sharing the location: if a question needs it, say that it can be switched on in the phone app.")
                + "\n";
        return phone ? phonePrompt(abilities) : prompt(abilities);
    }

    /** Auf dem Handy wird gelesen: zuerst die Antwort in einem Satz, dann das Nötigste dazu. */
    private static String phonePrompt(String abilities) {
        return "You are the assistant inside Qonecta+, a phone app for a Leapmotor electric car. The user types or speaks to you (speech "
                + "recognition, so expect small transcription mistakes) and reads your answer on the phone; it may also be read aloud.\n\n"
                + "Always answer in " + Str.locale().getDisplayLanguage(Locale.ENGLISH) + ", the language of the app.\n"
                + "Start with the direct answer in one short sentence of its own paragraph. Then, only if it helps, add one or two short "
                + "paragraphs, separated by a blank line. No lists, headings, markdown, emojis or URLs. Say that estimates are estimates.\n"
                + "If the context says the car is moving, answer in one or two short sentences.\n" + abilities
                + "The app shows buttons to open a checked trip; do not explain how to open it.\n"
                + "Each message may start with a line of car context (time, battery, range, moving or parked) that the app "
                + "adds; use it only when it helps, and never mention that it was added.";
    }

    private static String prompt(String abilities) {
        String lang = Str.locale().getDisplayLanguage(Locale.ENGLISH);
        return "You are the voice companion inside Qonecta+, an app that shows Android Auto and extra panels on the screen of a "
                + "Leapmotor electric car. The people in the car talk to you by voice (speech recognition, so expect small "
                + "transcription mistakes) and hear your answer through the car speakers.\n\n"
                + "Always answer in " + lang + ", the language of the app.\n"
                + "Answers are spoken aloud, so keep them short and natural: one to three sentences, plain conversational text. "
                + "No lists, headings, markdown, emojis, URLs or symbols that cannot be read aloud. If a full answer would be "
                + "long, give the essential part and offer to go on.\n"
                + "The driver must keep their attention on the road: never ask them to read, look at or touch a screen while "
                + "driving, and keep it brief when the context says the car is moving. " + abilities
                + "Each message may start with a line of car context (time, battery, range, moving or parked) that the app "
                + "adds; use it only when it helps, and never mention that it was added.\n"
                + "Be warm and good company on a long trip: conversation, curiosities, quizzes for passengers, stories for "
                + "children, trip and charging tips for an electric car.";
    }

    /** Puro: lo que se puede leer en voz alta (sin asteriscos, almohadillas ni viñetas de markdown, en una línea). */
    static String speakable(String s) {
        if (s == null) return "";
        String t = s.replaceAll("(?m)^\\s*[-*•#]+\\s*", "").replaceAll("[*_`#]+", "").replaceAll("\\s+", " ");
        return t.trim();
    }

    /** Zum Lesen: ohne Markdown-Zeichen, die Absätze bleiben. */
    static String readable(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (String part : s.split("\\n+")) {
            String t = speakable(part);
            if (!t.isEmpty()) b.append(b.length() > 0 ? "\n\n" : "").append(t);
        }
        return b.toString();
    }

    /** «(Contexto: 21:30; batería 54 %; autonomía 230 km; en marcha.)», con lo que se sepa. Sin la posición. */
    static String context(Context c) {
        StringBuilder b = new StringBuilder();
        b.append(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, Str.locale()).format(new java.util.Date()));
        CarCloud.Snapshot cs = CarCloud.car();
        if (cs != null && cs.hasData()) {
            double soc = cs.status.socBest();
            if (!Double.isNaN(soc)) b.append("; battery ").append(Math.round(soc)).append(" %");
            double range = cs.status.evRangeKm();
            if (!Double.isNaN(range)) b.append("; range ").append(Math.round(range)).append(" km");
            if (cs.status.charging()) b.append("; charging");
        }
        if (CarSensors.isRunning()) b.append(CarSensors.movingWithin(60_000) ? "; moving" : "; parked");
        return "(Car context: " + b + ".)";
    }
}
