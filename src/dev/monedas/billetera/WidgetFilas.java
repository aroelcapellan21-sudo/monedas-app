package dev.monedas.billetera;

import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import org.json.JSONArray;
import org.json.JSONObject;

/** G5: la lista desplegable DENTRO del widget (las monedas que van ganando, como la pestaña «Ganancia»). Tocar una fila abre la app en esa moneda. */
public class WidgetFilas extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent i) {
        return new Fabrica(getApplicationContext(), i.getBooleanExtra("demo", false));
    }

    static class Fabrica implements RemoteViewsFactory {
        final Context c; final boolean demo;
        JSONArray filas = new JSONArray(); String simbolo = null; int mas = 0; double maxPct = 1;
        Fabrica(Context c, boolean demo) { this.c = c; this.demo = demo; }

        @Override public void onCreate() {}
        @Override public void onDestroy() {}

        @Override
        public void onDataSetChanged() {
            try {
                JSONObject d = new JSONObject(Widgets.pref(c).getString(Widgets.k(demo, "json"), ""));
                simbolo = d.isNull("simbolo") ? null : d.optString("simbolo", null);
                JSONObject g = d.getJSONObject("ganando");
                filas = g.getJSONArray("lista");
                mas = g.optInt("mas");
                maxPct = 0.01;
                for (int q = 0; q < filas.length(); q++) maxPct = Math.max(maxPct, filas.getJSONObject(q).optDouble("pct", 0));
            } catch (Exception e) { filas = new JSONArray(); mas = 0; }
        }

        @Override public int getCount() { return filas.length() + (mas > 0 ? 1 : 0); }

        @Override
        public RemoteViews getViewAt(int i) {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_fila);
            v.setTextColor(R.id.f_moneda, 0xFFFFFFFF); v.setTextColor(R.id.f_detalle, 0xFF8CF5B0);   // nombre en blanco, ganancia en verde claro (se lee sobre el azul y el rojo)
            try {
                if (i >= filas.length()) { v.setTextViewText(R.id.f_moneda, "+" + mas); v.setTextViewText(R.id.f_detalle, ""); v.setViewVisibility(R.id.f_barra, android.view.View.GONE); return v; }
                JSONObject f = filas.getJSONObject(i);
                int n = f.optInt("compras", 1);
                v.setTextViewText(R.id.f_moneda, f.getString("moneda") + (n > 1 ? "  ×" + n : ""));
                v.setTextViewText(R.id.f_detalle, Widgets.pct(f.getDouble("pct")) + " · " + Widgets.dinero(f.getDouble("usdt"), f.isNull("pesos") ? null : f.getDouble("pesos"), simbolo));
                v.setProgressBar(R.id.f_barra, 100, (int) Math.max(3, Math.min(100, f.getDouble("pct") / (maxPct * 1.25) * 100)), false);   // la que más gana ocupa el 80 %; las demás en proporción
                v.setOnClickFillInIntent(R.id.f_raiz, new Intent().putExtra("ir_gan", f.getString("moneda")).putExtra("cartera", demo ? "demo" : "real"));
            } catch (Exception e) { /* una fila mala no tumba la lista */ }
            return v;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean hasStableIds() { return false; }
    }
}
