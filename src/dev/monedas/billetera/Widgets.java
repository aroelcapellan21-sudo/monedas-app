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
    static final long CADA_MS = 5 * 60 * 1000L;   // lo pide el servicio de avisos (ya corre cada minuto); aquí solo si ya pasaron 5 min

    boolean demo() { return false; }

    static SharedPreferences pref(Context c) { return c.getSharedPreferences("widget", Context.MODE_PRIVATE); }

    static String k(boolean demo, String x) { return (demo ? "demo_" : "real_") + x; }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        pintarTodos(c);
        pedirYPintar(c, demo(), null);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (A_TF.equals(a) || A_MAS.equals(a) || A_REF.equals(a)) {
            SharedPreferences p = pref(c);
            if (A_TF.equals(a)) p.edit().putString(k(demo(), "tf"), i.getStringExtra("tf")).apply();
            if (A_MAS.equals(a)) p.edit().putBoolean(k(demo(), "mas"), !p.getBoolean(k(demo(), "mas"), false)).apply();   // abre o cierra la lista del widget
            pintarTodos(c);   // al instante, con lo último que había
            pedirYPintar(c, demo(), goAsync());
            return;
        }
        super.onReceive(c, i);
    }

    /** Lo llama el servicio de avisos cada minuto: pide datos nuevos solo si ya pasaron 5 minutos y hay widgets puestos. */
    public static void siToca(Context c) {
        try {
            for (int d = 0; d < 2; d++) {
                boolean demo = d == 1;
                if (ids(c, demo).length == 0) continue;
                if (System.currentTimeMillis() - pref(c).getLong(k(demo, "hora"), 0) < CADA_MS) continue;
                pref(c).edit().putLong(k(demo, "hora"), System.currentTimeMillis()).apply();   // revisor: también cuenta el intento, así sin red no se reintenta cada minuto
                pedirYPintar(c, demo, null);
            }
        } catch (Exception e) { /* nunca debe tumbar el servicio de avisos */ }
    }

    static int[] ids(Context c, boolean demo) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, demo ? WidgetDemo.class : WidgetReal.class));
    }

    static void pedirYPintar(final Context c, final boolean demo, final PendingResult pr) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    SharedPreferences p = pref(c);
                    String disp = Avisos.pref(c).getString("disp", "");
                    if (disp.length() > 10) {
                        JSONObject pide = new JSONObject().put("disp", disp).put("cartera", demo ? "demo" : "real").put("tf", p.getString(k(demo, "tf"), "1h"));
                        JSONObject r = Avisos.post(MainActivity.DIRECCION + "api/disp/widget", pide.toString());
                        if (r != null) p.edit().putString(k(demo, "json"), r.toString()).putLong(k(demo, "hora"), System.currentTimeMillis()).apply();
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
            for (int d = 0; d < 2; d++) {
                boolean demo = d == 1;
                for (int id : ids(c, demo)) { m.updateAppWidget(id, vista(c, demo)); m.notifyAppWidgetViewDataChanged(id, R.id.w_filas); }
            }
        } catch (Exception e) { /* se vuelve a pintar en la próxima vuelta */ }
    }

    static PendingIntent boton(Context c, boolean demo, String accion, String tf, int n) {
        Intent i = new Intent(c, demo ? WidgetDemo.class : WidgetReal.class).setAction(accion);
        if (tf != null) i.putExtra("tf", tf);
        return PendingIntent.getBroadcast(c, (demo ? 100 : 0) + n, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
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

    static RemoteViews vista(Context c, boolean demo) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_monedas);
        SharedPreferences p = pref(c);
        int tinta = 0xFFFFFFFF, oscuro = 0xFF1B2430;   // el color de cada cartera (DEMO azul, REAL rojo) que baja degradado a blanco: letras blancas arriba y oscuras abajo
        v.setInt(R.id.w_raiz, "setBackgroundResource", demo ? R.drawable.w_fondo_demo : R.drawable.w_fondo_real);
        v.setTextViewText(R.id.w_titulo, demo ? "Monedas · DEMO" : "Monedas · REAL");
        int[] tx = {R.id.w_titulo, R.id.w_txt_btc, R.id.w_txt_mer};
        for (int t : tx) v.setTextColor(t, tinta);
        int[] abajo = {R.id.w_contador, R.id.w_total, R.id.w_mas};
        for (int t : abajo) v.setTextColor(t, oscuro);
        String tf = p.getString(k(demo, "tf"), "1h");
        String[] tfs = {"1h", "4h", "1d"}; int[] tfId = {R.id.w_tf1, R.id.w_tf4, R.id.w_tf24};
        for (int q = 0; q < 3; q++) {
            boolean on = tfs[q].equals(tf);
            v.setImageViewBitmap(tfId[q], pastilla(tfs[q], on, demo));   // se dibuja como imagen: el teléfono repinta siempre las imágenes (el fondo y el color de letra se quedaban viejos)
            v.setOnClickPendingIntent(tfId[q], boton(c, demo, A_TF, tfs[q], q + 1));
        }
        v.setOnClickPendingIntent(R.id.w_mas, boton(c, demo, A_MAS, null, 4));
        // la lista desplegable: filas con su % · USDT · pesos; tocar una abre la app en esa moneda (Ganancia)
        Intent sv = new Intent(c, WidgetFilas.class).putExtra("demo", demo);
        sv.setData(android.net.Uri.parse(sv.toUri(Intent.URI_INTENT_SCHEME)));
        v.setRemoteAdapter(R.id.w_filas, sv);
        v.setPendingIntentTemplate(R.id.w_filas, PendingIntent.getActivity(c, 400 + (demo ? 1 : 0),
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        v.setViewVisibility(R.id.w_filas, View.GONE);
        v.setOnClickPendingIntent(R.id.w_titulo, PendingIntent.getActivity(c, 200 + (demo ? 1 : 0), new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        String js = p.getString(k(demo, "json"), "");
        if (js.isEmpty()) {
            v.setImageViewBitmap(R.id.w_sirena_btc, sirena(null));
            v.setImageViewBitmap(R.id.w_sirena_mer, sirena(null));
            v.setTextViewText(R.id.w_txt_btc, "BTC"); v.setTextViewText(R.id.w_txt_mer, c.getString(R.string.w_mercado));
            v.setTextViewText(R.id.w_contador, c.getString(R.string.w_abre));
            v.setTextViewText(R.id.w_total, ""); v.setTextViewText(R.id.w_mas, "");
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
            v.setTextViewText(R.id.w_txt_btc, "BTC · " + palabra(c, eb) + (b.isNull("cambio") ? "" : " " + pct(b.getDouble("cambio"))));
            v.setTextViewText(R.id.w_txt_mer, c.getString(R.string.w_mercado) + " · " + palabra(c, em) + (m.isNull("cambio") ? "" : " " + pct(m.getDouble("cambio"))));
            JSONObject g = d.getJSONObject("ganando");
            int n = g.getInt("n");
            v.setTextViewText(R.id.w_contador, c.getString(R.string.w_ganando, n, g.getInt("de")));
            if (n == 0) {
                v.setTextViewText(R.id.w_total, c.getString(R.string.w_ninguna)); v.setTextViewText(R.id.w_mas, "");
                return v;
            }
            Double pesos = g.isNull("pesos") ? null : g.getDouble("pesos");
            v.setTextViewText(R.id.w_total, (g.isNull("pct") ? "" : pct(g.getDouble("pct")) + " · ") + dinero(g.getDouble("usdt"), pesos, simbolo));
            boolean mas = p.getBoolean(k(demo, "mas"), false);
            v.setViewVisibility(R.id.w_filas, mas ? View.VISIBLE : View.GONE);
            v.setTextViewText(R.id.w_mas, mas ? c.getString(R.string.w_menos) + " ▴" : c.getString(R.string.w_mas, n) + " ▾");
        } catch (Exception e) {
            v.setTextViewText(R.id.w_contador, c.getString(R.string.w_sin));
        }
        return v;
    }

    /** La sirena: base oscura y cúpula con brillo, del color de la tendencia (verde sube, rojo baja, azul lateral, gris sin dato). Sin sombra. */
    static Bitmap pastilla(String texto, boolean on, boolean demo) {
        int w = 150, h = 84;
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(on ? 0xE6FFFFFF : 0x33FFFFFF);
        cv.drawRoundRect(new android.graphics.RectF(0, 0, w, h), 30, 30, p);
        p.setColor(on ? (demo ? 0xFF0A3FB5 : 0xFF8A2B0F) : 0xFFFFFFFF);
        p.setTextSize(38); p.setFakeBoldText(true); p.setTextAlign(Paint.Align.CENTER);
        cv.drawText(texto, w / 2f, h / 2f + 13, p);
        return bm;
    }

    static Bitmap sirena(String estado) {
        int s = 220;
        int col = "alcista".equals(estado) ? 0xFF2ECC71 : "bajista".equals(estado) ? 0xFFE5392F : "lateral".equals(estado) ? 0xFF2F80ED : 0xFF9AA3AF;
        int claro = mezcla(col, 0xFFFFFFFF, 0.55f), oscuro = mezcla(col, 0xFF000000, 0.35f);
        Bitmap bm = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // rayos de luz a los lados (suaves)
        p.setColor(col); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(8); p.setAlpha("lateral".equals(estado) || estado == null ? 90 : 170);
        for (int q = 0; q < 3; q++) {
            double a2 = Math.toRadians(205 + q * 65);
            float cx = s / 2f, cy = s * 0.55f;
            cv.drawLine((float) (cx + Math.cos(a2) * s * 0.44), (float) (cy + Math.sin(a2) * s * 0.44), (float) (cx + Math.cos(a2) * s * 0.52), (float) (cy + Math.sin(a2) * s * 0.52), p);
        }
        p.setAlpha(255); p.setStyle(Paint.Style.FILL);
        // cúpula: medio círculo con degradado radial (luz arriba a la izquierda)
        float cx = s / 2f, baseY = s * 0.70f, r = s * 0.40f;
        p.setShader(new RadialGradient(cx - r * 0.35f, baseY - r * 0.75f, r * 1.5f, new int[]{claro, col, oscuro}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        Path cup = new Path();
        cup.moveTo(cx - r, baseY);
        cup.arcTo(new RectF(cx - r, baseY - r, cx + r, baseY + r), 180, 180);
        cup.close();
        cv.drawPath(cup, p);
        p.setShader(null);
        // brillo
        p.setColor(0x66FFFFFF);
        cv.drawOval(new RectF(cx - r * 0.62f, baseY - r * 0.86f, cx - r * 0.12f, baseY - r * 0.46f), p);
        // base metálica
        p.setShader(new LinearGradient(0, baseY, 0, baseY + s * 0.16f, 0xFF59606B, 0xFF272B31, Shader.TileMode.CLAMP));
        cv.drawRoundRect(new RectF(cx - r * 1.2f, baseY, cx + r * 1.2f, baseY + s * 0.17f), 14, 14, p);
        p.setShader(null);
        return bm;
    }

    static int mezcla(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t), g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t), bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }
}
