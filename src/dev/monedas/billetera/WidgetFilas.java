package dev.monedas.billetera;

import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import org.json.JSONArray;
import org.json.JSONObject;

/** 1.25: la lista de monedas en ganancia que se DESLIZA con el dedo cuando no caben en el widget. Nombre y % en texto, barra con su regla como imagen pequeña (la misma de las filas fijas, tamaño más chico). Tocar una fila abre la app en esa moneda. */
public class WidgetFilas extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent i) {
        return new Fabrica(getApplicationContext(), i.getBooleanExtra("demo", false));
    }

    static class Fabrica implements RemoteViewsFactory {
        final Context c; final boolean demo;
        JSONArray filas = new JSONArray(); String simbolo = null; int resto = 0;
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
                resto = g.optInt("mas");
            } catch (Exception e) { filas = new JSONArray(); resto = 0; }
        }

        @Override public int getCount() { return filas.length() + (resto > 0 ? 1 : 0); }

        @Override
        public RemoteViews getViewAt(int i) {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_fila);
            v.setImageViewBitmap(R.id.lf_pad, android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888));   // relleno: el escritorio mezcla la 1.ª imagen de la lista con la del widget
            try {
                if (i >= filas.length()) {   // «+N»: las que no caben en la lista
                    v.setTextViewText(R.id.lf_moneda, "+" + resto); v.setTextViewText(R.id.lf_detalle, "");
                    v.setViewVisibility(R.id.lf_barra, android.view.View.GONE);
                    return v;
                }
                JSONObject f = filas.getJSONObject(i);
                int n = f.optInt("compras", 1);
                v.setTextViewText(R.id.lf_moneda, f.getString("moneda") + (n > 1 ? "  ×" + n : ""));
                v.setTextViewText(R.id.lf_detalle, Widgets.pct(f.getDouble("pct")) + " · " + Widgets.dinero(f.getDouble("usdt"), f.isNull("pesos") ? null : f.getDouble("pesos"), simbolo));
                boolean conMeta = !f.isNull("meta") && f.optDouble("meta", 0) > 0;
                v.setImageViewBitmap(R.id.lf_barra, Widgets.barra(conMeta ? f.optDouble("meta_pct", 0) : f.getDouble("pct"), conMeta ? f.getDouble("meta") : 0, conMeta, demo, 2));
                v.setOnClickFillInIntent(R.id.lf_raiz, new Intent().putExtra("ir_gan", f.getString("moneda")).putExtra("cartera", demo ? "demo" : "real"));
            } catch (Exception e) { /* una fila mala no tumba la lista */ }
            return v;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean hasStableIds() { return false; }
    }
}
