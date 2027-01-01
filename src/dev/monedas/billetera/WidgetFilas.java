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
        return new Fabrica(getApplicationContext(), i.getIntExtra("demo", 0));
    }

    static class Fabrica implements RemoteViewsFactory {
        final Context c; final int cart;
        JSONArray filas = new JSONArray(); String simbolo = null; int resto = 0;
        Fabrica(Context c, int cart) { this.c = c; this.cart = cart; }

        @Override public void onCreate() {}
        @Override public void onDestroy() {}

        @Override
        public void onDataSetChanged() {
            try {
                JSONObject d = new JSONObject(Widgets.pref(c).getString(Widgets.k(cart, "json"), ""));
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
            try {
                if (i >= filas.length()) {   // «+N»: las que no caben en la lista
                    v.setTextViewText(R.id.lf_moneda, "+" + resto); v.setTextViewText(R.id.lf_detalle, "");
                    v.setViewVisibility(R.id.lf_barra, android.view.View.GONE);
                    return v;
                }
                JSONObject f = filas.getJSONObject(i);
                int n = f.optInt("compras", 1);
                v.setTextViewText(R.id.lf_moneda, f.getString("moneda") + (f.optBoolean("pausa") ? " ⏸" : "") + (n > 1 ? "  ×" + n : ""));
                v.setTextViewText(R.id.lf_detalle, Widgets.pct(f.getDouble("pct")) + " · " + Widgets.dinero(f.getDouble("usdt"), f.isNull("pesos") ? null : f.getDouble("pesos"), simbolo));
                boolean conMeta = !f.isNull("meta") && f.optDouble("meta", 0) > 0;
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                Widgets.barra(conMeta ? f.optDouble("meta_pct", 0) : f.getDouble("pct"), conMeta ? f.getDouble("meta") : 0, conMeta, cart, 2).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bo);   // como datos PNG y no como Bitmap: el escritorio mezcla los Bitmap de la lista con los del widget
                v.setImageViewIcon(R.id.lf_barra, android.graphics.drawable.Icon.createWithData(bo.toByteArray(), 0, bo.size()));
                v.setOnClickFillInIntent(R.id.lf_raiz, new Intent().putExtra("ir_gan", f.getString("moneda")).putExtra("cartera", Widgets.nom(cart)));
            } catch (Exception e) { /* una fila mala no tumba la lista */ }
            return v;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean hasStableIds() { return false; }
    }
}
