package dev.monedas.billetera;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONObject;

import java.util.Locale;

/** G5 (28-dic-2026): los dos widgets del teléfono, REAL (dorado) y DEMO (morado). SOLO MUESTRAN: nada de comprar ni vender.
 *  Piden sus datos a la Dell (api/disp/widget) con la identidad del teléfono (la misma de los avisos). Sin internet muestran lo último que hubo. */
public class Widgets extends AppWidgetProvider {
    static final String A_TF = "dev.monedas.billetera.WIDGET_TF";
    static final String A_MAS = "dev.monedas.billetera.WIDGET_MAS";
    static final String A_REF = "dev.monedas.billetera.WIDGET_REF";
    static final String A_PAG = "dev.monedas.billetera.WIDGET_PAG";   // 1.20: ▲ ▼ para pasar de página en la lista cuando no caben todas
    static final long CADA_MS = 25 * 1000L;   // 1.18 (pedido de Ariel): el servicio de avisos lo revisa cada 30 s; aquí solo si ya pasaron 25 s (menos que los 30 s del ritmo, para que el reloj no lo salte)

    int cart() { return 0; }

    // 31-dic-2026: tres carteras, cada una con su widget y su color: 0 = REAL (ladrillo), 1 = DEMO (azul), 2 = DEMO B (verde)
    static final String[] PREF = { "real_", "demo_", "demob_" };   // los de REAL y DEMO conservan el mismo nombre de siempre (nada se pierde al actualizar)
    static final String[] NOMBRE = { "real", "demo", "demo_b" };
    static final String[] TITULOS = { "Monedas · REAL", "Monedas · DEMO", "Monedas · DEMO B" };
    static final int[] FONDOS = { R.drawable.w_fondo_real, R.drawable.w_fondo_demo, R.drawable.w_fondo_demo_b };
    static final int[] COLOR = { 0xFFB9400E, 0xFF0A3FB5, 0xFF0B6B3A };      // botones y barras
    static final int[] COLOR_P = { 0xFF8A2B0F, 0xFF0A3FB5, 0xFF0B6B3A };    // pastillas 1h/4h/1d
    static String nom(int cart) { return NOMBRE[cart]; }
    static Class<?> clase(int cart) { return cart == 2 ? WidgetDemoB.class : (cart == 1 ? WidgetDemo.class : WidgetReal.class); }

    static SharedPreferences pref(Context c) { return c.getSharedPreferences("widget", Context.MODE_PRIVATE); }

    static String k(int cart, String x) { return PREF[cart] + x; }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        pintarTodos(c);
        pedirYPintar(c, cart(), null);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (A_TF.equals(a) || A_MAS.equals(a) || A_REF.equals(a) || A_PAG.equals(a)) {
            SharedPreferences p = pref(c);
            if (A_TF.equals(a)) p.edit().putString(k(cart(), "tf"), i.getStringExtra("tf")).apply();
            if (A_MAS.equals(a)) p.edit().putBoolean(k(cart(), "mas"), !p.getBoolean(k(cart(), "mas"), false)).apply();   // abre o cierra la lista del widget
            if (A_PAG.equals(a)) {   // sube o baja una página (tantas filas como caben); se acomoda al pintar
                int cabe = Math.max(1, p.getInt(k(cart(), "cabe"), 1));
                p.edit().putInt(k(cart(), "pag"), Math.max(0, p.getInt(k(cart(), "pag"), 0) + i.getIntExtra("d", 1) * cabe)).apply();
                pintarTodos(c);
                return;
            }
            pintarTodos(c);   // al instante, con lo último que había
            pedirYPintar(c, cart(), goAsync());
            return;
        }
        super.onReceive(c, i);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, android.os.Bundle opciones) {   // 1.20: al cambiarle el tamaño se vuelve a medir cuántas filas caben
        pintarTodos(c);
    }

    /** Lo llama el servicio de avisos cada minuto: pide datos nuevos solo si ya pasaron 5 minutos y hay widgets puestos. */
    public static void siToca(Context c) {
        try {
            for (int d = 0; d < 3; d++) {
                int cart = d;
                if (ids(c, cart).length == 0) continue;
                if (System.currentTimeMillis() - pref(c).getLong(k(cart, "hora"), 0) < CADA_MS) continue;
                pref(c).edit().putLong(k(cart, "hora"), System.currentTimeMillis()).apply();   // revisor: también cuenta el intento, así sin red no se reintenta cada minuto
                pedirYPintar(c, cart, null);
            }
        } catch (Exception e) { /* nunca debe tumbar el servicio de avisos */ }
    }

    static int[] ids(Context c, int cart) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, clase(cart)));
    }

    static void pedirYPintar(final Context c, final int cart, final PendingResult pr) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    SharedPreferences p = pref(c);
                    String disp = Avisos.pref(c).getString("disp", "");
                    if (disp.length() > 10) {
                        JSONObject pide = new JSONObject().put("disp", disp).put("cartera", nom(cart)).put("tf", p.getString(k(cart, "tf"), "1h"));
                        JSONObject r = Avisos.post(MainActivity.DIRECCION + "api/disp/widget", pide.toString());
                        if (r != null) p.edit().putString(k(cart, "json"), r.toString()).putLong(k(cart, "hora"), System.currentTimeMillis()).apply();
                    }
                    pintarTodos(c);
                } catch (Exception e) { /* sin internet: queda lo último */ }
                finally { if (pr != null) pr.finish(); }
            }
        }).start();
    }

    static void pintarTodos(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            for (int d = 0; d < 3; d++) {
                int cart = d;
                for (int id : ids(c, cart)) {
                    m.updateAppWidget(id, vista(c, cart, altoDp(c, m, id)));
                    try { m.notifyAppWidgetViewDataChanged(id, R.id.w_lista); } catch (Exception e) { /* un widget con problema no frena a los demás */ }
                }
            }
        } catch (Exception e) { /* se vuelve a pintar en la próxima vuelta */ }
    }

    static PendingIntent boton(Context c, int cart, String accion, String tf, int n) { return boton(c, cart, accion, tf, n, 0); }

    static PendingIntent boton(Context c, int cart, String accion, String tf, int n, int d) {
        Intent i = new Intent(c, clase(cart)).setAction(accion);
        if (tf != null) i.putExtra("tf", tf);
        if (d != 0) i.putExtra("d", d);
        return PendingIntent.getBroadcast(c, cart * 100 + n, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    public static String pct(double v) { return String.format(Locale.US, "%+.1f%%", v); }   // como la app y la muestra de Ariel: +2.1%

    static String dinero(double usdt, Double pesos, String simbolo) {
        if (pesos != null && simbolo != null && !simbolo.isEmpty()) return simbolo + String.format(Locale.US, "%,.0f", pesos);
        return String.format(Locale.US, "%+.2f USDT", usdt);
    }

    static String palabra(Context c, String estado) {
        if ("alcista".equals(estado)) return c.getString(R.string.w_alcista);
        if ("bajista".equals(estado)) return c.getString(R.string.w_bajista);
        if ("lateral".equals(estado)) return c.getString(R.string.w_lateral);
        return c.getString(R.string.w_sin);
    }

    /** El alto del widget en dp, tal como lo puso Ariel (vertical: el máximo; horizontal: el mínimo). */
    static int altoDp(Context c, AppWidgetManager m, int id) {
        try {
            android.os.Bundle o = m.getAppWidgetOptions(id);
            boolean horizontal = c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            int h = o.getInt(horizontal ? AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT : AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
            if (h > 0) return h;
        } catch (Exception e) { /* se usa el alto de siempre */ }
        return 380;
    }

    static final int FIJO_DP = 290, FILA_DP = 72, NAV_DP = 46;   // 30-dic: medido en el teléfono de Ariel (el lanzador dice un alto algo mayor que el visible)
    static final int[] FILA_NIVEL = {72, 54, 44}, BARRA_NIVEL = {36, 28, 22}, PAD_ARRIBA = {6, 3, 2}, PAD_ABAJO = {4, 2, 1};
    static final float[] LETRA_NIVEL = {15f, 14f, 13f};   // tamaño del nombre; el detalle va 1 punto menos   // lo que ocupa lo de arriba, cada fila de moneda y la barra ▲ ▼ (medido en el teléfono de Ariel)

    static RemoteViews vista(Context c, int cart, int altoDp) {
       
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_monedas);
        SharedPreferences p = pref(c);
        int tinta = 0xFFFFFFFF, oscuro = 0xFF1B2430;   // el color de cada cartera (DEMO azul, REAL rojo) que baja degradado a blanco: letras blancas arriba y oscuras abajo
        v.setInt(R.id.w_raiz, "setBackgroundResource", FONDOS[cart]);
        // 31-dic (Ariel): tocar el widget donde no hay una moneda (título, espacio, «ninguna moneda en ganancia») lleva a esa cartera, con la misma seguridad (huella o clave)
        Intent irCartera = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("ir_gan", "").putExtra("cartera", nom(cart));
        v.setOnClickPendingIntent(R.id.w_raiz, PendingIntent.getActivity(c, 600 + cart, irCartera, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        v.setTextViewText(R.id.w_titulo, TITULOS[cart]);
        if (cart == 2) v.setTextViewTextSize(R.id.w_titulo, TypedValue.COMPLEX_UNIT_SP, 13);   // «Monedas · DEMO B» es más largo: con letra un poco menor cabe en una línea junto a las pastillas
        v.setTextColor(R.id.w_titulo, tinta);
        int[] abajo = {R.id.w_contador, R.id.w_total};
        for (int t : abajo) v.setTextColor(t, oscuro);
        String tf = p.getString(k(cart, "tf"), "1h");
        String[] tfs = {"1h", "4h", "1d"}; int[] tfId = {R.id.w_tf1, R.id.w_tf4, R.id.w_tf24};
        for (int q = 0; q < 3; q++) {
            boolean on = tfs[q].equals(tf);
            v.setImageViewBitmap(tfId[q], pastilla(tfs[q], on, cart));   // se dibuja como imagen: el teléfono repinta siempre las imágenes (el fondo y el color de letra se quedaban viejos)
            v.setOnClickPendingIntent(tfId[q], boton(c, cart, A_TF, tfs[q], q + 1));
        }
        v.setOnClickPendingIntent(R.id.w_mas, boton(c, cart, A_MAS, null, 4));
        v.setViewVisibility(R.id.w_filas, View.GONE);
        // la app se abre SOLO al tocar una moneda de la lista (pedido de Ariel); el título y el resto no abren nada
        String js = p.getString(k(cart, "json"), "");
        if (js.isEmpty()) {
            v.setImageViewBitmap(R.id.w_sirena_btc, sirena(null));
            v.setImageViewBitmap(R.id.w_sirena_mer, sirena(null));
            v.setTextViewText(R.id.w_txt_btc, ficha("BTC", "", null)); v.setTextViewText(R.id.w_txt_mer, ficha(c.getString(R.string.w_mercado), "", null));
            v.setTextViewText(R.id.w_contador, c.getString(R.string.w_abre));
            v.setTextViewText(R.id.w_total, ""); v.setViewVisibility(R.id.w_mas, View.GONE);
            return v;
        }
        try {
            JSONObject d = new JSONObject(js);
            String simbolo = d.isNull("simbolo") ? null : d.optString("simbolo", null);
            JSONObject t = d.getJSONObject("tendencia");
            JSONObject b = t.getJSONObject("btc"), m = t.getJSONObject("mercado");
            String eb = b.isNull("estado") ? null : b.getString("estado"), em = m.isNull("estado") ? null : m.getString("estado");
            v.setImageViewBitmap(R.id.w_sirena_btc, sirena(eb));
            v.setImageViewBitmap(R.id.w_sirena_mer, sirena(em));
            v.setTextViewText(R.id.w_txt_btc, ficha("BTC", palabra(c, eb) + (b.isNull("cambio") ? "" : " " + pct(b.getDouble("cambio"))), eb));
            v.setTextViewText(R.id.w_txt_mer, ficha(c.getString(R.string.w_mercado), palabra(c, em) + (m.isNull("cambio") ? "" : " " + pct(m.getDouble("cambio"))), em));
            JSONObject g = d.getJSONObject("ganando");
            int n = g.getInt("n");
            v.setTextViewText(R.id.w_contador, c.getString(R.string.w_ganando, n, g.getInt("de")) + (g.optInt("pausa") > 0 ? " · ⏸" + g.optInt("pausa") : ""));   // 1-ene-2027: monedas de la DEMO B en pausa por venta a mano
            if (n == 0) {
                v.setTextViewText(R.id.w_total, c.getString(R.string.w_ninguna)); v.setViewVisibility(R.id.w_mas, View.GONE);
                return v;
            }
            Double pesos = g.isNull("pesos") ? null : g.getDouble("pesos");
            v.setTextViewText(R.id.w_total, (g.isNull("pct") ? "" : pct(g.getDouble("pct")) + " · ") + dinero(g.getDouble("usdt"), pesos, simbolo));
            boolean mas = p.getBoolean(k(cart, "mas"), false);
            v.setViewVisibility(R.id.w_filas, mas ? View.VISIBLE : View.GONE);
            if (mas) filas(c, v, g, cart, simbolo, altoDp);
            v.setViewVisibility(R.id.w_mas, View.VISIBLE);
            v.setImageViewBitmap(R.id.w_mas, botonMas(mas ? c.getString(R.string.w_menos) + " ▴" : c.getString(R.string.w_mas, n) + " ▾", cart));   // se dibuja como imagen: el teléfono la repinta siempre
        } catch (Exception e) {
            v.setTextViewText(R.id.w_contador, c.getString(R.string.w_sin));
        }
        return v;
    }

    static final int[] F_RAIZ = {R.id.f_raiz0, R.id.f_raiz1, R.id.f_raiz2, R.id.f_raiz3, R.id.f_raiz4, R.id.f_raiz5, R.id.f_raiz6, R.id.f_raiz7, R.id.f_raiz8};
    static final int[] F_MON = {R.id.f_moneda0, R.id.f_moneda1, R.id.f_moneda2, R.id.f_moneda3, R.id.f_moneda4, R.id.f_moneda5, R.id.f_moneda6, R.id.f_moneda7, R.id.f_moneda8};
    static final int[] F_DET = {R.id.f_detalle0, R.id.f_detalle1, R.id.f_detalle2, R.id.f_detalle3, R.id.f_detalle4, R.id.f_detalle5, R.id.f_detalle6, R.id.f_detalle7, R.id.f_detalle8};
    static final int[] F_BAR = {R.id.f_barra0, R.id.f_barra1, R.id.f_barra2, R.id.f_barra3, R.id.f_barra4, R.id.f_barra5, R.id.f_barra6, R.id.f_barra7, R.id.f_barra8};

    /** Las filas de la lista van fijas dentro del widget (sin ListView: el teléfono no repintaba bien con él). Tocar una abre la app en esa moneda (Ganancia). */
    static void filas(Context c, RemoteViews v, JSONObject g, int cart, String simbolo, int altoDp) throws Exception {
        org.json.JSONArray lista = g.getJSONArray("lista");
        int masFuera = g.optInt("mas");
        int cupo = F_RAIZ.length - 1;                       // 8 monedas como máximo y la novena fila para «+N»
        int resto = Math.max(0, lista.length() - cupo) + masFuera;
        int monedas = Math.min(lista.length(), cupo);
        int total = monedas + (resto > 0 ? 1 : 0);          // la fila «+N» cuenta como una más de la lista
        // cuántas filas caben en el alto que tiene el widget; si no caben todas, se reserva sitio para ▲ ▼
        int libre = altoDp - FIJO_DP;
        // 1.22 (pedido de Ariel): si no caben, las filas se ACHICAN (la misma barra con su regla, más pequeña) para que quepan siempre; solo si ni así caben salen ▲ ▼
        int nivel = 0;
        if (Build.VERSION.SDK_INT >= 31) { while (nivel < 2 && total * FILA_NIVEL[nivel] > libre) nivel++; }
        int filaDp = FILA_NIVEL[nivel];
        int cabe = Math.max(1, libre / filaDp);
        boolean nav = total > cabe;
        // 1.25: si ni achicando caben, la lista se DESLIZA con el dedo (en vez de ▲ ▼)
        boolean lista_ = nav;
        if (lista_) nav = false;
        if (nav) cabe = Math.max(1, (libre - NAV_DP) / filaDp);
        cabe = Math.min(cabe, F_RAIZ.length);
        SharedPreferences p = pref(c);
        int ult = Math.max(0, total - cabe);
        int desde = Math.max(0, Math.min(p.getInt(k(cart, "pag"), 0), ult));
        p.edit().putInt(k(cart, "cabe"), cabe).putInt(k(cart, "pag"), desde).apply();
        if (lista_) cabe = 0;
        for (int q = 0; q < F_RAIZ.length; q++) {
            int it = desde + q;                              // el puesto de la lista que va en esta fila
            if (q < cabe && it < monedas) {
                JSONObject f = lista.getJSONObject(it);
                int n = f.optInt("compras", 1);
                v.setViewVisibility(F_RAIZ[q], View.VISIBLE);
                v.setViewVisibility(F_BAR[q], View.VISIBLE);
                v.setTextViewText(F_MON[q], f.getString("moneda") + (f.optBoolean("pausa") ? " ⏸" : "") + (n > 1 ? "  ×" + n : ""));
                v.setTextViewText(F_DET[q], pct(f.getDouble("pct")) + " · " + dinero(f.getDouble("usdt"), f.isNull("pesos") ? null : f.getDouble("pesos"), simbolo));
                v.setTextColor(F_MON[q], 0xFF1B2430); v.setTextColor(F_DET[q], 0xFF0E8A3C);
                float dens = c.getResources().getDisplayMetrics().density;
                v.setViewPadding(F_RAIZ[q], 0, Math.round(PAD_ARRIBA[nivel] * dens), 0, Math.round(PAD_ABAJO[nivel] * dens));
                v.setTextViewTextSize(F_MON[q], TypedValue.COMPLEX_UNIT_SP, LETRA_NIVEL[nivel]); v.setTextViewTextSize(F_DET[q], TypedValue.COMPLEX_UNIT_SP, LETRA_NIVEL[nivel] - 1f);
                if (Build.VERSION.SDK_INT >= 31) v.setViewLayoutHeight(F_BAR[q], BARRA_NIVEL[nivel], TypedValue.COMPLEX_UNIT_DIP);
                boolean conMeta = !f.isNull("meta") && f.optDouble("meta", 0) > 0;   // la moneda tiene su meta de ganancia: la barra llega a esa meta
                v.setImageViewBitmap(F_BAR[q], barra(conMeta ? f.optDouble("meta_pct", 0) : f.getDouble("pct"), conMeta ? f.getDouble("meta") : 0, conMeta, cart, nivel));
                Intent ir = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("ir_gan", f.getString("moneda")).putExtra("cartera", nom(cart));
                v.setOnClickPendingIntent(F_RAIZ[q], PendingIntent.getActivity(c, 500 + cart * 20 + q, ir, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else if (q < cabe && it == monedas && resto > 0) {
                v.setViewVisibility(F_RAIZ[q], View.VISIBLE);
                v.setViewVisibility(F_BAR[q], View.GONE);
                v.setTextViewText(F_MON[q], "+" + resto); v.setTextViewText(F_DET[q], "");
                v.setTextColor(F_MON[q], 0xFF1B2430);
            } else {
                v.setViewVisibility(F_RAIZ[q], View.GONE);
            }
        }
        v.setViewVisibility(R.id.w_lista, lista_ ? View.VISIBLE : View.GONE);
        if (lista_) {
            Intent sv = new Intent(c, WidgetFilas.class).putExtra("demo", cart);
            sv.setData(android.net.Uri.parse(sv.toUri(Intent.URI_INTENT_SCHEME) + "#" + pref(c).getString(k(cart, "json"), "").hashCode()));   // si llegan datos nuevos la dirección cambia y el escritorio pide la lista otra vez (no se queda con la vieja)
            v.setRemoteAdapter(R.id.w_lista, sv);
            v.setPendingIntentTemplate(R.id.w_lista, PendingIntent.getActivity(c, 400 + cart,
                    new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        v.setViewVisibility(R.id.f_nav, nav ? View.VISIBLE : View.GONE);
        if (nav) {
            String rango = (desde + 1) + "–" + Math.min(total, desde + cabe) + " / " + total;
            v.setImageViewBitmap(R.id.f_sube, botonPag("▲  " + rango, desde > 0, cart));
            v.setImageViewBitmap(R.id.f_baja, botonPag("▼  " + rango, desde < ult, cart));
            v.setOnClickPendingIntent(R.id.f_sube, boton(c, cart, A_PAG, null, 5, -1));
            v.setOnClickPendingIntent(R.id.f_baja, boton(c, cart, A_PAG, null, 6, 1));
        }
    }

    /** Botón ▲ / ▼ de la lista (dibujado como imagen); apagado si ya no hay más para ese lado. */
    static Bitmap botonPag(String texto, boolean activo, int cart) {
        int w = 360, h = 80;
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(activo ? COLOR[cart] : 0xFFD6DBE3);
        cv.drawRoundRect(new RectF(0, 4, w, h - 4), 28, 28, p);
        p.setColor(activo ? 0xFFFFFFFF : 0xFF8B94A3); p.setTextSize(32); p.setFakeBoldText(true); p.setTextAlign(Paint.Align.CENTER);
        cv.drawText(texto, w / 2f, h / 2f + 11, p);
        return bm;
    }

    static final double ESCALA_SIN_META = 32.0;   // sin meta: la barra se llena a 32 % (Ariel, 29-dic: más trayectoria); si la ganancia pasa, el doble; con meta: se llena a la meta

    private static String num(double x) {
        return Math.abs(x - Math.rint(x)) < 0.005 ? String.valueOf((long) Math.rint(x)) : String.format(java.util.Locale.US, "%.1f", x);
    }

    /** Texto de una ficha: el nombre en oscuro y, debajo, el estado en el color de la tendencia (se lee sobre el gris claro). */
    static CharSequence ficha(String nombre, String estado, String tend) {
        int col = "alcista".equals(tend) ? 0xFF11893F : "bajista".equals(tend) ? 0xFFC62B22 : "lateral".equals(tend) ? 0xFF1F5FC4 : 0xFF5B6675;
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(nombre);
        sb.setSpan(new android.text.style.ForegroundColorSpan(0xFF1B2430), 0, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!estado.isEmpty()) {
            int a = sb.length() + 1;
            sb.append("\n").append(estado);
            sb.setSpan(new android.text.style.ForegroundColorSpan(col), a, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    /** Fin de la regla: 16 % si cabe; si la ganancia lo pasa, el doble (32, 64, 128...) para que la barra nunca se quede pegada. */
    static double escalaSinMeta(double valor) {
        double e = ESCALA_SIN_META;
        while (valor > e && e < 4096) e *= 2;
        return e;
    }

    /** La barra de UNA moneda: avance real (no relativo a las demás) y una regla fina abajo con números. */
    static Bitmap barra(double valor, double meta, boolean conMeta, int cart) { return barra(valor, meta, conMeta, cart, 0); }

    /** nivel 0 = tamaño normal; 1 y 2 = el mismo dibujo (con su regla y sus números) más pequeño, para que quepan más monedas. Nada se quita. */
    static Bitmap barra(double valor, double meta, boolean conMeta, int cart, int nivel) {
        double lleno = conMeta ? meta : escalaSinMeta(valor);
        int w = 720, h = nivel == 0 ? 76 : nivel == 1 ? 58 : 46;
        float y0 = nivel == 0 ? 6 : nivel == 1 ? 4 : 3, y1 = nivel == 0 ? 28 : nivel == 1 ? 20 : 15, rad = (y1 - y0) / 2f, letra = nivel == 0 ? 24 : nivel == 1 ? 20 : 16;
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float x0 = 8, x1 = w - 8;
        p.setColor(0xFFD6DBE3);
        cv.drawRoundRect(new RectF(x0, y0, x1, y1), rad, rad, p);
        double fr = Math.max(0, Math.min(1, valor / lleno));
        if (valor > 0 && fr < 0.02) fr = 0.02;
        if (fr > 0) {
            p.setShader(new android.graphics.LinearGradient(x0, 0, x1, 0, 0xFF2BB673, 0xFF1A9A5C, Shader.TileMode.CLAMP));
            cv.drawRoundRect(new RectF(x0, y0, (float) (x0 + (x1 - x0) * fr), y1), rad, rad, p);
            p.setShader(null);
        }
        p.setColor(0xFF9AA3B0); p.setStrokeWidth(2);
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(0xFF5B6675); t.setTextSize(letra);
        for (int q = 0; q <= 4; q++) {
            float x = x0 + (x1 - x0) * q / 4f;
            cv.drawLine(x, y1 + 3, x, y1 + (nivel == 0 ? 11 : nivel == 1 ? 9 : 7), p);
            String et = num(lleno * q / 4) + (q == 4 ? (conMeta ? "% meta" : "%") : "");
            t.setTextAlign(q == 0 ? Paint.Align.LEFT : q == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            cv.drawText(et, q == 0 ? x0 : q == 4 ? x1 : x, h - (nivel == 0 ? 8 : 5), t);
        }
        return bm;
    }

    /** El botón «Ver más / Ver menos», del color de la cartera (dibujado como imagen). */
    static Bitmap botonMas(String texto, int cart) {
        int w = 720, h = 88;
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(COLOR[cart]);
        cv.drawRoundRect(new RectF(0, 4, w, h - 4), 30, 30, p);
        p.setColor(0xFFFFFFFF); p.setTextSize(36); p.setFakeBoldText(true); p.setTextAlign(Paint.Align.CENTER);
        cv.drawText(texto, w / 2f, h / 2f + 13, p);
        return bm;
    }

    /** La sirena: base oscura y cúpula con brillo, del color de la tendencia (verde sube, rojo baja, azul lateral, gris sin dato). Sin sombra. */
    static Bitmap pastilla(String texto, boolean on, int cart) {
        int w = 150, h = 84;
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(on ? 0xE6FFFFFF : 0x33FFFFFF);
        cv.drawRoundRect(new android.graphics.RectF(0, 0, w, h), 30, 30, p);
        p.setColor(on ? COLOR_P[cart] : 0xFFFFFFFF);
        p.setTextSize(38); p.setFakeBoldText(true); p.setTextAlign(Paint.Align.CENTER);
        cv.drawText(texto, w / 2f, h / 2f + 13, p);
        return bm;
    }

    static Bitmap sirena(String estado) {
        int s = 220;
        int col = "alcista".equals(estado) ? 0xFF22B857 : "bajista".equals(estado) ? 0xFFE5392F : "lateral".equals(estado) ? 0xFF2F8CF0 : 0xFF9AA3AF;
        int claro = mezcla(col, 0xFFFFFFFF, 0.55f), oscuro = mezcla(col, 0xFF000000, 0.35f);
        Bitmap bm = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = s / 2f, baseY = s * 0.72f, r = s * 0.36f;
        Path cup = new Path();
        cup.moveTo(cx - r, baseY);
        cup.arcTo(new RectF(cx - r, baseY - r * 1.25f, cx + r, baseY + r * 0.75f), 180, 180);
        cup.close();
        // cúpula: color de la tendencia, más clara a la izquierda y más oscura a la derecha (como la del dibujo)
        p.setShader(new LinearGradient(cx - r, 0, cx + r, 0, new int[]{claro, col, col, oscuro}, new float[]{0f, 0.3f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        cv.drawPath(cup, p);
        p.setShader(null);
        // rayitas verticales finas a la derecha
        p.setColor(0x40FFFFFF); p.setStrokeWidth(2);
        for (int q = 0; q < 5; q++) {
            float x = cx + r * (0.45f + q * 0.11f);
            double dy = Math.sqrt(Math.max(0, 1 - Math.pow((x - cx) / r, 2))) * r * 1.25f;
            cv.drawLine(x, (float) (baseY - dy * 0.92f), x, baseY - 2, p);
        }
        // brillo curvo arriba a la izquierda
        p.setColor(0x99FFFFFF); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(9); p.setStrokeCap(Paint.Cap.ROUND);
        cv.drawArc(new RectF(cx - r * 0.82f, baseY - r * 1.12f, cx + r * 0.2f, baseY + r * 0.3f), 195, 60, false, p);
        // lente blanca en el centro, con aro suave
        p.setStyle(Paint.Style.FILL);
        float lx = cx, ly = baseY - r * 0.55f;
        p.setColor(0x55FFFFFF); cv.drawCircle(lx, ly, r * 0.36f, p);
        p.setColor(0xCCFFFFFF); cv.drawCircle(lx, ly, r * 0.20f, p);
        // base: franja gris clara y, debajo, base oscura
        p.setColor(0xFFB6BCC6);
        cv.drawRoundRect(new RectF(cx - r * 1.18f, baseY - 2, cx + r * 1.18f, baseY + s * 0.075f), 10, 10, p);
        p.setColor(0xFF2A2F37);
        cv.drawRoundRect(new RectF(cx - r * 1.18f, baseY + s * 0.05f, cx + r * 1.18f, baseY + s * 0.14f), 12, 12, p);
        return bm;
    }

    static int mezcla(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t), g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t), bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }
}
