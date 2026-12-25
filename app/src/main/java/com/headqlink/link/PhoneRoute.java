package com.headqlink.link;

import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Pestaña «Ruta» de la app del móvil (3-11, pedida en el foro LPMFF, #339/#340): planificar en el móvil, antes de subir
 * al coche, lo que hasta ahora solo estaba en el panel del coche (RouteTab): el destino (con el teclado del móvil, Casa,
 * Trabajo, los guardados y los recientes), paradas intermedias e ida y vuelta, la batería al salir (la de la nube de
 * Leapmotor con su antigüedad, o la indicada) y la hora de salida («Ahora», «Hoy a las…», «Mañana a las…»: el tiempo y el
 * viento de cada tramo son los de esa hora). Debajo, el plan: el resumen, el consejo de velocidad, las paradas de carga
 * (con «Cambiar», como en el coche) y el mapa. «Ir con las paradas» abre Google Maps ya; «Usar en el próximo viaje» la
 * guarda (PlannedTrip) y, al conectar, el coche pregunta si se usa.
 *
 * Calcula un borrador aparte (RoutePlanner.draft): no toca el viaje en curso. Los servicios abiertos se piden al pulsar
 * («Buscar», «Calcular»), no con cada letra. La nube se lee solo con la pestaña a la vista y basta con una lectura.
 */
final class PhoneRoute {
    private static final long TICK_MS = 3_000;
    private static final String CLOUD_OWNER = "phone-route";
    /** La nube se suelta con la primera lectura nueva o pasado esto (basta con una al entrar). */
    private static final long CLOUD_READ_MS = 90_000;
    /** Los % que se proponen con un toque. */
    private static final int[] SOC_CHOICES = {80, 90, 100};
    private final Activity act;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Zwei Seiten: planen (Ziel, Akku, Zeit) und die fertige Route mit der Karte. */
    private final android.widget.FrameLayout root;
    private final LinearLayout formPage;
    private final LinearLayout planPage;
    private final ScrollView formScroll;
    private final ScrollView planScroll;
    private final android.widget.FrameLayout mapBox;
    private final LinearLayout planBody;
    private final LinearLayout planBar;
    /** Die fertige Route ist da, aber man ist zurück beim Planen. */
    private boolean editing;
    private boolean wasDeep;
    /** Wird gerufen, wenn die Seite wechselt (HomeActivity: Zurück-Geste). */
    Runnable onMoved = () -> {
    };
    private final LinearLayout col;
    private boolean visible;
    private boolean cloudHeld;
    private long shownAtMs;
    /** El borrador (se crea al calcular la primera vez). */
    private RoutePlanner draft;

    // Lo elegido.
    private RoutePlanner.Place dest;
    private final List<RoutePlanner.Place> vias = new ArrayList<>();
    private boolean round;
    private boolean fromHome;
    /** % al salir elegido a mano (NaN: el propuesto, el de la nube o el indicado). */
    private double socChosen = Double.NaN;
    /** Hora de salida (de pared; 0: ahora). */
    private long departAt;
    /** Lo que se busca es una parada intermedia (si no, el destino). */
    private boolean searchingVia;
    private List<RoutePlanner.Place> results;
    private boolean searching;
    private String searchNote;

    // El cálculo.
    private boolean busy;
    private String error;
    private RoutePlanner.Plan plan;
    private ChargePlanner.Result charge;
    /** Con qué % y capacidad se hizo el plan de carga (para rehacerlo si cambian). */
    private double planSoc = Double.NaN;
    private boolean ticking;
    private int paintedVersion = -1;
    private ChargePlanner.Result paintedCharge;
    private String mapKey = "";
    private WebView map;
    /** La línea de la batería propuesta tal y como se pintó (para no repintar la salida si no cambia). */
    private String departShown = "";

    // Vistas.
    private TextInputEditText field;
    private LinearLayout whereBody;
    private LinearLayout departBody;
    private LinearLayout resultBody;
    private MaterialButton calcButton;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            tick();
            main.postDelayed(this, TICK_MS);
        }
    };

    PhoneRoute(Activity act) {
        this.act = act;
        PhoneCharts.use(act);
        root = new android.widget.FrameLayout(act);
        formPage = new LinearLayout(act);
        formPage.setOrientation(LinearLayout.VERTICAL);
        formScroll = new ScrollView(act);
        formScroll.setFillViewport(true);
        formPage.addView(formScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        PhoneUi.pad(col);
        formScroll.addView(col);
        root.addView(formPage);
        // Die Route: oben die Karte, darüber ein Blatt mit runden Ecken, unten der Hauptknopf.
        planPage = new LinearLayout(act);
        planPage.setOrientation(LinearLayout.VERTICAL);
        android.widget.FrameLayout top = new android.widget.FrameLayout(act);
        mapBox = new android.widget.FrameLayout(act);
        mapBox.setBackgroundColor(PhoneCharts.SOFT);
        // Die Karte reicht 16 dp unter das Blatt, damit sie hinter seinen runden Ecken weitergeht.
        android.widget.FrameLayout.LayoutParams mlp = new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        mlp.bottomMargin = -dp(16);
        top.addView(mapBox, mlp);
        top.setClipChildren(false);
        planPage.setClipChildren(false);
        top.addView(backButton(act, this::back));
        planPage.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 42f));
        LinearLayout sheet = sheet(act);
        planScroll = new ScrollView(act);
        planBody = new LinearLayout(act);
        planBody.setOrientation(LinearLayout.VERTICAL);
        planBody.setPadding(dp(PhoneUi.SIDE), dp(20), dp(PhoneUi.SIDE), dp(16));
        planScroll.addView(planBody);
        sheet.addView(planScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        planBar = new LinearLayout(act);
        planBar.setOrientation(LinearLayout.VERTICAL);
        sheet.addView(planBar);
        planPage.addView(sheet, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 58f));
        planPage.setVisibility(View.GONE);
        root.addView(planPage);
        build();
    }

    /** Runder Zurück-Knopf auf der Karte. */
    static View backButton(Activity act, Runnable tap) {
        float d = act.getResources().getDisplayMetrics().density;
        android.widget.ImageView iv = new android.widget.ImageView(act);
        iv.setImageResource(R.drawable.ic_arrow_back);
        iv.setImageTintList(ColorStateList.valueOf(PhoneCharts.TEXT));
        iv.setContentDescription(Str.get(R.string.hql_back));
        int p = Math.round(12 * d);
        iv.setPadding(p, p, p, p);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(PhoneCharts.PAGE);
        iv.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), bg, null));
        iv.setOnClickListener(v -> tap.run());
        int size = Math.round(48 * d);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(size, size);
        lp.setMargins(Math.round(12 * d), Math.round(12 * d), 0, 0);
        iv.setLayoutParams(lp);
        return iv;
    }

    /** Das Blatt unter der Karte, oben mit runden Ecken. */
    static LinearLayout sheet(Activity act) {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.VERTICAL);
        float r = 16 * act.getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(PhoneCharts.PAGE);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        l.setBackground(bg);
        return l;
    }

    /** Die Route mit der Karte ist offen (Zurück führt zum Planen). */
    boolean deep() {
        return plan != null && !busy && !editing;
    }

    void back() {
        if (!deep()) return;
        editing = true;
        paintResult();
    }

    /** Zeigt die Seite, die zum Stand passt. */
    private void swapPages() {
        boolean deep = deep();
        formPage.setVisibility(deep ? View.GONE : View.VISIBLE);
        planPage.setVisibility(deep ? View.VISIBLE : View.GONE);
        if (deep == wasDeep) return;
        wasDeep = deep;
        if (deep) planScroll.scrollTo(0, 0);
        onMoved.run();
    }

    View view() {
        return root;
    }

    void show() {
        visible = true;
        shownAtMs = System.currentTimeMillis();
        // La batería de la nube: una lectura al entrar (se suelta con ella, en tick).
        if (PhoneInsights.hasAccount(act)) {
            CarCloud.acquire(act, CLOUD_OWNER);
            cloudHeld = true;
        }
        paintDepart();
        paintResult();
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    void hide() {
        visible = false;
        main.removeCallbacks(ticker);
        releaseCloud();
        hideKeyboard();
    }

    private void releaseCloud() {
        if (!cloudHeld) return;
        cloudHeld = false;
        CarCloud.release(CLOUD_OWNER);
    }

    /**
     * Cada TICK_MS con la pestaña a la vista: la batería propuesta al día (y la nube suelta con su primera lectura), y,
     * con un plan, el repaso pequeño del borrador y su plan de carga (en otro hilo: puede pedir cargadores).
     */
    private void tick() {
        CarCloud.Snapshot cs = CarCloud.car();
        if (cloudHeld && (cs.fetchedAtMs >= shownAtMs || System.currentTimeMillis() - shownAtMs > CLOUD_READ_MS)) releaseCloud();
        // La batería propuesta (y su antigüedad) se repinta si cambia lo que se lee.
        if (!proposedLine().equals(departShown)) paintDepart();
        RoutePlanner d = draft;
        RoutePlanner.Plan p = plan;
        if (d == null || p == null || busy || ticking) return;
        ticking = true;
        double soc = socNow();
        new Thread(() -> {
            ChargePlanner.Result cp = null;
            try {
                d.draftTick();
                cp = chargeFor(d, soc);
            } catch (RuntimeException e) {
                L.w("ruta del móvil: " + e.getClass().getSimpleName());
            }
            ChargePlanner.Result got = cp;
            main.post(() -> {
                ticking = false;
                if (plan != p) return;
                charge = got;
                planSoc = soc;
                if (got != paintedCharge || p.chargerVersion != paintedVersion) paintResult();
            });
        }, "hql-phone-route").start();
    }

    // ------------------------------------------------------------------ pantalla

    private void build() {
        col.addView(PhoneUi.title(act, Str.get(R.string.hql_pr_title), 14));
        // Suchfeld: Lupe und Text in einem Feld.
        LinearLayout box = new LinearLayout(act);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(18), 0, dp(12), 0);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(PhoneCharts.TRACK);
        bg.setCornerRadius(dp(28));
        box.setBackground(bg);
        android.widget.ImageView lens = new android.widget.ImageView(act);
        lens.setImageResource(R.drawable.hql_ph_magnifying_glass);
        lens.setImageTintList(ColorStateList.valueOf(PhoneCharts.DIM));
        lens.setOnClickListener(v -> focusField());
        box.addView(lens, new LinearLayout.LayoutParams(dp(22), dp(22)));
        field = new TextInputEditText(act);
        field.setBackground(null);
        field.setTextAppearance(R.style.HQL_Type_BodyLarge);
        field.setTextColor(PhoneCharts.TEXT);
        field.setHintTextColor(PhoneCharts.DIM);
        field.setPadding(dp(12), 0, 0, 0);
        field.setHint(Str.get(R.string.hql_pr_search_hint));
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setOnEditorActionListener((v, action, ev) -> {
            boolean enter = ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN;
            if (action == EditorInfo.IME_ACTION_SEARCH || enter) {
                search();
                return true;
            }
            return false;
        });
        box.addView(field, new LinearLayout.LayoutParams(0, dp(54), 1f));
        col.addView(box);
        whereBody = new LinearLayout(act);
        whereBody.setOrientation(LinearLayout.VERTICAL);
        whereBody.setPadding(0, dp(8), 0, 0);
        col.addView(whereBody);
        // Abfahrt: von wo, mit wie viel Akku und wann.
        departBody = new LinearLayout(act);
        departBody.setOrientation(LinearLayout.VERTICAL);
        departBody.setPadding(0, dp(18), 0, 0);
        col.addView(departBody);
        resultBody = new LinearLayout(act);
        resultBody.setOrientation(LinearLayout.VERTICAL);
        col.addView(resultBody);
        calcButton = PhoneUi.primary(act, Str.get(R.string.hql_pr_calc), 0);
        calcButton.setOnClickListener(v -> calculate());
        formPage.addView(calcButton);
        paintWhere();
        paintDepart();
        paintResult();
    }

    // ------------------------------------------------------------------ destino y paradas

    private void paintWhere() {
        whereBody.removeAllViews();
        if (dest != null) {
            whereBody.addView(placeRow(R.drawable.hql_ph_map_pin, null, dest, () -> {
                dest = null;
                vias.clear();
                round = false;
                searchingVia = false;
                dropPlan();
                paintWhere();
            }));
            whereBody.addView(PhoneUi.line(act));
            for (int i = 0; i < vias.size(); i++) {
                final int idx = i;
                whereBody.addView(placeRow(R.drawable.hql_ph_path, Str.get(R.string.hql_pr_via_n, i + 1), vias.get(i), () -> {
                    vias.remove(idx);
                    dropPlan();
                    paintWhere();
                }));
                whereBody.addView(PhoneUi.line(act));
            }
            if (vias.size() < SavedPlaces.MAX_VIA) {
                whereBody.addView(PhoneUi.row(act, searchingVia ? R.drawable.hql_ph_x : R.drawable.hql_ph_plus,
                        Str.get(R.string.hql_pl_add_via), searchingVia ? Str.get(R.string.hql_pl_via_hint) : "", "", () -> {
                    searchingVia = !searchingVia;
                    results = null;
                    searchNote = null;
                    paintWhere();
                    if (searchingVia) focusField();
                }));
                whereBody.addView(PhoneUi.line(act));
            }
            MaterialSwitch rt = new MaterialSwitch(act);
            rt.setText(Str.get(R.string.hql_pl_round_q));
            rt.setTextAppearance(R.style.HQL_Type_BodyLarge);
            rt.setTextColor(PhoneCharts.TEXT);
            rt.setMinHeight(dp(56));
            rt.setChecked(round);
            rt.setOnCheckedChangeListener((b, on) -> {
                round = on;
                dropPlan();
            });
            whereBody.addView(rt);
        }
        // Zuhause, Arbeit, Gespeicherte und Letzte: solange noch ein Ort zu wählen ist und nichts gesucht wird.
        if (results == null && !searching && (dest == null || searchingVia)) {
            Config c = new Config(act);
            List<SavedPlaces.Saved> saved = SavedPlaces.parse(c.savedPlaces());
            boolean any = false;
            for (SavedPlaces.Saved s : saved) {
                boolean home = SavedPlaces.HOME.equals(s.tag);
                boolean work = SavedPlaces.WORK.equals(s.tag);
                if (any) whereBody.addView(PhoneUi.line(act));
                any = true;
                whereBody.addView(shortcut(home ? R.drawable.hql_ph_house : work ? R.drawable.hql_ph_briefcase : R.drawable.hql_ph_star,
                        home ? Str.get(R.string.hql_pl_home) : work ? Str.get(R.string.hql_pl_work) : s.name, "", () -> chooseSaved(s)));
            }
            int n = 0;
            for (RoutePlanner.Place p : PlaceSearch.recents(c.recentPlaces())) {
                if (isSaved(saved, p)) continue; // Casa ya sale con su atajo: no otra vez como reciente
                if (n++ >= 5) break;
                if (any) whereBody.addView(PhoneUi.line(act));
                any = true;
                whereBody.addView(shortcut(R.drawable.hql_ph_clock_counter_clockwise, p.name, p.detail == null || p.detail.equals(p.name) ? "" : p.detail,
                        () -> choose(p)));
            }
            // Beim ersten Mal steht hier, wozu die Seite gut ist.
            if (!any && dest == null) {
                TextView intro = text(Str.get(R.string.hql_pr_intro), R.style.HQL_Type_BodyMedium, PhoneCharts.DIM);
                intro.setPadding(0, dp(8), 0, 0);
                whereBody.addView(intro);
            }
        }
        if (searching) whereBody.addView(small(Str.get(R.string.hql_pr_searching)));
        if (searchNote != null) whereBody.addView(small(searchNote));
        if (results != null) {
            boolean first = true;
            for (RoutePlanner.Place p : results) {
                if (!first) whereBody.addView(PhoneUi.line(act));
                first = false;
                whereBody.addView(shortcut(R.drawable.hql_ph_map_pin, p.name, p.detail == null ? "" : p.detail, () -> choose(p)));
            }
        }
    }

    /** Ein Ort zum Antippen; lange Namen und Adressen werden gekürzt. */
    private View shortcut(int icon, String name, String detail, Runnable tap) {
        LinearLayout r = PhoneUi.row(act, icon, name, detail, "", tap);
        LinearLayout t = (LinearLayout) r.getChildAt(1);
        for (int i = 0; i < t.getChildCount(); i++) {
            ((TextView) t.getChildAt(i)).setMaxLines(i == 0 ? 1 : 2);
            ((TextView) t.getChildAt(i)).setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        return r;
    }

    /** Ein gewählter Ort: Symbol, Name, Adresse (oder „Stopp 1") und ein X zum Entfernen. */
    private View placeRow(int icon, String lead, RoutePlanner.Place p, Runnable remove) {
        String detail = p.detail == null || p.detail.equals(p.name) ? "" : p.detail;
        LinearLayout r = (LinearLayout) shortcut(icon, p.name, lead == null ? detail : detail.isEmpty() ? lead : lead + " · " + detail, null);
        r.addView(removeButton(remove));
        return r;
    }

    private View removeButton(Runnable remove) {
        android.widget.ImageView x = new android.widget.ImageView(act);
        x.setImageResource(R.drawable.hql_ph_x);
        x.setImageTintList(ColorStateList.valueOf(PhoneCharts.DIM));
        x.setContentDescription(Str.get(R.string.hql_pr_remove));
        int p = dp(14);
        x.setPadding(p, p, p, p);
        x.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), null, null));
        x.setOnClickListener(v -> remove.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.setMarginEnd(-p);
        x.setLayoutParams(lp);
        return x;
    }

    /** Buscar lo escrito (al pulsar «Buscar» en el teclado, no con cada letra: normas de uso de los buscadores). */
    private void search() {
        String q = field.getText() == null ? "" : field.getText().toString().trim();
        if (!PlaceSearch.worthTyping(q)) return;
        hideKeyboard();
        searching = true;
        results = null;
        searchNote = null;
        paintWhere();
        double[] me = RoutePlanner.lastKnown(act);
        new Thread(() -> {
            List<RoutePlanner.Place> found = PlaceSearch.search(act, q, me == null ? Double.NaN : me[0], me == null ? Double.NaN : me[1]);
            main.post(() -> {
                searching = false;
                results = found;
                searchNote = found.isEmpty() ? Str.get(R.string.hql_pr_no_results) : null;
                paintWhere();
            });
        }, "hql-phone-search").start();
    }

    private String typedText() {
        return field == null || field.getText() == null ? "" : field.getText().toString().trim();
    }

    /**
     * «Calcular ruta» con el destino escrito y sin elegir: busca y, si el primer resultado es el claro (pickClear), lo
     * elige y calcula; si no, enseña los resultados con «toca uno». Con una parada intermedia en curso no se toca nada.
     */
    private void searchThenCalculate(String q) {
        hideKeyboard();
        busy = true;
        error = null;
        paintDepart();
        paintResult();
        searching = true;
        results = null;
        searchNote = null;
        paintWhere();
        double[] me = RoutePlanner.lastKnown(act);
        new Thread(() -> {
            List<RoutePlanner.Place> found = PlaceSearch.search(act, q, me == null ? Double.NaN : me[0], me == null ? Double.NaN : me[1]);
            main.post(() -> {
                busy = false;
                searching = false;
                RoutePlanner.Place clear = pickClear(q, found, me);
                if (clear != null) {
                    choose(clear);
                    calculate();
                    return;
                }
                results = found;
                // El aviso va encima de los resultados, donde se mira; abajo, junto al botón, no se veía (probado en el móvil).
                searchNote = Str.get(found.isEmpty() ? R.string.hql_pr_no_results : R.string.hql_pr_pick_result);
                paintWhere();
                paintDepart();
                paintResult();
            });
        }, "hql-phone-search").start();
    }

    /**
     * Dos resultados con el mismo nombre a menos de esto son el mismo sitio: la ciudad, su municipio y su provincia
     * (con «Zaragoza», el centro de la provincia sale a 32 km de la ciudad).
     */
    static final double SAME_PLACE_M = 60_000;

    /** Otro sitio con el mismo nombre no hace dudar si está al menos este tanto más lejos de ti que el primero. */
    static final double FAR_RATIO = 3;

    /**
     * Puro: el resultado que se puede usar sin preguntar, o null. Uno solo; o el primero si su nombre empieza por lo
     * escrito (sin mayúsculas) y ningún otro se llama igual, salvo que sea el mismo sitio (a menos de SAME_PLACE_M) o
     * esté mucho más lejos de ti (FAR_RATIO veces): «Zaragoza» desde España no pregunta por la de México, pero dos
     * «Valencia» a distancias parecidas sí se preguntan. me: la posición del móvil, o null.
     */
    static RoutePlanner.Place pickClear(String q, List<RoutePlanner.Place> found, double[] me) {
        if (found == null || found.isEmpty()) return null;
        if (found.size() == 1) return found.get(0);
        RoutePlanner.Place first = found.get(0);
        String typed = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String name = first.name == null ? "" : first.name.trim().toLowerCase(Locale.ROOT);
        if (typed.isEmpty() || !name.startsWith(typed)) return null;
        double firstFromMe = me == null ? Double.NaN : RoadInfo.dist(me[0], me[1], first.lat, first.lon);
        for (int i = 1; i < found.size(); i++) {
            RoutePlanner.Place o = found.get(i);
            String other = o.name == null ? "" : o.name.trim().toLowerCase(Locale.ROOT);
            if (!other.equals(name)) continue;
            if (RoadInfo.dist(first.lat, first.lon, o.lat, o.lon) < SAME_PLACE_M) continue;
            if (!Double.isNaN(firstFromMe) && RoadInfo.dist(me[0], me[1], o.lat, o.lon) >= FAR_RATIO * Math.max(firstFromMe, SAME_PLACE_M)) continue;
            return null;
        }
        return first;
    }

    /** Un reciente que es un sitio guardado: a menos de SavedPlaces.SAME_M, o con su mismo nombre. */
    static boolean isSaved(List<SavedPlaces.Saved> saved, RoutePlanner.Place p) {
        for (SavedPlaces.Saved s : saved) {
            if (RoadInfo.dist(s.lat, s.lon, p.lat, p.lon) < SavedPlaces.SAME_M) return true;
            String name = SavedPlaces.HOME.equals(s.tag) ? Str.get(R.string.hql_pl_home)
                    : SavedPlaces.WORK.equals(s.tag) ? Str.get(R.string.hql_pl_work) : s.name;
            if (name != null && name.equalsIgnoreCase(p.name)) return true;
        }
        return false;
    }

    private void chooseSaved(SavedPlaces.Saved s) {
        // Un viaje guardado (con paradas o de ida y vuelta) se pone entero, como en el coche.
        if (s.isTrip() && !searchingVia) {
            dest = s.place();
            vias.clear();
            vias.addAll(s.via);
            round = s.roundTrip;
            afterChoose();
            return;
        }
        RoutePlanner.Place p = s.place();
        if (SavedPlaces.HOME.equals(s.tag)) p.name = Str.get(R.string.hql_pl_home);
        else if (SavedPlaces.WORK.equals(s.tag)) p.name = Str.get(R.string.hql_pl_work);
        choose(p);
    }

    private void choose(RoutePlanner.Place p) {
        if (searchingVia && dest != null) {
            if (vias.size() < SavedPlaces.MAX_VIA) vias.add(p);
        } else {
            dest = p;
            Config c = new Config(act);
            c.setRecentPlaces(PlaceSearch.remember(c.recentPlaces(), p));
        }
        afterChoose();
    }

    private void afterChoose() {
        searchingVia = false;
        results = null;
        searchNote = null;
        field.setText("");
        hideKeyboard();
        dropPlan();
        paintWhere();
    }

    /** Lo elegido ha cambiado: el plan de antes ya no vale. */
    private void dropPlan() {
        editing = false;
        if (plan == null && error == null) return;
        plan = null;
        charge = null;
        error = null;
        paintResult();
    }

    // ------------------------------------------------------------------ salida

    private void paintDepart() {
        if (departBody == null) return;
        departBody.removeAllViews();
        // Desde dónde: aquí (la última posición del móvil) o Casa.
        SavedPlaces.Saved home = SavedPlaces.tagged(SavedPlaces.parse(new Config(act).savedPlaces()), SavedPlaces.HOME);
        if (home == null) fromHome = false;
        departBody.addView(text(Str.get(R.string.hql_pr_depart), R.style.HQL_Type_BodySmall, PhoneCharts.DIM));
        if (home != null) {
            departBody.addView(PhoneUi.row(act, R.drawable.hql_ph_navigation_arrow, Str.get(R.string.hql_pt_from), "",
                    Str.get(fromHome ? R.string.hql_pr_from_home : R.string.hql_pr_from_here), this::askFrom));
            departBody.addView(PhoneUi.line(act));
        }
        departShown = proposedLine();
        departBody.addView(PhoneUi.row(act, R.drawable.hql_ph_battery_medium, Str.get(R.string.hql_pr_battery), departShown,
                Math.round(socNow()) + " %", this::chooseSoc));
        departBody.addView(PhoneUi.line(act));
        departBody.addView(PhoneUi.row(act, R.drawable.hql_ph_clock, Str.get(R.string.hql_pr_when), "", departAt == 0 ? Str.get(R.string.hql_pr_now)
                : Str.get(sameDay(departAt, System.currentTimeMillis()) ? R.string.hql_pr_today_at : R.string.hql_pr_tomorrow_at, hhmm(departAt)),
                this::askWhen));
        if (calcButton != null) calcButton.setEnabled(!busy);
    }

    /** Eine kurze Liste zur Wahl; jede Zeile mit ihrer Wirkung. */
    private void pick(int title, List<String> labels, List<Runnable> taps) {
        new MaterialAlertDialogBuilder(act)
                .setTitle(Str.get(title))
                .setItems(labels.toArray(new String[0]), (d, i) -> taps.get(i).run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void askFrom() {
        pick(R.string.hql_pt_from, java.util.Arrays.asList(Str.get(R.string.hql_pr_from_here), Str.get(R.string.hql_pr_from_home)),
                java.util.Arrays.asList(() -> setFromHome(false), () -> setFromHome(true)));
    }

    /** Akku bei Abfahrt: der Stand des Autos, übliche Werte oder ein eigener. */
    private void chooseSoc() {
        List<String> labels = new ArrayList<>();
        List<Runnable> taps = new ArrayList<>();
        if (!Double.isNaN(proposedSoc())) {
            labels.add(proposedLine());
            taps.add(() -> setSoc(Double.NaN));
        }
        for (int v : SOC_CHOICES) {
            labels.add(v + " %");
            taps.add(() -> setSoc(v));
        }
        labels.add(Str.get(R.string.hql_pr_battery_other));
        taps.add(this::askSoc);
        pick(R.string.hql_pr_battery, labels, taps);
    }

    private void askWhen() {
        pick(R.string.hql_pr_when, java.util.Arrays.asList(Str.get(R.string.hql_pr_now), Str.get(R.string.hql_pr_today_pick),
                Str.get(R.string.hql_pr_tomorrow_pick)), java.util.Arrays.asList(() -> {
            departAt = 0;
            dropPlan();
            paintDepart();
        }, () -> pickTime(false), () -> pickTime(true)));
    }

    private void setFromHome(boolean home) {
        if (fromHome == home) return;
        fromHome = home;
        dropPlan();
        paintDepart();
    }

    private void setSoc(double v) {
        socChosen = v;
        paintDepart();
        // El plan de carga se rehace con el % nuevo en el siguiente tick (la ruta es la misma).
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    private void askSoc() {
        TextInputEditText e = M3.field(act);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setHint(Str.get(R.string.hql_pr_battery_other_title));
        double now = socNow();
        if (!Double.isNaN(now)) e.setText(String.valueOf(Math.round(now)));
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(4), dp(22), 0);
        box.addView(M3.outlined(e));
        new MaterialAlertDialogBuilder(act)
                .setTitle(Str.get(R.string.hql_pr_battery))
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    try {
                        double v = Double.parseDouble(String.valueOf(e.getText()).trim());
                        setSoc(Math.max(1, Math.min(100, v)));
                    } catch (NumberFormatException ignored) {
                        // Vacío o no es un número: como estaba.
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** «Hoy a las…» o «Mañana a las…»: la hora en el reloj del móvil. Hoy, una hora ya pasada es «ahora». */
    private void pickTime(boolean tomorrow) {
        Calendar c = Calendar.getInstance();
        if (departAt > 0) c.setTimeInMillis(departAt);
        else c.add(Calendar.HOUR_OF_DAY, 1);
        new TimePickerDialog(act, (v, h, m) -> {
            long at = departAt(System.currentTimeMillis(), tomorrow, h, m);
            departAt = at;
            dropPlan();
            paintDepart();
        }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(act)).show();
    }

    /** Puro: la hora de salida (de pared) hoy o mañana a h:m en la zona del móvil; una hora de hoy ya pasada, 0 (ahora). */
    static long departAt(long nowMs, boolean tomorrow, int h, int m) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(nowMs);
        if (tomorrow) c.add(Calendar.DAY_OF_YEAR, 1);
        c.set(Calendar.HOUR_OF_DAY, h);
        c.set(Calendar.MINUTE, m);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long at = c.getTimeInMillis();
        return at <= nowMs ? 0 : at;
    }

    /** La batería que se propone: la de la nube (si hay cuenta y dato) o la indicada en el coche (Config.socPct). */
    private double proposedSoc() {
        CarCloud.Snapshot cs = CarCloud.car();
        if (cs.hasData() && !Double.isNaN(cs.status.socBest())) return cs.status.socBest();
        return new Config(act).socPct();
    }

    /** «Nube de Leapmotor, hace 2 h: 74 %», «Leyendo la nube…» o «La que indicaste: 80 %». */
    private String proposedLine() {
        CarCloud.Snapshot cs = CarCloud.car();
        long now = System.currentTimeMillis();
        if (cs.hasData() && !Double.isNaN(cs.status.socBest())) {
            return Str.get(R.string.hql_pr_battery_cloud, CarCloud.ago(cs.ageMs(now)), cs.status.socBest());
        }
        // Con la sesión cerrada la lectura no llega nunca: se dice (no «Leyendo…» para siempre, visto en el móvil).
        if (cs.state == CarCloud.State.EXPIRED) return Str.get(R.string.hql_pr_battery_closed);
        if (cloudHeld) return Str.get(R.string.hql_pr_battery_cloud_wait);
        double set = new Config(act).socPct();
        return Double.isNaN(set) ? Str.get(R.string.hql_pr_battery_none) : Str.get(R.string.hql_pr_battery_manual, set);
    }

    /** El % con el que se planifica: el elegido o el propuesto (sin ninguno, el 80 %). */
    private double socNow() {
        if (!Double.isNaN(socChosen)) return socChosen;
        double p = proposedSoc();
        return Double.isNaN(p) ? 80 : p;
    }

    // ------------------------------------------------------------------ cálculo

    /** Vom Assistenten: dieses Ziel eintragen und gleich rechnen. */
    void plan(RoutePlanner.Place to, List<RoutePlanner.Place> via, boolean rt) {
        if (busy) return;
        searchingVia = false;
        choose(to);
        vias.clear();
        if (via != null) vias.addAll(via);
        round = rt;
        paintWhere();
        calculate();
    }

    /** «Calcular ruta»: el borrador desde aquí (o Casa) al destino, en otro hilo. */
    private void calculate() {
        if (busy) return;
        if (dest == null) {
            // Escribió el destino pero no tocó ningún resultado (foro, #384): se busca lo escrito y, si hay uno claro, se usa.
            String q = typedText();
            if (PlaceSearch.worthTyping(q)) {
                searchThenCalculate(q);
                return;
            }
            error = Str.get(R.string.hql_pr_no_dest);
            paintResult();
            return;
        }
        if (draft == null) draft = RoutePlanner.draft(act);
        RoutePlanner d = draft;
        busy = true;
        error = null;
        plan = null;
        charge = null;
        editing = false;
        paintDepart();
        paintResult();
        RoutePlanner.Place to = dest;
        List<RoutePlanner.Place> via = new ArrayList<>(vias);
        boolean rt = round;
        long at = departAt;
        double soc = socNow();
        boolean home = fromHome;
        new Thread(() -> {
            RoutePlanner.Plan p = null;
            ChargePlanner.Result cp = null;
            String fail = null;
            try {
                RoutePlanner.Place origin = origin(act, home);
                if (origin == null) throw new NoOriginException();
                p = d.planDraft(origin, to, via, rt, at);
                cp = chargeFor(d, soc);
            } catch (NoOriginException e) {
                fail = "";
            } catch (Exception e) {
                L.w("ruta del móvil: " + Http.safeError(e));
                fail = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                if (RoutePlanner.noNetwork(e)) fail = Str.get(R.string.hql_pr_no_network);
            }
            RoutePlanner.Plan got = p;
            ChargePlanner.Result gotCp = cp;
            String why = fail;
            main.post(() -> {
                busy = false;
                plan = got;
                charge = gotCp;
                planSoc = soc;
                error = why == null ? null : why.isEmpty() ? Str.get(R.string.hql_pr_no_origin) : Str.get(R.string.hql_pr_failed, why);
                paintDepart();
                paintResult();
                // Eine Meldung steht unter den Angaben: dorthin rollen.
                if (plan == null) formScroll.post(() -> formScroll.smoothScrollTo(0, resultBody.getTop()));
            });
        }, "hql-phone-plan").start();
    }

    /** No se sabe desde dónde se sale (sin posición y sin Casa). */
    private static final class NoOriginException extends Exception {
    }

    /** Lo que se espera a una posición nueva del móvil si no tiene ninguna reciente. */
    private static final long FIX_WAIT_MS = 12_000;

    /**
     * La salida (fuera del hilo principal): la última posición conocida del móvil o, si no tiene ninguna reciente, una
     * nueva (como mucho FIX_WAIT_MS); si no, o elegida, Casa. null si nada.
     */
    static RoutePlanner.Place origin(android.content.Context act, boolean fromHome) {
        SavedPlaces.Saved home = SavedPlaces.tagged(SavedPlaces.parse(new Config(act).savedPlaces()), SavedPlaces.HOME);
        double[] me = fromHome ? null : RoutePlanner.lastKnown(act);
        if (me == null && !fromHome) me = freshFix(act, FIX_WAIT_MS);
        if (me != null) {
            RoutePlanner.Place o = new RoutePlanner.Place();
            o.name = Str.get(R.string.hql_pr_from_here);
            o.detail = "";
            o.lat = me[0];
            o.lon = me[1];
            return o;
        }
        return home == null ? null : home.place();
    }

    /** Una posición nueva del móvil (red o GPS), esperando como mucho waitMs: {lat, lon}, o null (sin permiso o sin fix). */
    @android.annotation.SuppressLint("MissingPermission")
    static double[] freshFix(android.content.Context c, long waitMs) {
        android.location.LocationManager lm = c.getSystemService(android.location.LocationManager.class);
        if (lm == null || android.os.Build.VERSION.SDK_INT < 30) return null;
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        android.location.Location[] got = new android.location.Location[1];
        android.os.CancellationSignal cancel = new android.os.CancellationSignal();
        try {
            // A todos los que estén encendidos a la vez: vale la primera que llegue.
            for (String prov : new String[]{"fused", android.location.LocationManager.NETWORK_PROVIDER,
                    android.location.LocationManager.GPS_PROVIDER}) {
                try {
                    if (!lm.isProviderEnabled(prov)) continue;
                    lm.getCurrentLocation(prov, cancel, c.getMainExecutor(), l -> {
                        if (l == null || got[0] != null) return;
                        got[0] = l;
                        done.countDown();
                    });
                } catch (IllegalArgumentException e) {
                    // Ese proveedor no existe en este móvil.
                }
            }
            done.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            cancel.cancel();
        } catch (SecurityException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        android.location.Location l = got[0];
        return l == null ? null : new double[]{l.getLatitude(), l.getLongitude()};
    }

    /** El plan de carga del borrador con el % elegido y la capacidad del coche (la de la nube, si la hay). */
    static ChargePlanner.Result chargeFor(RoutePlanner d, double soc) {
        CarCloud.Snapshot cs = CarCloud.car();
        boolean data = cs.hasData();
        double cap = data && cs.capacityKwh > 0 ? cs.capacityKwh : EnergyModel.usableKwh();
        boolean reev = (data && cs.status.reev()) || CarSpec.current().reev;
        return d.chargePlan(soc, cap, false, reev, false);
    }

    // ------------------------------------------------------------------ el plan

    private void paintResult() {
        if (resultBody == null) return;
        RoutePlanner.Plan p = plan;
        ChargePlanner.Result cp = charge;
        paintedCharge = cp;
        paintedVersion = p == null ? -1 : p.chargerVersion;
        paintForm(p);
        if (p == null || busy) {
            planBody.removeAllViews();
            planBar.removeAllViews();
            dropMap();
        } else {
            paintSheet(p, cp);
        }
        swapPages();
    }

    /** Unter den Angaben beim Planen: Rechnung läuft, Fehler, die schon berechnete und die vorgemerkte Route. */
    private void paintForm(RoutePlanner.Plan p) {
        resultBody.removeAllViews();
        if (busy) resultBody.addView(warn(Str.get(R.string.hql_pr_calculating), PhoneCharts.DIM));
        else if (error != null) resultBody.addView(warn(error, PhoneCharts.WARN));
        else if (p != null) {
            resultBody.addView(PhoneUi.line(act));
            resultBody.addView(PhoneUi.row(act, R.drawable.hql_ph_path, Str.get(R.string.hql_pt_show), p.destination, "", () -> {
                editing = false;
                paintResult();
            }));
        }
        PlannedTrip saved = PlannedTrip.peek(act);
        if (saved != null) {
            resultBody.addView(PhoneUi.line(act));
            resultBody.addView(savedRow(saved));
        }
    }

    /** Das Blatt unter der Karte: Ziel, Ankunft, Akku und Wetter dort, Ladestopps und was man damit tun kann. */
    private void paintSheet(RoutePlanner.Plan p, ChargePlanner.Result cp) {
        LinearLayout in = planBody;
        in.removeAllViews();
        TextView title = text(p.destination, R.style.HQL_Type_HeadlineSmall, PhoneCharts.TEXT);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        in.addView(title);
        String drive = DriveTab.duration(p.totalSeconds);
        boolean stops = cp != null && !cp.stops.isEmpty();
        // «Sin paradas» solo si de verdad no hacen falta (sin cargador alcanzable, o sin plan en un REEV, no se dice).
        String sum = stops ? Str.get(R.string.hql_pr_summary, p.totalKm, drive, DriveTab.duration(Math.round(cp.chargeMinutes * 60)))
                : cp != null && cp.outcome == ChargePlanner.Outcome.NO_STOPS ? Str.get(R.string.hql_pr_summary_nostop, p.totalKm, drive)
                : Str.get(R.string.hql_pr_summary_drive, p.totalKm, drive);
        in.addView(text(sum, R.style.HQL_Type_BodyMedium, PhoneCharts.DIM));
        // Drei Zahlen: wann man ankommt, mit wie viel Akku und welches Wetter dort ist.
        List<String> f = new ArrayList<>();
        long at = arriveAt(p.departAtMs, System.currentTimeMillis(), p.totalSeconds, stops ? cp.chargeMinutes : 0);
        f.add("≈ " + hhmm(at));
        f.add(Str.get(p.roundTrip ? R.string.hql_pl_back : R.string.hql_pt_arrival));
        boolean low = false;
        if (cp != null && cp.outcome != ChargePlanner.Outcome.NO_CHARGER) {
            f.add("≈ " + Math.round(cp.arrivalPct) + "\u00A0%");
            f.add(Str.get(R.string.hql_pt_battery_there));
            low = cp.arrivalPct < new Config(act).planArrivePct() - 0.5;
        }
        if (p.destCode >= 0 && !Double.isNaN(p.destTemp)) {
            f.add(Math.round(p.destTemp) + "\u00A0°C");
            f.add(RouteTab.weatherText(p.destCode));
        }
        LinearLayout figures = PhoneUi.figures(act, f.toArray(new String[0]));
        figures.setPadding(0, dp(14), 0, dp(12));
        if (low) ((TextView) ((ViewGroup) figures.getChildAt(1)).getChildAt(0)).setTextColor(PhoneCharts.WARN);
        in.addView(figures);
        if (p.departAtMs > 0) {
            in.addView(small(Str.get(R.string.hql_pr_depart) + ": " + Str.get(sameDay(p.departAtMs, System.currentTimeMillis())
                    ? R.string.hql_pr_today_at : R.string.hql_pr_tomorrow_at, hhmm(p.departAtMs))));
        }
        if (cp == null) {
            boolean reev = CarSpec.current().reev || (CarCloud.car().hasData() && CarCloud.car().status.reev());
            if (reev) in.addView(warn(Str.get(R.string.hql_pr_reev), PhoneCharts.DIM));
        } else {
            paintPlan(in, p, cp);
        }
        in.addView(PhoneUi.line(act));
        in.addView(PhoneUi.row(act, R.drawable.hql_ph_bookmark_simple, Str.get(R.string.hql_pr_use_next), "", "", this::saveForNext));
        PlannedTrip saved = PlannedTrip.peek(act);
        if (saved != null) {
            in.addView(PhoneUi.line(act));
            in.addView(savedRow(saved));
        }
        in.addView(PhoneUi.line(act));
        in.addView(PhoneUi.row(act, R.drawable.hql_ph_pencil_simple, Str.get(R.string.hql_pt_edit), "", "", this::back));
        in.addView(small(Str.get(R.string.hql_pr_osrm_note)));
        if (p.flatElevation) in.addView(small(Str.get(R.string.hql_pr_flat)));
        View m = mapView(p, cp);
        if (m.getParent() != mapBox) {
            mapBox.removeAllViews();
            mapBox.addView(m, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        planBar.removeAllViews();
        MaterialButton go = PhoneUi.primary(act, Str.get(R.string.hql_pt_gmaps), R.drawable.hql_ph_navigation_arrow_fill);
        go.setOnClickListener(v -> NavApps.goWithStops(act, p, charge));
        planBar.addView(go);
    }

    /** Ankunft (Uhrzeit in ms): Abfahrt oder jetzt, dazu Fahren und Laden. */
    static long arriveAt(long departAtMs, long nowMs, long driveSeconds, double chargeMinutes) {
        return Math.max(departAtMs, nowMs) + driveSeconds * 1000 + Math.round(chargeMinutes * 60_000);
    }

    /**
     * «Usar en el próximo viaje»: la ruta (destino, paradas, ida y vuelta, las paradas fijadas a mano y la velocidad
     * elegida) y lo que salió aquí, para el coche (PlannedTrip). Ya en el coche, la pregunta sale en su pantalla ahora.
     */
    private void saveForNext() {
        RoutePlanner.Plan p = plan;
        RoutePlanner d = draft;
        if (p == null || d == null || dest == null) return;
        ChargePlanner.Result cp = charge;
        PlannedTrip t = new PlannedTrip();
        t.dest = dest;
        t.vias = new ArrayList<>(vias);
        t.round = round;
        t.pins = d.pinsNow();
        t.speedCap = cp != null ? cp.speedCap : 0;
        t.departAtMs = p.departAtMs;
        t.savedAtMs = System.currentTimeMillis();
        t.stops = PlannedTrip.stopsOf(cp);
        t.socPct = planSoc;
        t.arrivalPct = cp != null ? cp.arrivalPct : Double.NaN;
        t.totalKm = p.totalKm;
        t.route = NavApps.points(p, cp);
        PlannedTrip.save(act, t);
        if (RoutePlanner.get() != null) RoutePlanner.offerPlanned(act, 0);
        paintResult();
    }

    /** Die für die nächste Fahrt vorgemerkte Route: wohin, wie viele Stopps, bis wann, und ein X zum Entfernen. */
    private View savedRow(PlannedTrip t) {
        String until = android.text.format.DateFormat.format(
                android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEjmm"), t.expiresAtMs()).toString();
        String body = Str.get(R.string.hql_pr_saved_text, t.dest.name, PlannedTrip.stopsText(t.stops.size()), until);
        if (RoutePlanner.get() != null) body += "\n" + Str.get(R.string.hql_pr_saved_now);
        LinearLayout r = PhoneUi.row(act, R.drawable.hql_ph_bookmark_simple, Str.get(R.string.hql_pr_saved_title), body, "", null);
        r.addView(removeButton(() -> {
            PlannedTrip.clear(act);
            L.i("ruta del móvil: quitada la guardada para el próximo viaje");
            paintResult();
        }));
        return r;
    }

    /** El plan de carga: el consejo de velocidad, los tramos del viaje y cada parada con «Cambiar» e «Ir». */
    private void paintPlan(LinearLayout in, RoutePlanner.Plan p, ChargePlanner.Result cp) {
        // Sin paradas no se repite «llegas con X %»: ya lo dicen el resumen y la línea verde de arriba.
        if (cp.outcome == ChargePlanner.Outcome.NO_CHARGER) {
            in.addView(warn(cp.stops.isEmpty() ? Str.get(R.string.hql_plan_impossible)
                    : Str.get(R.string.hql_plan_summary_stuck, cp.stops.size(), DriveTab.duration(Math.round(cp.chargeMinutes * 60)),
                    cp.kmMark(cp.stops.get(cp.stops.size() - 1).km)), PhoneCharts.WARN));
        }
        double cost = ChargePlanner.cost(cp, new Config(act).fastChargePrice());
        if (!cp.stops.isEmpty() && cost >= 0.5) {
            TextView t = small(Str.get(R.string.hql_pr_cost, Money.format(cost, 0)));
            t.setPadding(0, 0, 0, dp(12));
            in.addView(t);
        }
        // Consejo de velocidad, o la elegida con su «Quitar».
        if (cp.speedCap > 0) {
            in.addView(warn(Str.get(R.string.hql_speed_capped, cp.speedCap), PhoneCharts.OK));
            in.addView(textButton(Str.get(R.string.hql_speed_uncap), () -> setCap(0)));
        } else {
            String t = RouteTab.speedText(cp.speed);
            if (t != null) {
                in.addView(warn(t, cp.speed.rescue ? PhoneCharts.WARN : PhoneCharts.OK));
                if (cp.speed.rescue || cp.speed.stopsAfter < cp.speed.stopsBefore) {
                    int kmh = cp.speed.capKmh;
                    in.addView(textButton(Str.get(R.string.hql_speed_go, kmh), () -> setCap(kmh)));
                }
            }
        }
        // Viaje de varios tramos: con cuánto se llega a cada punto.
        if (p.multi() || p.roundTrip) {
            double[] at = ChargePlanner.arrivals(cp, p.waypointKm);
            for (int i = 0; i < p.waypoints.size() && i < at.length; i++) {
                RoutePlanner.Place w = p.waypoints.get(i);
                boolean last = i == p.waypoints.size() - 1;
                String what = i == p.destIndex ? w.name : last && p.roundTrip ? Str.get(R.string.hql_pl_back) : w.name;
                TextView t = small(Str.get(R.string.hql_pl_leg_line, what, p.waypointKm[i], Math.max(0, at[i])));
                t.setTextColor(at[i] < 10 ? PhoneCharts.WARN : PhoneCharts.DIM);
                in.addView(t);
            }
        }
        if (cp.stops.isEmpty()) {
            addStopControls(in, cp);
            return;
        }
        int n = 1;
        for (ChargePlanner.Stop st : cp.stops) {
            final int idx = n - 1;
            boolean mine = draft != null && draft.isAdded(st.charger);
            boolean low = ChargePlanner.lowVolts(st.charger, cp.carVolts);
            String line = Str.get(R.string.hql_plan_stop_line, cp.kmMark(st.km), st.arrivePct, st.departPct,
                    DriveTab.duration(Math.round(st.minutes * 60))) + " · " + RouteTab.kwText(st.charger);
            if (!Double.isNaN(st.charger.adHocKwh)) {
                double kwh = Math.max(0, st.departPct - st.arrivePct) / 100.0 * cp.capacityKwh;
                double stopCost = RouteTab.stopCost(st.charger, kwh, st.minutes);
                line += "\n" + RouteTab.adHocText(st.charger)
                        + (Double.isNaN(stopCost) ? "" : " · " + Str.get(R.string.hql_adhoc_stop_cost, Money.formatEur(stopCost)));
            }
            if (mine) line += "\n" + Str.get(R.string.hql_add_stop_mine);
            in.addView(PhoneUi.line(act));
            LinearLayout r = PhoneUi.row(act, R.drawable.hql_ph_charging_station, n++ + ". " + RoutePlanner.chargerName(st.charger), line, "",
                    () -> openStop(idx, st, mine));
            if (low) {
                TextView w = text(Str.get(R.string.hql_charger_low_volts, st.charger.maxVolts), R.style.HQL_Type_BodySmall, PhoneCharts.WARN);
                ((LinearLayout) r.getChildAt(1)).addView(w);
            }
            in.addView(r);
        }
        addStopControls(in, cp);
    }

    /** Ein Ladestopp angetippt: ändern (oder, selbst hinzugefügt, entfernen) oder nur dorthin fahren. */
    private void openStop(int idx, ChargePlanner.Stop st, boolean mine) {
        List<String> labels = new ArrayList<>();
        List<Runnable> taps = new ArrayList<>();
        labels.add(Str.get(R.string.hql_pt_gmaps));
        taps.add(() -> NavApps.go(act, st.charger.lat, st.charger.lon));
        if (mine) {
            labels.add(Str.get(R.string.hql_add_stop_remove));
            taps.add(() -> {
                if (draft != null) draft.unpin(st.charger);
                refreshCharge();
            });
        } else {
            labels.add(Str.get(R.string.hql_plan_change));
            taps.add(() -> openStopChange(idx));
        }
        new MaterialAlertDialogBuilder(act)
                .setTitle(RoutePlanner.chargerName(st.charger))
                .setItems(labels.toArray(new String[0]), (d, i) -> taps.get(i).run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Las añadidas a las que no se llega (lo dice el plan) y el botón «Añadir parada de carga». */
    private void addStopControls(LinearLayout in, ChargePlanner.Result cp) {
        for (RoutePlanner.Charger u : cp.unreachable) {
            in.addView(warn(Str.get(R.string.hql_add_stop_unreachable, RoutePlanner.chargerName(u), cp.kmMark(u.kmAlong)), PhoneCharts.WARN));
            in.addView(textButton(Str.get(R.string.hql_add_stop_remove), () -> {
                if (draft != null) draft.unpin(u);
                refreshCharge();
            }));
        }
        in.addView(PhoneUi.line(act));
        in.addView(PhoneUi.row(act, R.drawable.hql_ph_plus, Str.get(R.string.hql_add_stop), "", "", this::openAddStop));
    }

    /**
     * «Añadir parada de carga» (foro LPMFF, #369): un cargador que el conductor conoce, aunque el plan no lo necesite. Se busca
     * por nombre entre los cargadores de la ruta (y, con el botón, por sitio cerca de ella) o se elige de la lista de todos,
     * con su km, potencia y distancia a la ruta; «Añadir» lo fija y el plan se rehace antes y después. Viaja con la ruta.
     */
    private void openAddStop() {
        RoutePlanner d = draft;
        ChargePlanner.Result cp = charge;
        if (d == null || cp == null) return;
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(4), dp(22), dp(8));
        body.addView(small(Str.get(R.string.hql_add_stop_intro)));
        TextInputEditText q = M3.field(act);
        q.setHint(Str.get(R.string.hql_add_stop_search_hint));
        q.setSingleLine(true);
        q.setInputType(InputType.TYPE_CLASS_TEXT);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qlp.topMargin = dp(8);
        body.addView(M3.outlined(q), qlp);
        LinearLayout rows = new LinearLayout(act);
        rows.setOrientation(LinearLayout.VERTICAL);
        LinearLayout placeBox = new LinearLayout(act);
        placeBox.setOrientation(LinearLayout.VERTICAL);
        androidx.appcompat.app.AlertDialog[] dlg = new androidx.appcompat.app.AlertDialog[1];
        List<AddStop.Entry>[] places = newEntryList();
        Runnable use = () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            refreshCharge();
        };
        Runnable fill = () -> {
            String text = q.getText() == null ? "" : q.getText().toString();
            rows.removeAllViews();
            List<AddStop.Entry> list = AddStop.entries(d.allChargers(), text, cp.fromKm, d::offRouteKm);
            rows.addView(subhead(Str.get(R.string.hql_add_stop_list_heading)));
            // Sin ningún cargador de la ruta no es que no coincidan: aún no han llegado (el servicio de mapas tarda o falla).
            if (list.isEmpty()) rows.addView(small(Str.get(d.allChargers().isEmpty() ? R.string.hql_add_stop_loading : R.string.hql_add_stop_none)));
            for (AddStop.Entry e : list) rows.addView(addStopRow(e, cp, () -> {
                d.addStop(e.charger);
                use.run();
            }));
            placeBox.removeAllViews();
            if (places[0] != null) {
                placeBox.addView(subhead(Str.get(R.string.hql_add_stop_place_heading)));
                if (places[0].isEmpty()) placeBox.addView(small(Str.get(R.string.hql_add_stop_place_none)));
                for (AddStop.Entry e : places[0]) placeBox.addView(addStopRow(e, cp, () -> {
                    d.addStop(e.charger);
                    use.run();
                }));
            }
        };
        q.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                fill.run();
            }
        });
        MaterialButton place = M3.button(act, Str.get(R.string.hql_add_stop_place_btn), false);
        place.setOnClickListener(v -> {
            String text = q.getText() == null ? "" : q.getText().toString().trim();
            if (!PlaceSearch.worthTyping(text)) return;
            place.setEnabled(false);
            double[] me = RoutePlanner.lastKnown(act);
            new Thread(() -> {
                List<RoutePlanner.Place> found = PlaceSearch.search(act, text, me == null ? Double.NaN : me[0], me == null ? Double.NaN : me[1]);
                List<AddStop.Entry> near = nearRoute(d, cp, found);
                main.post(() -> {
                    place.setEnabled(true);
                    places[0] = near;
                    fill.run();
                });
            }, "hql-add-stop-search").start();
        });
        body.addView(place);
        body.addView(placeBox);
        body.addView(rows);
        fill.run();
        ScrollView sv = new ScrollView(act);
        sv.addView(body);
        dlg[0] = new MaterialAlertDialogBuilder(act)
                .setTitle(Str.get(R.string.hql_add_stop_title))
                .setView(sv)
                .setNegativeButton(Str.get(R.string.hql_close), null)
                .show();
    }

    @SuppressWarnings("unchecked")
    private static List<AddStop.Entry>[] newEntryList() {
        return (List<AddStop.Entry>[]) new List[1];
    }

    /** De los sitios buscados, los que caen cerca de la ruta y por delante del coche, puestos en ella como cargadores. */
    private static List<AddStop.Entry> nearRoute(RoutePlanner d, ChargePlanner.Result cp, List<RoutePlanner.Place> found) {
        List<AddStop.Entry> out = new ArrayList<>();
        RoutePlanner.Plan p = d.plan();
        if (p == null) return out;
        for (RoutePlanner.Place pl : found) {
            RoutePlanner.Charger c = RoutePlanner.chargerAt(p, pl.name, pl.lat, pl.lon);
            double off = d.offRouteKm(c);
            if (!(off <= AddStop.PLACE_MAX_OFF_KM) || c.kmAlong <= cp.fromKm + ChargePlanner.HERE_KM) continue;
            out.add(new AddStop.Entry(c, off));
        }
        return out;
    }

    /** Una fila de «Añadir parada de carga»: nombre, km · potencia · distancia a la ruta · con cuánto llegas, y «Añadir». */
    private View addStopRow(AddStop.Entry e, ChargePlanner.Result cp, Runnable add) {
        RoutePlanner.Charger c = e.charger;
        double arrive = AddStop.arrivalAt(cp, c);
        LinearLayout item = new LinearLayout(act);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setPadding(0, dp(10), 0, dp(4));
        item.addView(text(RoutePlanner.chargerName(c), R.style.HQL_Type_TitleSmall, PhoneCharts.TEXT));
        item.addView(text(Str.get(R.string.hql_add_stop_line, cp.kmMark(c.kmAlong), RouteTab.kwText(c), e.offKm, Math.max(0, arrive)),
                R.style.HQL_Type_BodySmall, PhoneCharts.DIM));
        if (arrive < ChargePlanner.PIN_MIN_PCT) {
            item.addView(text(Str.get(R.string.hql_add_stop_far), R.style.HQL_Type_BodySmall,
                    PhoneCharts.WARN));
        }
        item.addView(textButton(Str.get(R.string.hql_add_stop_use), add));
        return item;
    }

    /** La velocidad máxima del borrador (0: quitarla): el plan de carga se rehace con ella. */
    private void setCap(int kmh) {
        RoutePlanner d = draft;
        if (d == null) return;
        d.setDraftSpeedCap(kmh);
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    /**
     * «Cambiar» una parada, como en el coche (RouteTab.openStopChange): los cargadores de ese tramo a los que se llega, con
     * cuánto y lo que cambia el tiempo parado; «Usar esta» la fija para este viaje y viaja con la ruta al coche.
     */
    private void openStopChange(int idx) {
        RoutePlanner d = draft;
        ChargePlanner.Result cp = charge;
        if (d == null || cp == null || idx >= cp.stops.size()) return;
        ChargePlanner.Stop st = cp.stops.get(idx);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(4), dp(22), dp(8));
        body.addView(small(Str.get(R.string.hql_plan_change_now, RoutePlanner.chargerName(st.charger), cp.kmMark(st.km), st.arrivePct)));
        androidx.appcompat.app.AlertDialog[] dlg = new androidx.appcompat.app.AlertDialog[1];
        if (d.isPinned(st.charger)) {
            body.addView(textButton(Str.get(R.string.hql_plan_change_unpin), () -> {
                d.unpin(st.charger);
                if (dlg[0] != null) dlg[0].dismiss();
                refreshCharge();
            }));
        }
        List<ChargePlanner.Alternative> alts = d.stopAlternatives(idx);
        boolean any = false;
        for (ChargePlanner.Alternative a : alts) any |= !a.current;
        if (!any) body.addView(small(Str.get(R.string.hql_plan_change_none)));
        for (ChargePlanner.Alternative a : alts) {
            RoutePlanner.Charger c = a.charger;
            LinearLayout item = new LinearLayout(act);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(0, dp(10), 0, dp(4));
            item.addView(text(RoutePlanner.chargerName(c), R.style.HQL_Type_TitleSmall,
                    a.current ? PhoneCharts.ACCENT : PhoneCharts.TEXT));
            item.addView(text(Str.get(R.string.hql_plan_change_line, cp.kmMark(c.kmAlong), a.arrivePct, RouteTab.kwText(c)),
                    R.style.HQL_Type_BodySmall, PhoneCharts.DIM));
            if (a.current) {
                item.addView(text(Str.get(R.string.hql_plan_change_in_plan), R.style.HQL_Type_LabelMedium,
                        PhoneCharts.ACCENT));
            } else {
                item.addView(text(RouteTab.deltaText(a, cp), R.style.HQL_Type_BodySmall,
                        !a.works() ? PhoneCharts.BAD : a.deltaMin > 0.5 ? PhoneCharts.WARN : PhoneCharts.OK));
                if (a.works()) {
                    item.addView(textButton(Str.get(R.string.hql_plan_change_use), () -> {
                        d.pinStop(st.charger, c);
                        if (dlg[0] != null) dlg[0].dismiss();
                        refreshCharge();
                    }));
                }
            }
            body.addView(item);
        }
        body.addView(small(Str.get(R.string.hql_plan_change_note)));
        ScrollView sv = new ScrollView(act);
        sv.addView(body);
        dlg[0] = new MaterialAlertDialogBuilder(act)
                .setTitle(Str.get(R.string.hql_plan_change_title, idx + 1))
                .setView(sv)
                .setNegativeButton(Str.get(R.string.hql_close), null)
                .show();
    }

    /** El plan de carga con lo elegido ahora (una parada fijada o quitada), ya. */
    private void refreshCharge() {
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    // ------------------------------------------------------------------ mapa

    /** El mapa de la ruta (RouteMap.html, el del coche) en una vista; se rehace solo si cambian la ruta o las paradas. */
    private View mapView(RoutePlanner.Plan p, ChargePlanner.Result cp) {
        StringBuilder k = new StringBuilder(String.valueOf(System.identityHashCode(p)));
        if (cp != null) for (ChargePlanner.Stop s : cp.stops) k.append('/').append(Math.round(s.km)).append(':').append(Math.round(s.departPct));
        String key = k.toString();
        if (map != null && key.equals(mapKey)) {
            return map;
        } else {
            dropMap();
            try {
                map = RouteMap.web(act, RouteMap.html(p, cp, draft, RouteMap.Look.phone(act)));
                map.setBackgroundColor(PhoneCharts.SOFT);
                mapKey = key;
            } catch (RuntimeException e) {
                L.w("ruta del móvil: sin WebView para el mapa (" + e.getClass().getSimpleName() + ")");
                map = null;
                mapKey = "";
                return new View(act);
            }
        }
        return map;
    }

    private void dropMap() {
        if (map == null) return;
        ViewGroup parent = (ViewGroup) map.getParent();
        if (parent != null) parent.removeView(map);
        map.destroy();
        map = null;
        mapKey = "";
    }

    // ------------------------------------------------------------------ piezas

    private static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance();
        x.setTimeInMillis(a);
        Calendar y = Calendar.getInstance();
        y.setTimeInMillis(b);
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    private static String hhmm(long ms) {
        return DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(new Date(ms));
    }

    private void focusField() {
        field.requestFocus();
        InputMethodManager imm = act.getSystemService(InputMethodManager.class);
        if (imm != null) imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideKeyboard() {
        InputMethodManager imm = act.getSystemService(InputMethodManager.class);
        if (imm != null && field != null) imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
    }

    private MaterialButton textButton(String label, Runnable tap) {
        MaterialButton b = M3.button(act, label, false);
        b.setOnClickListener(v -> tap.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.START;
        b.setLayoutParams(lp);
        return b;
    }

    private TextView warn(String s, int color) {
        TextView t = text(s, R.style.HQL_Type_BodyMedium, color);
        t.setPadding(0, dp(10), 0, 0);
        return t;
    }

    /** Título pequeño dentro de una tarjeta, con una raya encima (como en «Mi coche»). */
    private View subhead(String s) {
        LinearLayout v = new LinearLayout(act);
        v.setOrientation(LinearLayout.VERTICAL);
        View line = new View(act);
        line.setBackgroundColor(PhoneCharts.GRID);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        llp.topMargin = dp(14);
        llp.bottomMargin = dp(8);
        v.addView(line, llp);
        v.addView(text(s, R.style.HQL_Type_LabelLarge, PhoneCharts.DIM));
        return v;
    }

    private TextView small(String s) {
        TextView t = text(s, R.style.HQL_Type_BodySmall, PhoneCharts.FAINT);
        t.setPadding(0, dp(6), 0, 0);
        return t;
    }

    private TextView text(String s, int appearance, int color) {
        TextView t = new TextView(act);
        t.setTextAppearance(appearance);
        t.setText(s);
        t.setTextColor(color);
        return t;
    }

    private int dp(float d) {
        return Math.round(d * act.getResources().getDisplayMetrics().density);
    }
}
