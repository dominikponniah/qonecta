package com.headqlink.link;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.andrerinas.openheadunit.R;
import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Reiter „Auto" der Handy-App. Die Übersicht zeigt Reichweite, Schloss, das Auto, den Akku, vier Befehle
 * (PhoneCarOrders), die Verbindung und die letzte Fahrt; unten spricht man mit dem Auto. Laden, Verbrauch und Zustand
 * sind eigene Unterseiten mit Zurück. Alles kommt aus der Leapmotor-Cloud (CarCloud); ohne Konto steht hier, was es ist
 * und wie man es verbindet. Gelesen wird nur, solange die Seite zu sehen ist (CarCloud.acquire/release).
 */
final class PhoneCar {
    private static final long TICK_MS = 2_000;
    private static final String CLOUD_OWNER = "phone-car";
    private final Activity act;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Übersicht und Unterseiten. */
    enum Page { OVERVIEW, CHARGE, USAGE, STATE }

    private Page page = Page.OVERVIEW;
    /** Unterseite auf oder zu: Die Zurück-Taste gehört dann dieser Seite (HomeActivity). */
    Runnable onMoved = () -> { };
    private final LinearLayout root;
    private final ScrollView scroll;
    /** „Mit dem Auto sprechen", fest über der Leiste. */
    private final View ask;
    private final LinearLayout col;
    private boolean visible;
    private WebView car3d;
    private boolean ready3d;
    private String sent3d = "";
    private CarCloud.Snapshot snap = CarCloud.snapshot();
    /** Lo que se repinta sin reconstruir la pantalla (el 3D no se destruye en cada tick). */
    private TextView rangeText;
    private TextView socText;
    private Level level;
    private TextView plugText;
    /** La fila de órdenes: se repinta con cada dato (el botón de abrir/cerrar sigue al cierre del coche). */
    private PhoneCarOrders ordersRow;
    private TextView ageText;
    /** Zeilen der Übersicht, die nach dem Lesen der Fahrten gefüllt werden. */
    private Row lastTrip;
    private Row usage;
    private Row state;
    /** Los cinco colores de Leapmotor España del C10 (los mismos que assets/car3d.html), o los tres del T03. */
    private static final int[] C10_PAINTS = {0xFF123C29, 0xFFE6E8E6, 0xFF121316, 0xFF34393F, 0xFF8C8A82};
    private LinearLayout colorRow;
    private LinearLayout viewRow;
    /** Höhe des Autos (Bild oder Foto) auf der Übersicht, in dp. */
    private static final int PHOTO_DP = 220;
    /** Donde va el coche: la foto real del modelo o el 3D (#155). */
    private FrameLayout stage;
    private LinearLayout healthBody;
    private LinearLayout climateBody;
    private String lastShape = "";
    /** «Carga» y «Consumo» (28-10): lo leído de ficheros y de la nube guardada, en otro hilo al entrar y cada minuto. */
    private static final long LOAD_MS = 60_000;
    private List<CloudHistory.Trip> history = new ArrayList<>();
    private List<TripLog.Trip> appTrips = new ArrayList<>();
    private Map<String, MonthlyReport.Summary> months = new HashMap<>();
    private List<ChargeSession> charges = new ArrayList<>();
    /** Cuándo se pidió por última vez a la nube lo de cada periodo. */
    private final Map<CarUsage.Period, Long> windowTriedAt = new HashMap<>();
    private long loadedAt;
    private boolean loading;
    private CarUsage.Period period = CarUsage.Period.WEEK;
    private TextView chargePct;
    private Level chargeLevel;
    private TextView chargeState;
    /** «Desbloquear el cable de carga»: solo con el cable enchufado (29-10, LPMFF). */
    private View cableButton;
    private LinearLayout chargeBody;
    private TextView odoText;
    private LinearLayout usageBody;
    /** «Carga barata»: el estado, el detalle (coste y ahorro), «Cargar ya» y, con el PVPC, los precios por hora. */
    private TextView cheapLine;
    private TextView cheapDetail;
    private MaterialButton cheapNow;
    private PriceBars cheapBars;
    private TextView cheapCaption;
    private boolean cheapBusy;
    private View header;
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            tick();
            main.postDelayed(this, TICK_MS);
        }
    };

    PhoneCar(Activity act) {
        this.act = act;
        PhoneCharts.use(act);
        root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(act);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        PhoneUi.pad(col);
        scroll.addView(col);
        ask = askBar();
        root.addView(ask);
    }

    View view() {
        return root;
    }

    /** Verbindung und Hinweis auf eine neue Version (HomeActivity), unter dem Titel. */
    void setHeader(View v) {
        header = v;
    }

    /** Offene Unterseite. */
    boolean deep() {
        return page != Page.OVERVIEW;
    }

    /** Zurück zur Übersicht. */
    void back() {
        if (deep()) open(Page.OVERVIEW);
    }

    void open(Page p) {
        page = p;
        build();
        scroll.scrollTo(0, 0);
        onMoved.run();
    }

    void show() {
        visible = true;
        if (PhoneInsights.hasAccount(act)) CarCloud.acquire(act, CLOUD_OWNER);
        snap = CarCloud.snapshot();
        build();
        load();
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    void hide() {
        visible = false;
        main.removeCallbacks(ticker);
        CarCloud.release(CLOUD_OWNER);
        drop3d();
    }

    /** Cada tick: si cambia lo que decide la forma de la pantalla (cuenta, datos), se reconstruye; si no, se repinta. */
    private void tick() {
        snap = CarCloud.snapshot();
        if (!shape().equals(lastShape)) build();
        else repaint();
        if (System.currentTimeMillis() - loadedAt > LOAD_MS) load();
    }

    private String shape() {
        return page + ":" + PhoneUi.cloud(act, snap) + (CarOrders.enabled(act) ? "o" : "-") + (AutoLock.enabled(act) ? "l" : "-");
    }

    private void build() {
        lastShape = shape();
        drop3d();
        col.removeAllViews();
        rangeText = null;
        ageText = null;
        ordersRow = null;
        stage = null;
        colorRow = null;
        viewRow = null;
        lastTrip = null;
        usage = null;
        state = null;
        chargePct = null;
        cableButton = null;
        chargeBody = null;
        odoText = null;
        usageBody = null;
        cheapLine = null;
        climateBody = null;
        healthBody = null;
        // Ohne Konto (was es ist und „Konto verbinden"), mit abgelaufener Sitzung oder vor den ersten Daten.
        PhoneUi.Cloud gap = PhoneUi.cloud(act, snap);
        ask.setVisibility(gap == PhoneUi.Cloud.DATA && page == Page.OVERVIEW ? View.VISIBLE : View.GONE);
        if (gap != PhoneUi.Cloud.DATA) {
            col.addView(PhoneUi.title(act, CarSpec.current().name, 4));
            addStage();
            if (header != null) col.addView(header);
            col.addView(line());
            LinearLayout in = PhoneUi.cloudEmpty(act, gap, Str.get(R.string.hql_car_intro));
            in.setPadding(0, dp(22), 0, 0);
            col.addView(in);
            return;
        }
        switch (page) {
            case CHARGE:
                sub(R.string.hql_car_charge_title);
                col.addView(chargeCard());
                col.addView(cheapCard());
                break;
            case USAGE:
                sub(R.string.hql_car_use_title);
                col.addView(usageCard());
                break;
            case STATE:
                sub(R.string.hql_car_health);
                buildState();
                break;
            default:
                buildOverview();
        }
        if (loadedAt > 0) {
            paintRecords();
            paintUsage();
            paintRows();
        }
        repaint();
    }

    private void sub(int title) {
        col.addView(PhoneUi.backTitle(act, Str.get(title), 8, this::back));
    }

    // ------------------------------------------------------------------ Übersicht

    private void buildOverview() {
        LinearLayout top = new LinearLayout(act);
        top.setGravity(Gravity.BOTTOM);
        top.addView(PhoneUi.title(act, CarSpec.current().name, 0),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ageText = text("", R.style.HQL_Type_BodySmall, PhoneCharts.FAINT);
        ageText.setPadding(0, 0, 0, dp(5));
        top.addView(ageText);
        col.addView(top);
        rangeText = text("", R.style.HQL_Type_TitleMedium, PhoneCharts.DIM);
        rangeText.setTypeface(PhoneCharts.REGULAR);
        col.addView(rangeText);
        addStage();
        level = new Level(act);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        llp.topMargin = dp(10);
        col.addView(level, llp);
        LinearLayout under = new LinearLayout(act);
        under.setPadding(0, dp(6), 0, 0);
        socText = text("", R.style.HQL_Type_BodySmall, PhoneCharts.DIM);
        under.addView(socText);
        plugText = text("", R.style.HQL_Type_BodySmall, PhoneCharts.DIM);
        plugText.setGravity(Gravity.END);
        plugText.setPadding(dp(16), 0, 0, 0);
        under.addView(plugText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(under);
        col.addView(orders());
        col.addView(line());
        if (header != null) {
            col.addView(header);
            col.addView(line());
        }
        lastTrip = new Row(R.drawable.hql_ph_road_horizon, Str.get(R.string.hql_dr_last), () -> {
            if (act instanceof HomeActivity) ((HomeActivity) act).showTab(HomeActivity.PAGE_TRIPS);
        });
        col.addView(line());
        usage = new Row(R.drawable.hql_ph_chart_bar, Str.get(R.string.hql_car_use_title), () -> open(Page.USAGE));
        col.addView(line());
        state = new Row(R.drawable.hql_ph_heartbeat, Str.get(R.string.hql_car_health), () -> open(Page.STATE));
    }

    /** Letzte Fahrt und die Woche, sobald die Fahrten gelesen sind. */
    private void paintRows() {
        if (lastTrip == null) return;
        TimeZone tz = TimeZone.getDefault();
        long now = System.currentTimeMillis();
        List<CarUsage.Row> rows = CarUsage.rows(0, Long.MAX_VALUE, history, appTrips);
        if (rows.isEmpty()) {
            lastTrip.set(Str.get(R.string.hql_pc_no_trips), "", PhoneCharts.DIM);
        } else {
            CarUsage.Row r = rows.get(0);
            lastTrip.set(day(r.startMs) + " · " + num(r.km, r.km < 10 ? 1 : 0) + " km · "
                            + PhoneInsights.duration(Math.max(0, (r.endMs - r.startMs) / 60_000)),
                    r.km >= 1 && r.kwh > 0 ? num(r.kwh / r.km * 100, 1) + " kWh/100" : "", PhoneCharts.DIM);
        }
        CarUsage.Totals t = CarUsage.compute(CarUsage.Period.WEEK, now, tz, history, appTrips, months);
        double per = t.per100();
        usage.set(capital(Str.get(R.string.hql_car_use_last7)) + " · " + num(t.km, 0) + " km",
                Double.isNaN(per) ? "" : num(per, 1) + " kWh/100", PhoneCharts.DIM);
    }

    /** Eine Zeile der Übersicht: Symbol, Titel mit einer Angabe darunter, rechts ein Wert und der Pfeil. */
    private final class Row {
        private final TextView sub;
        private final TextView value;

        Row(int icon, String title, Runnable tap) {
            LinearLayout r = new LinearLayout(act);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(dp(64));
            r.setBackground(ripple());
            r.setOnClickListener(v -> tap.run());
            ImageView iv = new ImageView(act);
            iv.setImageResource(icon);
            iv.setImageTintList(ColorStateList.valueOf(PhoneCharts.TEXT));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(24), dp(24));
            ilp.setMarginEnd(dp(14));
            r.addView(iv, ilp);
            LinearLayout t = new LinearLayout(act);
            t.setOrientation(LinearLayout.VERTICAL);
            t.addView(text(title, R.style.HQL_Type_BodyLarge, PhoneCharts.TEXT));
            sub = text("", R.style.HQL_Type_BodySmall, PhoneCharts.DIM);
            sub.setVisibility(View.GONE);
            t.addView(sub);
            r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            value = text("", R.style.HQL_Type_TitleSmall, PhoneCharts.TEXT);
            value.setPadding(dp(10), 0, 0, 0);
            r.addView(value);
            ImageView go = new ImageView(act);
            go.setImageResource(R.drawable.ic_chevron_right);
            go.setImageTintList(ColorStateList.valueOf(PhoneCharts.DIM));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(22), dp(22));
            glp.setMarginStart(dp(8));
            r.addView(go, glp);
            col.addView(r);
        }

        void set(String line, String v, int color) {
            sub.setText(line);
            sub.setTextColor(color);
            sub.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
            value.setText(v);
        }
    }

    private static android.graphics.drawable.Drawable ripple() {
        return new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), null,
                new android.graphics.drawable.ColorDrawable(Color.WHITE));
    }

    private View line() {
        View v = new View(act);
        v.setBackgroundColor(PhoneCharts.GRID);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));
        return v;
    }

    /** Das Feld unten: antippen und einen Befehl ans Auto sprechen (CarControlActivity, mit Rückfrage und PIN). */
    private View askBar() {
        LinearLayout bar = new LinearLayout(act);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(20), dp(5), dp(5), dp(5));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(PhoneCharts.TRACK);
        bg.setCornerRadius(dp(28));
        bar.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(PhoneCharts.RIPPLE), bg, null));
        bar.setOnClickListener(v -> order(CarControlActivity.VOICE));
        bar.addView(text(Str.get(R.string.hql_cw_voice), R.style.HQL_Type_BodyLarge, PhoneCharts.DIM),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView mic = new ImageView(act);
        mic.setImageResource(R.drawable.hql_ph_microphone_fill);
        mic.setImageTintList(ColorStateList.valueOf(act.getColor(R.color.hql_on_primary)));
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(act.getColor(R.color.hql_primary));
        mic.setBackground(dot);
        int p = dp(11);
        mic.setPadding(p, p, p, p);
        bar.addView(mic, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        lp.setMargins(dp(PhoneUi.SIDE), dp(8), dp(PhoneUi.SIDE), dp(12));
        bar.setLayoutParams(lp);
        return bar;
    }

    // ------------------------------------------------------------------ das Auto

    private void addStage() {
        stage = new FrameLayout(act);
        col.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PHOTO_DP)));
        fillStage();
    }

    /** Zustand: das Auto mit der Wahl der Ansicht, Kofferraum, Klima, Reifen, Türen und Temperaturen. */
    private void buildState() {
        addStage();
        viewRow = new LinearLayout(act);
        viewRow.setGravity(Gravity.CENTER);
        viewRow.setContentDescription(Str.get(R.string.hql_pc_view));
        col.addView(viewRow);
        col.addView(colors());
        fillStage();
        healthBody = section(null);
        MaterialButton trunk = new MaterialButton(act, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        trunk.setText(Str.get(R.string.hql_cw_trunk));
        trunk.setIconResource(R.drawable.hql_ic_cw_trunk);
        trunk.setMinHeight(dp(48));
        trunk.setEnabled(CarOrders.enabled(act));
        trunk.setOnClickListener(v -> order("trunk"));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(14);
        tlp.bottomMargin = dp(18);
        col.addView(trunk, tlp);
        climateBody = section(Str.get(R.string.hql_cw_climate));
        TextView note = text(Str.get(R.string.hql_car_note), R.style.HQL_Type_BodySmall, PhoneCharts.FAINT);
        note.setPadding(0, dp(22), 0, 0);
        col.addView(note);
    }

    /** Ein Abschnitt mit Haarlinie und Überschrift; zurück kommt der Platz für den Inhalt. */
    private LinearLayout section(String title) {
        col.addView(line());
        if (title != null) {
            TextView t = text(title, R.style.HQL_Type_TitleMedium, PhoneCharts.TEXT);
            t.setPadding(0, dp(16), 0, 0);
            col.addView(t);
        }
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        col.addView(body);
        return body;
    }

    /** Gewählte Ansicht: "image", "photo", "own" oder "3d"; ohne Wahl beim C10 das Bild, beim T03 das Foto. */
    private String carView() {
        String v = new Config(act).carView();
        boolean t03 = CarSpec.current().isT03();
        if (v.equals("own") && !OwnCarPhoto.exists(act)) v = "";
        if (v.equals("image") && t03) v = "";
        return v.isEmpty() ? (t03 ? "photo" : "image") : v;
    }

    /** Desde HomeActivity, al volver de la cámara o la galería con la foto propia. */
    void refreshStage() {
        fillStage();
    }

    /** Setzt das Auto in seinen Platz (Bild, Foto, eigenes Foto oder 3D) und frischt die Auswahl auf. */
    private void fillStage() {
        if (stage == null) return;
        drop3d();
        stage.removeAllViews();
        String view = carView();
        boolean flat = view.equals("image") ? addImage(stage) : view.equals("own") ? addOwnPhoto(stage)
                : view.equals("photo") && addPhoto(stage);
        if (!flat) setup3d(stage);
        ViewGroup.LayoutParams slp = stage.getLayoutParams();
        if (slp != null) {
            slp.height = view.equals("own") || view.equals("photo") ? ViewGroup.LayoutParams.WRAP_CONTENT : dp(flat ? PHOTO_DP : 250);
            stage.setLayoutParams(slp);
        }
        if (flat) {
            stage.setOnClickListener(page == Page.OVERVIEW && PhoneUi.cloud(act, snap) == PhoneUi.Cloud.DATA
                    ? v -> open(Page.STATE) : null);
        }
        if (colorRow != null) colorRow.setVisibility(flat ? View.GONE : View.VISIBLE);
        if (viewRow == null) return;
        viewRow.removeAllViews();
        if (!CarSpec.current().isT03()) viewRow.addView(viewChip(Str.get(R.string.hql_pc_image), view, "image"));
        viewRow.addView(viewChip(Str.get(R.string.hql_pc_photo), view, "photo"));
        viewRow.addView(viewChip(Str.get(R.string.hql_car_own), view, "own"));
        viewRow.addView(viewChip("3D", view, "3d"));
    }

    private View viewChip(String label, String chosen, String view) {
        boolean on = view.equals(chosen);
        TextView t = text(label, R.style.HQL_Type_LabelLarge, on ? PhoneCharts.ACCENT : PhoneCharts.DIM);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(48));
        t.setMinWidth(dp(48));
        t.setSelected(on);
        t.setPadding(dp(14), 0, dp(14), 0);
        t.setBackground(ripple());
        t.setOnClickListener(v -> {
            // „Meins": ohne Foto, oder nochmals angetippt, das Menü zum Aufnehmen, Wählen oder Entfernen.
            if (view.equals("own") && (on || !OwnCarPhoto.exists(act))) {
                OwnCarPhoto.menu(act, this::fillStage);
                return;
            }
            if (on) return;
            new Config(act).setCarView(view);
            L.i("mi coche: vista " + view);
            fillStage();
            push3d();
        });
        return t;
    }

    /** Das gerenderte C10 (dasselbe Bild wie im Auto), ohne Hintergrund. */
    private boolean addImage(FrameLayout into) {
        ImageView img = new ImageView(act);
        img.setImageResource(R.drawable.hql_c10_rear34);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        into.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return true;
    }

    /** La foto real del modelo (Wikimedia Commons, con su autor y licencia). false si no se pudo cargar. */
    private boolean addPhoto(FrameLayout into) {
        boolean t03 = CarSpec.current().isT03();
        android.graphics.Bitmap bmp;
        try (java.io.InputStream is = act.getAssets().open("car_photos/" + (t03 ? "t03" : "c10") + ".webp")) {
            bmp = android.graphics.BitmapFactory.decodeStream(is);
        } catch (Exception e) {
            L.w("mi coche: sin foto (" + e.getClass().getSimpleName() + ")");
            return false;
        }
        if (bmp == null) return false;
        photoBox(into, bmp, "Alexander Migl · CC BY-SA 4.0 · Wikimedia Commons");
        return true;
    }

    /** La foto del propio coche (OwnCarPhoto). false si no hay o no se pudo leer. */
    private boolean addOwnPhoto(FrameLayout into) {
        android.graphics.Bitmap bmp = OwnCarPhoto.load(act);
        if (bmp == null) return false;
        photoBox(into, bmp, null);
        return true;
    }

    /** Das Foto in voller Breite, höchstens PHOTO_DP hoch, darunter der Urheber, falls nötig. */
    private void photoBox(FrameLayout into, android.graphics.Bitmap bmp, String creditText) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, dp(10), 0, 0);
        com.google.android.material.imageview.ShapeableImageView img = new com.google.android.material.imageview.ShapeableImageView(act);
        img.setImageBitmap(bmp);
        img.setAdjustViewBounds(true);
        img.setMaxHeight(dp(PHOTO_DP));
        img.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        img.setShapeAppearanceModel(img.getShapeAppearanceModel().toBuilder().setAllCornerSizes(dp(12)).build());
        box.addView(img, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (creditText != null) {
            TextView credit = new TextView(act);
            credit.setText(creditText);
            credit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
            credit.setTextColor(PhoneCharts.FAINT);
            credit.setGravity(Gravity.CENTER);
            credit.setPadding(0, dp(4), 0, 0);
            box.addView(credit);
        }
        into.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /**
     * El color de la carrocería (28-10: el selector del 3D no cabe en el móvil, así que va aquí fuera): un círculo por
     * color, el elegido con el aro del acento. Se guarda en Config.carColor, el mismo que usa la pestaña Estado del coche.
     */
    private View colors() {
        colorRow = new LinearLayout(act);
        colorRow.setGravity(Gravity.CENTER);
        colorRow.setPadding(0, dp(4), 0, dp(10));
        // El elegido crece un 15 % (paintColors): que su aro se dibuje sobre el margen y no salga cortado (28-10).
        colorRow.setClipToPadding(false);
        colorRow.setClipChildren(false);
        int[] paints = CarSpec.current().isT03() ? CarArt.T03_PAINTS : C10_PAINTS;
        for (int c : paints) {
            String hex = CarArt.hex(c);
            View dot = new View(act);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(c);
            dot.setBackground(g);
            dot.setTag(hex);
            dot.setContentDescription(hex);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(28), dp(28));
            lp.setMargins(dp(7), 0, dp(7), 0);
            dot.setOnClickListener(v -> {
                new Config(act).setCarColor(hex);
                L.i("mi coche: color " + hex);
                paintColors();
                push3d();
            });
            colorRow.addView(dot, lp);
        }
        paintColors();
        return colorRow;
    }

    /** El aro en el color elegido (sin elegir, el primero). */
    private void paintColors() {
        if (colorRow == null) return;
        String chosen = new Config(act).carColor();
        for (int i = 0; i < colorRow.getChildCount(); i++) {
            View dot = colorRow.getChildAt(i);
            boolean on = chosen.isEmpty() ? i == 0 : chosen.equalsIgnoreCase((String) dot.getTag());
            android.graphics.drawable.GradientDrawable g = (android.graphics.drawable.GradientDrawable) dot.getBackground();
            g.setStroke(dp(on ? 3 : 1), on ? PhoneCharts.ACCENT : PhoneCharts.GRID);
            dot.setScaleX(on ? 1.15f : 1f);
            dot.setScaleY(on ? 1.15f : 1f);
        }
    }

    /** El C10 en 3D (o el T03): la misma página que la pestaña Estado del coche. Sin WebView, el hueco queda vacío. */
    private void setup3d(FrameLayout stage) {
        try {
            WebView w = new WebView(act);
            w.setBackgroundColor(Color.TRANSPARENT);
            w.setVerticalScrollBarEnabled(false);
            w.setHorizontalScrollBarEnabled(false);
            android.webkit.WebSettings ws = w.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setAllowFileAccess(true);
            ws.setAllowFileAccessFromFileURLs(true);
            w.addJavascriptInterface(new Bridge3d(), "HQL");
            w.setWebChromeClient(new android.webkit.WebChromeClient() {
                @Override
                public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                    if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) L.w("3d (móvil): " + m.message());
                    return true;
                }
            });
            // Dentro de un ScrollView: el giro con el dedo es del coche, no de la lista.
            w.setOnTouchListener((v, e) -> {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                return false;
            });
            w.loadUrl("file:///android_asset/car3d.html?mode=phone" + (CarSpec.current().isT03() ? "&model=t03" : ""));
            stage.addView(w, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            car3d = w;
            ready3d = false;
            sent3d = "";
        } catch (RuntimeException e) {
            L.w("3d (móvil): sin WebView (" + e.getClass().getSimpleName() + ")");
            car3d = null;
        }
    }

    private void drop3d() {
        if (car3d == null) return;
        ViewGroup p = (ViewGroup) car3d.getParent();
        if (p != null) p.removeView(car3d);
        car3d.stopLoading();
        car3d.destroy();
        car3d = null;
        ready3d = false;
    }

    private final class Bridge3d {
        @android.webkit.JavascriptInterface
        public void ready() {
            main.post(() -> {
                ready3d = true;
                sent3d = "";
                push3d();
                // Entrada (28-10): el coche aparece girando desde −10° y creciendo desde el 85 %.
                if (car3d != null) {
                    car3d.setAlpha(0f);
                    car3d.setRotation(-10f);
                    car3d.setScaleX(0.85f);
                    car3d.setScaleY(0.85f);
                    car3d.animate().alpha(1f).rotation(0f).scaleX(1f).scaleY(1f).setDuration(700)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                }
            });
        }

        @android.webkit.JavascriptInterface
        public void color(String hex) {
            main.post(() -> new Config(act).setCarColor(hex));
        }


        /** La imagen del coche pintado (PNG en base64) para la pantalla de arranque (SplashView.carImage). */
        @android.webkit.JavascriptInterface
        public void snapshot(String dataUrl) {
            SplashView.saveCarImage(act, dataUrl);
        }

        @android.webkit.JavascriptInterface
        public void failed(String why) {
            main.post(() -> {
                L.i("3d (móvil): " + why);
                drop3d();
            });
        }
    }

    /** Las presiones, las puertas y el maletero al coche en 3D (solo si cambian), como en la pestaña Estado. */
    private void push3d() {
        if (car3d == null || !ready3d || snap.status == null) return;
        LeapStatus s = snap.status;
        try {
            JSONObject d = new JSONObject();
            JSONArray t = new JSONArray();
            JSONArray doors = new JSONArray();
            for (int i = 0; i < 4; i++) {
                double bar = s.tyreBar(i);
                JSONObject o = new JSONObject();
                o.put("text", num(bar, 2));
                o.put("unit", Double.isNaN(bar) ? "" : "bar");
                o.put("warn", s.tyreWarning(i));
                o.put("tag", s.tyreStateAlert(i) ? Str.get(R.string.hql_cloud_tyre_tpms_short) : "");
                t.put(o);
                doors.put(Boolean.TRUE.equals(s.doorOpen(i)));
            }
            d.put("tyres", t);
            d.put("doors", doors);
            d.put("boot", Boolean.TRUE.equals(s.bootOpen));
            d.put("hint", "");
            String color = new Config(act).carColor();
            if (!color.isEmpty()) d.put("color", color);
            String js = d.toString();
            if (js.equals(sent3d)) return;
            sent3d = js;
            car3d.evaluateJavascript("update(" + js + ")", null);
        } catch (org.json.JSONException e) {
            L.w("3d (móvil): " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ órdenes

    /**
     * La fila de la app de Leapmotor (PhoneCarOrders): Abrir/Cerrar (un solo botón si se sabe cómo está el coche) ·
     * Maletero · Clima · Localizar, cada una por CarControlActivity.
     */
    private View orders() {
        boolean on = CarOrders.enabled(act);
        ordersRow = new PhoneCarOrders(act);
        ordersRow.onCharge = () -> open(Page.CHARGE);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(ordersRow.view());
        if (!on) {
            TextView hint = text(Str.get(R.string.hql_cw_off) + " ›", R.style.HQL_Type_BodySmall,
                    PhoneCharts.ACCENT);
            hint.setGravity(Gravity.CENTER);
            hint.setMinHeight(dp(48));
            hint.setOnClickListener(v -> act.startActivity(new Intent(act, CarCloudActivity.class)));
            box.addView(hint);
        }
        // El T03 no se cierra solo al alejarte: la sugerencia, discreta, hasta que se encienda (o con otro coche, nada).
        if (CarSpec.current().isT03() && !AutoLock.enabled(act)) {
            TextView tip = text(Str.get(R.string.hql_autolock_t03) + " ›", R.style.HQL_Type_BodySmall,
                    PhoneCharts.DIM);
            tip.setGravity(Gravity.CENTER);
            tip.setPadding(dp(8), dp(2), dp(8), dp(6));
            tip.setOnClickListener(v -> act.startActivity(new Intent(act, CarCloudActivity.class)));
            box.addView(tip);
        }
        return box;
    }

    /** Una orden: la ventanita del widget (confirma lo que abre, pide el clima, enseña el resultado). */
    private void order(String what) {
        act.startActivity(new Intent(act, CarControlActivity.class).putExtra(CarControlActivity.EXTRA_WHAT, what));
    }

    // ------------------------------------------------------------------ repintado con cada dato

    private void repaint() {
        LeapStatus s = snap.status;
        if (s == null) return;
        long now = System.currentTimeMillis();
        if (ordersRow != null) ordersRow.refresh();
        if (rangeText != null) paintTop(s, now);
        push3d();
        paintChargeNow(s, now);
        paintCheap(now);
        if (odoText != null) {
            odoText.setVisibility(Double.isNaN(s.odometerKm) ? View.GONE : View.VISIBLE);
            odoText.setText(Str.get(R.string.hql_car_use_odo, CarStatusTab.odometer(s.odometerKm), CarSpec.current().name));
        }
        if (climateBody != null) paintClimate(s);
        if (healthBody != null) paintHealth(s);
    }

    /** Reichweite, Zustand und Schloss, der Akku und ob das Kabel steckt. */
    private void paintTop(LeapStatus s, long now) {
        double range = s.evRangeKm();
        String km = Double.isNaN(range) ? "— km" : num(range, 0) + " km";
        // Das Schloss: aus der Cloud oder aus dem letzten bestätigten Befehl, wenn die Cloud ihn noch nicht kennt.
        Boolean locked = snap.demo ? s.locked : CarOrders.locked(act, s.locked);
        String lock = locked == null ? "" : Str.get(locked ? R.string.hql_cloud_locked : R.string.hql_cloud_unlocked);
        boolean moving = !Double.isNaN(s.speedKmh) && s.speedKmh > 1 && snap.ageMs(now) < 15 * 60_000L;
        String line = km + " · " + (moving ? Str.get(R.string.hql_cloud_driving, num(s.speedKmh, 0))
                : Str.get(Boolean.TRUE.equals(s.powerOn) ? R.string.hql_cloud_on : R.string.hql_car_parked));
        if (!lock.isEmpty()) line += " · " + lock;
        android.text.SpannableString sp = new android.text.SpannableString(line);
        sp.setSpan(new android.text.style.ForegroundColorSpan(PhoneCharts.TEXT), 0, km.length(), 0);
        if (Boolean.FALSE.equals(locked)) {
            sp.setSpan(new android.text.style.ForegroundColorSpan(PhoneCharts.WARN), line.length() - lock.length(), line.length(), 0);
        }
        rangeText.setText(sp);
        ageText.setText(CarCloud.ago(snap.ageMs(now)));
        String soc = Str.get(R.string.hql_cloud_battery) + " " + (Double.isNaN(s.socBest()) ? "—" : num(s.socBest(), 0) + " %");
        if (s.reev() && !Double.isNaN(s.combinedRangeKm)) soc += " · " + Str.get(R.string.hql_cloud_total_range, num(s.combinedRangeKm, 0));
        socText.setText(soc);
        level.set(s.socBest());
        boolean plugged = s.charging() || s.pluggedIn();
        plugText.setText(plugged ? stateLine(s, now) : Str.get(R.string.hql_car_unplugged));
        plugText.setTextColor(s.charging() ? PhoneCharts.ACCENT : PhoneCharts.DIM);
        boolean tyre = false;
        for (int i = 0; i < 4; i++) tyre |= s.tyreWarning(i);
        String open = openList(s);
        String health = tyre ? Str.get(R.string.hql_pc_tyres) : open == null ? Str.get(R.string.hql_cloud_doors_closed)
                : Str.get(R.string.hql_cloud_open_list, open);
        state.set(health, "", tyre || open != null ? PhoneCharts.WARN : PhoneCharts.DIM);
    }

    /** «Aparcado», «En marcha · 87 km/h», «Cargando · carga rápida (CC) · 85 kW · completa en 25 min». */
    private String stateLine(LeapStatus s, long now) {
        boolean moving = !Double.isNaN(s.speedKmh) && s.speedKmh > 1 && snap.ageMs(now) < 15 * 60_000L;
        if (s.charging()) {
            String t = Str.get(s.dcPlugged() ? R.string.hql_cloud_charging_dc : R.string.hql_cloud_charging_ac);
            double kw = s.powerKw();
            if (!Double.isNaN(kw)) t += " · " + num(Math.abs(kw), 1) + " kW";
            String left = CarStatusTab.minutes(s.chargeRemainMin);
            if (!left.isEmpty()) t += " · " + Str.get(R.string.hql_cloud_full_in, left);
            return t;
        }
        if (Boolean.TRUE.equals(s.chargeCompleted) && s.pluggedIn()) return Str.get(R.string.hql_cloud_charge_done);
        if (s.pluggedIn()) return Str.get(R.string.hql_cloud_plugged);
        if (moving) return Str.get(R.string.hql_cloud_driving, num(s.speedKmh, 0));
        return Str.get(Boolean.TRUE.equals(s.powerOn) ? R.string.hql_cloud_on : R.string.hql_car_parked);
    }

    /** Clima: el habitáculo, el clima encendido desde aquí (si lo está) y el botón que abre el diálogo del clima. */
    private void paintClimate(LeapStatus s) {
        climateBody.removeAllViews();
        String cabin = Double.isNaN(s.interiorTempC) ? "—" : num(s.interiorTempC, 0) + " °C";
        climateBody.addView(kv(Str.get(R.string.hql_cloud_cabin), cabin, PhoneCharts.TEXT));
        CarCommand.Mode mode = CarOrders.climate(act);
        String st = mode == null ? Str.get(R.string.hql_cloud_off)
                : Str.get(mode == CarCommand.Mode.COLD ? R.string.hql_cc_mode_cold : mode == CarCommand.Mode.HEAT ? R.string.hql_cc_mode_heat
                : R.string.hql_cc_mode_auto);
        int color = mode == null ? PhoneCharts.DIM : mode == CarCommand.Mode.COLD ? act.getColor(R.color.hql_climate_cold)
                : mode == CarCommand.Mode.HEAT ? act.getColor(R.color.hql_climate_heat) : act.getColor(R.color.hql_climate_auto);
        climateBody.addView(kv(Str.get(R.string.hql_cw_climate), st, color));
        String last = new Config(act).getString(CarOrders.K_LAST);
        if (last != null && !last.isEmpty()) {
            climateBody.addView(kv(Str.get(R.string.hql_car_last_order), last, PhoneCharts.FAINT));
        }
        MaterialButton b = new MaterialButton(act, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(Str.get(R.string.hql_cw_climate) + " ›");
        b.setEnabled(CarOrders.enabled(act));
        b.setOnClickListener(v -> order("climate"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        climateBody.addView(b, lp);
    }

    private static final int[] PLACES = {R.string.hql_cloud_pos_fl, R.string.hql_cloud_pos_fr, R.string.hql_cloud_pos_rl, R.string.hql_cloud_pos_rr};

    /** Salud: las cuatro presiones (en ámbar la rueda baja o con aviso), puertas, temperaturas y cuentakilómetros. */
    private void paintHealth(LeapStatus s) {
        healthBody.removeAllViews();
        GridLayout grid = new GridLayout(act);
        grid.setColumnCount(2);
        for (int i = 0; i < 4; i++) {
            double bar = s.tyreBar(i);
            String v = Double.isNaN(bar) ? "—" : num(bar, 2) + " bar";
            if (s.tyreStateAlert(i)) v += " · " + Str.get(R.string.hql_cloud_tyre_tpms_short);
            View cell = kv(capital(Str.get(PLACES[i])), v, s.tyreWarning(i) ? PhoneCharts.WARN : PhoneCharts.TEXT);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = 0;
            lp.columnSpec = GridLayout.spec(i % 2, 1f);
            grid.addView(cell, lp);
        }
        healthBody.addView(grid);
        String open = openList(s);
        healthBody.addView(kv(Str.get(R.string.hql_car_doors),
                open == null ? Str.get(R.string.hql_cloud_doors_closed) : Str.get(R.string.hql_cloud_open_list, open),
                open == null ? PhoneCharts.TEXT : PhoneCharts.WARN));
        if (!Double.isNaN(s.minBatteryTempC)) {
            healthBody.addView(kv(Str.get(R.string.hql_cloud_batt_temp, "").trim(), num(s.minBatteryTempC, 0) + " °C",
                    s.coldBattery() ? PhoneCharts.WARN : PhoneCharts.TEXT));
        }
        healthBody.addView(kv(Str.get(R.string.hql_cloud_odometer), CarStatusTab.odometer(s.odometerKm) + " km", PhoneCharts.TEXT));
        TextView note = text(Str.get(R.string.hql_cloud_tyres_note), R.style.HQL_Type_BodySmall,
                PhoneCharts.FAINT);
        note.setPadding(0, dp(8), 0, 0);
        healthBody.addView(note);
    }

    /** «delantera izquierda» (la etiqueta de las presiones, en minúscula para las frases) como título: «Delantera izquierda». */
    private static String capital(String t) {
        return t == null || t.isEmpty() ? "" : t.substring(0, 1).toUpperCase(Locale.getDefault()) + t.substring(1);
    }

    private static String openList(LeapStatus s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (Boolean.TRUE.equals(s.doorOpen(i))) b.append(b.length() > 0 ? ", " : "").append(Str.get(PLACES[i]));
        }
        if (Boolean.TRUE.equals(s.bootOpen)) b.append(b.length() > 0 ? ", " : "").append(Str.get(R.string.hql_cloud_pos_boot));
        return b.length() == 0 ? null : b.toString();
    }

    // ------------------------------------------------------------------ carga y consumo (como la app de Leapmotor)

    /**
     * Lee en otro hilo lo de «Carga» y «Consumo»: el historial de la nube, los viajes, los meses y las cargas. Lo del
     * móvil se pinta en cuanto está (con lo de la nube que ya hubiera guardado, CarCloud.usageCached); después, con la
     * cuenta, se pide a la nube lo del periodo que se ve y, si llega algo nuevo, se repinta solo «Consumo», como en
     * fetchWindow (1-11: antes todo esperaba a la nube, y con la nube lenta, hasta ~35 s, la tarjeta se quedaba vacía).
     */
    private void load() {
        if (loading) return;
        loading = true;
        loadedAt = System.currentTimeMillis();
        boolean account = PhoneInsights.hasAccount(act);
        CarUsage.Period p = period;
        // El periodo que se ve se pide aquí: que el repintado no lo pida otra vez a la vez.
        if (account) windowTriedAt.put(p, loadedAt);
        Activity a = act;
        new Thread(() -> {
            List<CloudHistory.Trip> h = new ArrayList<>(CarCloud.history());
            if (h.isEmpty() && !DemoMode.active()) {
                JSONObject o = new CarCloudStore(a).history();
                if (o != null) h = CloudHistory.tripsFromJson(o);
            }
            List<TripLog.Trip> t = TripLog.recent(a, 600);
            Map<String, MonthlyReport.Summary> m;
            try {
                m = MonthlyReport.refresh(a);
            } catch (RuntimeException e) {
                m = new HashMap<>();
            }
            List<ChargeSession> c;
            try {
                c = ChargeLog.load(a);
            } catch (RuntimeException e) {
                c = new ArrayList<>();
            }
            List<CloudHistory.Trip> fh = h;
            Map<String, MonthlyReport.Summary> fm = m;
            List<ChargeSession> fc = c;
            // Lo del móvil, ya: no espera a la nube.
            main.post(() -> {
                history = fh;
                appTrips = t;
                months = fm;
                charges = fc;
                if (!visible) return;
                paintRecords();
                paintUsage();
                paintRows();
            });
            // Con la cuenta de Leapmotor, lo del coche para el periodo que se ve (km y reparto). Si no trae nada nuevo (lo
            // guardado aún vale, falla, tope diario), CarCloud.usage devuelve lo mismo que había: nada que repintar.
            // «Carga barata» con el PVPC: los precios por hora para la barrita (Red Eléctrica, como mucho cada media hora);
            // la tarjeta los pinta sola en su siguiente repintado.
            Config cfg = new Config(a);
            if (cfg.cheapCharge() && Tariff.PVPC.equals(cfg.cheapTariff()) && !DemoMode.active()) {
                long t0 = System.currentTimeMillis();
                PvpcPrices.get(a, t0, t0 + 24 * CheapWindow.HOUR_MS);
            }
            boolean news = false;
            if (account) {
                String key = CarUsage.key(p);
                CloudUsage.Window had = CarCloud.usageCached(key);
                long now = System.currentTimeMillis();
                news = CarCloud.usage(a, key, CarUsage.fromMs(p, now, TimeZone.getDefault()), now) != had;
            }
            boolean repaint = news;
            main.post(() -> {
                loading = false;
                if (repaint && visible && period == p) paintUsage();
            });
        }, "hql-phone-car").start();
    }

    /** Pide a la nube lo de un periodo (al cambiar de Semana / Mes / Año) y repinta; una vez cada 30 min por periodo. */
    private void fetchWindow(CarUsage.Period p) {
        if (!PhoneInsights.hasAccount(act)) return;
        long now = System.currentTimeMillis();
        Long tried = windowTriedAt.get(p);
        if (tried != null && now - tried < CarCloud.USAGE_MS) return;
        windowTriedAt.put(p, now);
        Activity a = act;
        new Thread(() -> {
            long t = System.currentTimeMillis();
            CarCloud.usage(a, CarUsage.key(p), CarUsage.fromMs(p, t, TimeZone.getDefault()), t);
            main.post(() -> {
                if (visible && period == p) paintUsage();
            });
        }, "hql-phone-usage").start();
    }

    /** «Carga», como el «Centro de carga» de Leapmotor: el % grande, la batería dibujada, el estado y los registros. */
    private View chargeCard() {
        LinearLayout in = new LinearLayout(act);
        in.setOrientation(LinearLayout.VERTICAL);
        chargePct = text("", R.style.HQL_Type_DisplayMedium, PhoneCharts.TEXT);
        chargePct.setTypeface(PhoneCharts.MEDIUM);
        in.addView(chargePct);
        chargeLevel = new Level(act);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        blp.topMargin = dp(8);
        in.addView(chargeLevel, blp);
        chargeState = text("", R.style.HQL_Type_BodyMedium, PhoneCharts.DIM);
        chargeState.setPadding(0, dp(10), 0, 0);
        in.addView(chargeState);
        com.google.android.material.button.MaterialButton cable = new com.google.android.material.button.MaterialButton(act, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        cable.setText(Str.get(R.string.hql_cc_cable_unlock));
        cable.setIconResource(R.drawable.hql_ic_cw_cable);
        cable.setIconTint(ColorStateList.valueOf(PhoneCharts.ACCENT));
        cable.setTextColor(PhoneCharts.TEXT);
        cable.setOnClickListener(v -> order("cable"));
        cable.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        in.addView(cable, clp);
        cableButton = cable;
        chargeBody = new LinearLayout(act);
        chargeBody.setOrientation(LinearLayout.VERTICAL);
        in.addView(chargeBody);
        return in;
    }

    /** Con cada dato: el %, la batería y el estado («Cargando · CC · 85 kW…», y en la carga en directo, el objetivo). */
    private void paintChargeNow(LeapStatus s, long now) {
        if (chargePct == null) return;
        double soc = s.socBest();
        chargePct.setText(Double.isNaN(soc) ? "—" : num(soc, 0) + " %");
        chargeLevel.set(soc);
        boolean plugged = s.charging() || s.pluggedIn();
        String st = plugged ? stateLine(s, now) : Str.get(R.string.hql_car_unplugged);
        if (!plugged) {
            LastCharge.Mark m = LastCharge.get(act);
            double km = LastCharge.kmSince(m, s.odometerKm);
            if (!Double.isNaN(km)) st += "\n" + Str.get(R.string.hql_car_since_charge, CarStatusTab.odometer(km), day(m.atMs));
        }
        ChargeSession live = s.charging() ? ChargeWatch.session() : null;
        if (live != null) {
            double target = ChargeWatch.barTarget(live);
            double at = live.atMs(target);
            if (live.minutesUntil(target) == 0) st += "\n" + Str.get(R.string.hql_live_ready_title);
            else if (!Double.isNaN(at)) st += "\n" + Str.get(R.string.hql_live_now_at, target) + " · " + ChargeWatch.time((long) at);
        }
        chargeState.setText(st);
        chargeState.setTextColor(s.charging() ? PhoneCharts.ACCENT : PhoneCharts.DIM);
        // Cargando o ya cargado con el cable puesto: soltarlo desde aquí (el T03 no tiene la orden).
        if (cableButton != null) {
            boolean show = CarOrders.cableShown(plugged || s.pluggedInOrWaiting(), new CarCloudStore(act).carType());
            cableButton.setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * Los últimos registros de carga: los que vio Qonecta+ (ChargeLog, con el % y el cargador; el historial de cargas de
     * la nube la rechaza, 28-10). El enlace lleva a Viajes › Cargas (con sus curvas).
     */
    private void paintRecords() {
        if (chargeBody == null) return;
        chargeBody.removeAllViews();
        chargeBody.addView(subhead(Str.get(R.string.hql_car_charge_records)));
        List<ChargeSession> list = PhoneInsights.realCharges(charges);
        if (list.isEmpty()) {
            chargeBody.addView(small(Str.get(R.string.hql_ins_no_charges)));
            return;
        }
        for (int i = 0; i < list.size() && i < 3; i++) {
            ChargeSession s = list.get(i);
            ChargeSession.Sample last = s.last();
            double endSoc = last != null ? last.soc : s.startSoc;
            double kwh = Math.max(0, endSoc - s.startSoc) * s.capacityKwh / 100;
            long min = Math.max(0, ((s.endMs > 0 ? s.endMs : (last != null ? last.atMs : s.startMs)) - s.startMs) / 60_000);
            double peak = 0;
            for (ChargeSession.Sample sm : s.samples) if (!Double.isNaN(sm.kw)) peak = Math.max(peak, sm.kw);
            String where = s.charger != null ? RoutePlanner.chargerName(s.charger) : Str.get(s.dc ? R.string.hql_ins_dc : R.string.hql_ins_ac);
            chargeBody.addView(row(day(s.startMs) + " · " + where, Str.get(R.string.hql_ins_charge_line, num(s.startSoc, 0), num(endSoc, 0),
                    num(kwh, 1), PhoneInsights.duration(min), peak > 0 ? num(peak, 0) : "—")));
        }
        chargeBody.addView(link(Str.get(R.string.hql_car_charge_all)));
    }

    // ------------------------------------------------------------------ «Carga barata»

    /**
     * «Carga barata» (CheapCharge): qué está haciendo (apagada, esperando a que se enchufe en casa, programada de tal a
     * tal hora con su coste y su ahorro, cargando, plan devuelto, o por qué no se pudo), «Cargar ya» mientras hay una
     * ventana puesta y, con el PVPC, los precios por hora de las próximas 24 con la ventana resaltada.
     */
    private View cheapCard() {
        LinearLayout in = new LinearLayout(act);
        in.setOrientation(LinearLayout.VERTICAL);
        in.setPadding(0, dp(22), 0, 0);
        in.addView(line());
        in.addView(space(16));
        in.addView(text(Str.get(R.string.hql_cb_title), R.style.HQL_Type_TitleMedium,
                PhoneCharts.TEXT));
        cheapLine = text("", R.style.HQL_Type_BodyLarge, PhoneCharts.DIM);
        cheapLine.setPadding(0, dp(6), 0, 0);
        in.addView(cheapLine);
        cheapDetail = text("", R.style.HQL_Type_BodySmall, PhoneCharts.FAINT);
        cheapDetail.setPadding(0, dp(2), 0, 0);
        in.addView(cheapDetail);
        cheapNow = new MaterialButton(act, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        cheapNow.setText(Str.get(R.string.hql_cb_charge_now));
        cheapNow.setTextColor(PhoneCharts.TEXT);
        cheapNow.setVisibility(View.GONE);
        cheapNow.setOnClickListener(v -> chargeNow());
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(8);
        in.addView(cheapNow, nlp);
        cheapCaption = text("", R.style.HQL_Type_LabelMedium, PhoneCharts.FAINT);
        cheapCaption.setPadding(0, dp(12), 0, dp(4));
        cheapCaption.setVisibility(View.GONE);
        in.addView(cheapCaption);
        cheapBars = new PriceBars(act);
        cheapBars.setVisibility(View.GONE);
        in.addView(cheapBars, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(76)));
        TextView settings = text(Str.get(R.string.hql_settings) + " ›", R.style.HQL_Type_LabelLarge,
                PhoneCharts.ACCENT);
        settings.setPadding(0, dp(10), dp(12), dp(4));
        settings.setClickable(true);
        settings.setBackgroundResource(android.R.drawable.list_selector_background);
        settings.setOnClickListener(v -> act.startActivity(new Intent(act, SettingsActivity.class)));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(4);
        in.addView(settings, slp);
        return in;
    }

    /** Con cada dato: el estado de «Carga barata» y, con el PVPC, la barrita de precios. */
    private void paintCheap(long now) {
        if (cheapLine == null) return;
        Config cfg = new Config(act);
        CheapCharge.Status st = CheapCharge.status(act, snap, now, new CarCloudStore(act).hasPin(),
                snap.state == CarCloud.State.EXPIRED);
        cheapLine.setText(st.line);
        cheapLine.setTextColor(st.level == 1 ? PhoneCharts.OK : st.level == 2 ? PhoneCharts.WARN : PhoneCharts.DIM);
        cheapDetail.setText(st.detail);
        cheapDetail.setVisibility(st.detail.isEmpty() ? View.GONE : View.VISIBLE);
        cheapNow.setVisibility(st.canChargeNow ? View.VISIBLE : View.GONE);
        cheapNow.setEnabled(!cheapBusy);
        // Los precios por hora: solo con el PVPC y la función encendida (o con una ventana puesta).
        boolean planned = CheapCharge.PLANNED.equals(st.state.phase);
        PvpcPrices.Table table = Tariff.PVPC.equals(cfg.cheapTariff()) && (cfg.cheapCharge() || planned) ? PvpcPrices.cached(act)
                : PvpcPrices.Table.EMPTY;
        boolean some = cheapBars.set(table.times(Money.rate()), now, planned ? st.state.startMs : 0, planned ? st.state.endMs : 0,
                TimeZone.getDefault());
        cheapBars.setVisibility(some ? View.VISIBLE : View.GONE);
        cheapCaption.setVisibility(some ? View.VISIBLE : View.GONE);
        if (some) {
            String t = Str.get(R.string.hql_cb_prices_title) + " · " + Money.format(cheapBars.min) + "–" + Money.per(cheapBars.max, "kWh");
            if (cheapBars.anyEstimated) t += " · " + Str.get(R.string.hql_cb_prices_est);
            cheapCaption.setText(t);
        }
    }

    /** «Cargar ya»: devuelve el plan del coche (sin ventana) en otro hilo y dice cómo ha ido. */
    private void chargeNow() {
        if (cheapBusy) return;
        cheapBusy = true;
        cheapNow.setEnabled(false);
        android.content.Context app = act.getApplicationContext();
        new Thread(() -> {
            boolean ok;
            try {
                ok = CheapCharge.chargeNow(app, CheapCharge.cloud(app));
            } catch (RuntimeException e) {
                L.w("carga barata: «Cargar ya» fallido (" + e.getClass().getSimpleName() + ")");
                ok = false;
            }
            boolean done = ok;
            main.post(() -> {
                cheapBusy = false;
                android.widget.Toast.makeText(app, Str.get(done ? R.string.hql_cb_now_sent : R.string.hql_cb_now_failed),
                        android.widget.Toast.LENGTH_LONG).show();
                if (visible) paintCheap(System.currentTimeMillis());
            });
        }, "hql-cheap-now").start();
    }

    /**
     * Los precios por hora de las próximas 24 (PVPC): una barra por hora, más alta cuanto más cara; las de la ventana
     * elegida, en el color del acento; las estimadas (mañana, antes de publicarse), más pálidas. Debajo, la hora cada tres.
     */
    static final class PriceBars extends View {
        static final int HOURS = 24;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        final double[] price = new double[HOURS];
        final boolean[] estimated = new boolean[HOURS];
        final boolean[] chosen = new boolean[HOURS];
        private final int[] hourOfDay = new int[HOURS];
        private String key = "";
        double min;
        double max;
        boolean anyEstimated;

        PriceBars(android.content.Context c) {
            super(c);
        }

        /** Los precios desde la hora de ahora; false si no hay ninguno que enseñar. */
        boolean set(PvpcPrices.Table table, long now, long windowStart, long windowEnd, TimeZone tz) {
            CheapWindow.Prices est = table.withEstimates();
            long first = CheapWindow.hourStart(now, tz);
            java.util.Calendar c = java.util.Calendar.getInstance(tz);
            int known = 0;
            double lo = Double.MAX_VALUE;
            double hi = 0;
            boolean anyEst = false;
            StringBuilder k = new StringBuilder();
            for (int i = 0; i < HOURS; i++) {
                long h = first + i * CheapWindow.HOUR_MS;
                double real = table.at(h);
                price[i] = Double.isNaN(real) ? est.at(h) : real;
                estimated[i] = Double.isNaN(real) && !Double.isNaN(price[i]);
                chosen[i] = windowEnd > windowStart && h < windowEnd && h + CheapWindow.HOUR_MS > windowStart;
                c.setTimeInMillis(h);
                hourOfDay[i] = c.get(java.util.Calendar.HOUR_OF_DAY);
                if (!Double.isNaN(price[i])) {
                    known++;
                    lo = Math.min(lo, price[i]);
                    hi = Math.max(hi, price[i]);
                    anyEst |= estimated[i];
                }
                k.append(Double.isNaN(price[i]) ? "-" : String.valueOf(Math.round(price[i] * 10000))).append(estimated[i] ? "e" : "")
                        .append(chosen[i] ? "w" : "").append(',');
            }
            if (known == 0) return false;
            min = lo;
            max = hi;
            anyEstimated = anyEst;
            k.append(first);
            if (!k.toString().equals(key)) {
                key = k.toString();
                invalidate();
            }
            return true;
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float d = getResources().getDisplayMetrics().density;
            float w = getWidth();
            float labels = 14 * d;
            float top = 2 * d;
            float base = getHeight() - labels;
            float slot = w / HOURS;
            float gap = Math.max(1, slot * 0.18f);
            // La más barata no se queda sin barra: la altura va del 18 % al 100 %.
            double span = Math.max(1e-9, max - min);
            p.setStyle(android.graphics.Paint.Style.FILL);
            for (int i = 0; i < HOURS; i++) {
                if (Double.isNaN(price[i])) continue;
                float frac = (float) (0.18 + 0.82 * (price[i] - min) / span);
                int color = chosen[i] ? PhoneCharts.ACCENT : PhoneCharts.FAINT;
                p.setColor(estimated[i] ? (color & 0x00FFFFFF) | 0x73000000 : color);
                r.set(i * slot + gap / 2, base - (base - top) * frac, (i + 1) * slot - gap / 2, base);
                cv.drawRoundRect(r, 2 * d, 2 * d, p);
            }
            p.setColor(PhoneCharts.FAINT);
            p.setTextSize(10 * d);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            for (int i = 0; i < HOURS; i++) {
                if (hourOfDay[i] % 3 != 0) continue;
                cv.drawText(String.format(Locale.ROOT, "%02d", hourOfDay[i]), (i + 0.5f) * slot, getHeight() - 2 * d, p);
            }
        }
    }

    /** «Consumo», como el de la app de Leapmotor: los km del coche, Semana / Mes / Año, las cifras y los últimos viajes. */
    private View usageCard() {
        LinearLayout in = new LinearLayout(act);
        in.setOrientation(LinearLayout.VERTICAL);
        odoText = text("", R.style.HQL_Type_BodyMedium, PhoneCharts.DIM);
        odoText.setPadding(0, dp(2), 0, 0);
        in.addView(odoText);
        com.google.android.material.button.MaterialButtonToggleGroup g = new com.google.android.material.button.MaterialButtonToggleGroup(act);
        g.setSingleSelection(true);
        g.setSelectionRequired(true);
        int[] labels = {R.string.hql_car_use_week, R.string.hql_car_use_month, R.string.hql_car_use_year};
        CarUsage.Period[] values = CarUsage.Period.values();
        for (int i = 0; i < values.length; i++) {
            MaterialButton b = new MaterialButton(act, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            b.setId(View.generateViewId());
            b.setText(Str.get(labels[i]));
            // Sin el relleno ancho de serie: «Semana» cabe entero en un tercio del ancho.
            b.setPaddingRelative(dp(4), b.getPaddingTop(), dp(4), b.getPaddingBottom());
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setSingleLine(true);
            CarUsage.Period p = values[i];
            g.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (p == period) g.check(b.getId());
            b.addOnCheckedChangeListener((btn, on) -> {
                if (!on || period == p) return;
                period = p;
                paintUsage();
            });
        }
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = dp(12);
        in.addView(g, glp);
        usageBody = new LinearLayout(act);
        usageBody.setOrientation(LinearLayout.VERTICAL);
        in.addView(usageBody);
        return in;
    }

    /** Las cifras del periodo elegido y sus últimos viajes. */
    private void paintUsage() {
        if (usageBody == null) return;
        usageBody.removeAllViews();
        TimeZone tz = TimeZone.getDefault();
        long now = System.currentTimeMillis();
        CarUsage.Totals t = CarUsage.compute(period, now, tz, history, appTrips, months);
        // Con la cuenta: los km y la energía que da el coche para la ventana (los mismos que su app); si no, lo nuestro.
        CloudUsage.Window w = CarCloud.usageCached(CarUsage.key(period));
        if (w == null || now - w.atMs >= CarCloud.USAGE_MS || !CarUsage.matches(w, t.fromMs)) fetchWindow(period);
        if (!CarUsage.matches(w, t.fromMs)) w = null;
        boolean carKm = w != null && !Double.isNaN(w.km);
        boolean carKwh = w != null && w.split != null;
        double km = carKm ? w.km : t.km;
        double kwh = carKwh ? w.kwh() : t.kwh;
        double per100 = km >= 1 && kwh > 0 ? kwh / km * 100 : Double.NaN;
        CloudUsage.Split split = carKwh ? w.split : null;
        // La demostración enseña también el reparto (inventado, con la energía de sus viajes).
        if (split == null && DemoMode.active() && t.kwh > 0) split = new CloudUsage.Split(t.kwh * 0.931, t.kwh * 0.032, t.kwh * 0.037);
        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.BOTTOM);
        TextView kmText = text(String.format(Locale.getDefault(), "%,.0f km", km), R.style.HQL_Type_HeadlineMedium,
                PhoneCharts.TEXT);
        head.addView(kmText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(text(periodLabel(t, carKm || carKwh), R.style.HQL_Type_BodySmall,
                PhoneCharts.FAINT));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(14);
        usageBody.addView(head, hlp);
        if (t.trips == 0 && !(km >= 0.5)) {
            usageBody.addView(small(Str.get(R.string.hql_car_use_none)));
            return;
        }
        LinearLayout two = new LinearLayout(act);
        two.addView(stat(num(kwh, 1), "kWh", Str.get(R.string.hql_car_use_energy)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        two.addView(stat(num(per100, 1), "kWh/100", Str.get(R.string.hql_car_use_per100)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        usageBody.addView(two);
        if (split != null && split.percents() != null) usageBody.addView(splitBar(split.percents()));
        // Los viajes se cuentan si nuestros datos cubren la ventana (el año del coche puede ir más atrás que la app).
        String extra = "";
        if (!(carKm && period == CarUsage.Period.YEAR)) extra = t.trips + " " + Str.plural(R.plurals.hql_ins_trips, t.trips);
        double price = new Config(act).electricityPrice();
        if (kwh > 0 && price > 0) extra += (extra.isEmpty() ? "" : " · ") + "≈ " + Money.format(kwh * price);
        boolean fromCar = carKm || carKwh || t.fromCar;
        // Los viajes, en parte del coche y en parte de Qonecta+ (historial de la nube parado): se dice hasta cuándo.
        String source = !carKm && !carKwh && t.carUntilMs > 0
                ? Str.get(R.string.hql_ins_from_mixed, new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(t.carUntilMs)))
                : Str.get(fromCar ? R.string.hql_ins_from_car : R.string.hql_ins_from_app);
        extra += (extra.isEmpty() ? "" : " · ") + source;
        TextView ex = small(extra);
        ex.setPadding(0, dp(10), 0, 0);
        usageBody.addView(ex);
        if (t.rows.isEmpty()) return;
        usageBody.addView(subhead(Str.get(R.string.hql_car_use_trips)));
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.getDefault());
        for (CarUsage.Row r : t.rows) {
            String when = day(r.startMs) + " · " + hm.format(new Date(r.startMs)) + "–" + hm.format(new Date(r.endMs));
            String what = num(r.km, 1) + " km";
            if (!Double.isNaN(r.kwh)) what += " · " + num(r.kwh, 1) + " kWh";
            if (r.km >= 1 && r.kwh > 0) what += " · " + num(r.kwh / r.km * 100, 1) + " kWh/100";
            usageBody.addView(row(when, what));
        }
        usageBody.addView(link(Str.get(R.string.hql_car_use_all)));
    }

    /** Farben der Aufteilung (Fahren, Klima, Übriges): der Akzent und zwei neutrale Stufen; die Werte stehen daneben. */
    private static int[] splitColors() {
        return new int[]{PhoneCharts.ACCENT, PhoneCharts.DIM, PhoneCharts.GRID};
    }

    private static final int[] SPLIT_LABELS = {R.string.hql_car_use_drive, R.string.hql_car_use_ac, R.string.hql_car_use_other};

    /** La barra del reparto (conducción, clima, otros) y su leyenda con el % de cada uno. */
    private View splitBar(double[] pct) {
        LinearLayout v = new LinearLayout(act);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(14), 0, 0);
        LinearLayout bar = new LinearLayout(act);
        for (int i = 0; i < 3; i++) {
            if (pct[i] <= 0) continue;
            View seg = new View(act);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(splitColors()[i]);
            g.setCornerRadius(dp(4));
            seg.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT,
                    (float) Math.max(pct[i], 0.8));
            lp.rightMargin = dp(2);
            bar.addView(seg, lp);
        }
        v.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        LinearLayout legend = new LinearLayout(act);
        legend.setPadding(0, dp(8), 0, 0);
        for (int i = 0; i < 3; i++) {
            LinearLayout cell = new LinearLayout(act);
            cell.setOrientation(LinearLayout.VERTICAL);
            TextView name = text("● " + Str.get(SPLIT_LABELS[i]), R.style.HQL_Type_BodySmall,
                    PhoneCharts.DIM);
            android.text.SpannableString dot = new android.text.SpannableString(name.getText());
            dot.setSpan(new android.text.style.ForegroundColorSpan(splitColors()[i]), 0, 1, 0);
            name.setText(dot);
            cell.addView(name);
            cell.addView(text(num(pct[i], 1) + " %", R.style.HQL_Type_TitleMedium, PhoneCharts.TEXT));
            legend.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        v.addView(legend);
        return v;
    }

    /** «últimos 7 días», «octubre» o «2026 · desde agosto» (con los datos del coche, el año entero: sin «desde»). */
    private static String periodLabel(CarUsage.Totals t, boolean fromCar) {
        switch (t.period) {
            case WEEK:
                return Str.get(R.string.hql_car_use_last7);
            case MONTH:
                return new SimpleDateFormat("LLLL", Locale.getDefault()).format(new Date(t.fromMs));
            default: {
                String y = new SimpleDateFormat("yyyy", Locale.getDefault()).format(new Date(t.fromMs));
                if (t.sinceMs <= 0 || fromCar) return y;
                return y + " · " + Str.get(R.string.hql_car_use_since, new SimpleDateFormat("LLLL", Locale.getDefault()).format(new Date(t.sinceMs)));
            }
        }
    }

    /** Cifra grande con su unidad y la etiqueta debajo. */
    private View stat(String value, String unit, String label) {
        LinearLayout v = new LinearLayout(act);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(10), dp(8), 0);
        LinearLayout line = new LinearLayout(act);
        line.setGravity(Gravity.BOTTOM);
        line.addView(text(value, R.style.HQL_Type_HeadlineSmall, PhoneCharts.TEXT));
        TextView u = text(" " + unit, R.style.HQL_Type_BodyMedium, PhoneCharts.DIM);
        u.setPadding(0, 0, 0, dp(3));
        line.addView(u);
        v.addView(line);
        // En una línea: «Consumo por 100 km» no deja «km» solo debajo con la letra grande del móvil; si no cabe, encoge.
        TextView l = text(label, R.style.HQL_Type_BodySmall, PhoneCharts.FAINT);
        l.setSingleLine(true);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(l, 8, 12, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        v.addView(l, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return v;
    }

    /** Título pequeño de una lista dentro de una tarjeta, con una raya encima. */
    private View subhead(String s) {
        LinearLayout v = new LinearLayout(act);
        v.setOrientation(LinearLayout.VERTICAL);
        View line = new View(act);
        line.setBackgroundColor(PhoneCharts.GRID);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        llp.topMargin = dp(14);
        llp.bottomMargin = dp(10);
        v.addView(line, llp);
        v.addView(text(s, R.style.HQL_Type_LabelLarge, PhoneCharts.DIM));
        return v;
    }

    /** Una fila de lista: el título y una línea pequeña debajo. */
    private View row(String title, String line) {
        LinearLayout v = new LinearLayout(act);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(8), 0, 0);
        v.addView(text(title, R.style.HQL_Type_BodyLarge, PhoneCharts.TEXT));
        v.addView(text(line, R.style.HQL_Type_BodySmall, PhoneCharts.DIM));
        return v;
    }

    private TextView small(String s) {
        TextView t = text(s, R.style.HQL_Type_BodySmall, PhoneCharts.FAINT);
        t.setPadding(0, dp(6), 0, 0);
        return t;
    }

    /** «Todos los viajes ›» / «Todas las cargas ›»: lleva a la pestaña Viajes, donde está todo con sus mapas y curvas. */
    private View link(String s) {
        TextView b = text(s, R.style.HQL_Type_LabelLarge, PhoneCharts.ACCENT);
        b.setPadding(0, dp(10), dp(12), dp(4));
        b.setClickable(true);
        b.setBackgroundResource(android.R.drawable.list_selector_background);
        b.setOnClickListener(v -> {
            if (act instanceof HomeActivity) ((HomeActivity) act).showTab(1);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        lp.gravity = Gravity.START;
        b.setLayoutParams(lp);
        return b;
    }

    private static String day(long ms) {
        return new SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM"), Locale.getDefault()).format(new Date(ms));
    }

    /** Der Akkustand als schmaler Balken; unter 20 % bernsteinfarben, unter 8 % rot. */
    static final class Level extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private double pct = Double.NaN;

        Level(android.content.Context c) {
            super(c);
        }

        void set(double pct) {
            if (Double.compare(pct, this.pct) == 0) return;
            this.pct = pct;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float r = getHeight() / 2f;
            p.setColor(PhoneCharts.GRID);
            cv.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, p);
            if (Double.isNaN(pct)) return;
            float w = getWidth() * (float) Math.max(0, Math.min(100, pct)) / 100f;
            if (w <= 0) return;
            p.setColor(pct < 8 ? PhoneCharts.BAD : pct < 20 ? PhoneCharts.WARN : PhoneCharts.TEXT);
            cv.drawRoundRect(0, 0, Math.max(w, 2 * r), getHeight(), r, r, p);
        }
    }

    // ------------------------------------------------------------------ piezas

    /** Etiqueta pequeña arriba y el valor debajo. */
    private View kv(String label, String value, int color) {
        LinearLayout v = new LinearLayout(act);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(8), dp(8), 0);
        v.addView(text(label, R.style.HQL_Type_LabelMedium, PhoneCharts.FAINT));
        v.addView(text(value, R.style.HQL_Type_TitleMedium, color));
        return v;
    }

    private static String num(double v, int decimals) {
        if (Double.isNaN(v)) return "—";
        return String.format(Locale.getDefault(), decimals == 0 ? "%.0f" : decimals == 1 ? "%.1f" : "%.2f", v);
    }

    private View space(int h) {
        View v = new View(act);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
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
