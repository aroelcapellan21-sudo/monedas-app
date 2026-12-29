package dev.monedas.billetera;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** G5: el DESPLEGABLE del widget. Se abre flotando encima de la pantalla de inicio con las monedas que van ganando
 *  (moneda, % · USDT · pesos, como la pestaña «Ganancia»). Se cierra tocando afuera o la ✕. Solo muestra lo último que pidió el widget. */
public class WidgetLista extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean demo = getIntent().getBooleanExtra("demo", false);
        setFinishOnTouchOutside(true);
        Window w = getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        float d = getResources().getDisplayMetrics().density;
        int tinta = demo ? 0xFFFFFFFF : 0xFF2B2100;
        GradientDrawable fondo = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                demo ? new int[]{0xFF7B4CD8, 0xFF46228F} : new int[]{0xFFF6D97A, 0xFFC9971C});
        fondo.setCornerRadius(22 * d);
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.setBackground(fondo);
        int pad = (int) (16 * d);
        caja.setPadding(pad, pad, pad, pad);

        LinearLayout cab = new LinearLayout(this);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        TextView tit = texto(demo ? "Monedas · DEMO" : "Monedas · REAL", 16, tinta, true);
        cab.addView(tit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView x = texto("✕", 20, tinta, true);
        x.setPadding((int) (12 * d), 0, 0, 0);
        x.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        cab.addView(x);
        caja.addView(cab);

        LinearLayout lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        try {
            JSONObject dj = new JSONObject(Widgets.pref(this).getString(Widgets.k(demo, "json"), ""));
            String simbolo = dj.isNull("simbolo") ? null : dj.optString("simbolo", null);
            JSONObject g = dj.getJSONObject("ganando");
            caja.addView(texto(getString(R.string.w_ganando, g.getInt("n"), g.getInt("de")), 14, tinta, true));
            if (!g.isNull("pct") && g.getInt("n") > 0)
                caja.addView(texto(Widgets.pct(g.getDouble("pct")) + " · " + Widgets.dinero(g.getDouble("usdt"), g.isNull("pesos") ? null : g.getDouble("pesos"), simbolo), 13, tinta, false));
            JSONArray l = g.getJSONArray("lista");
            for (int q = 0; q < l.length(); q++) {
                JSONObject f = l.getJSONObject(q);
                LinearLayout fila = new LinearLayout(this);
                fila.setOrientation(LinearLayout.VERTICAL);
                fila.setPadding(0, (int) (8 * d), 0, (int) (4 * d));
                int n = f.optInt("compras", 1);
                fila.addView(texto(f.getString("moneda") + (n > 1 ? "  ×" + n : ""), 15, tinta, true));
                fila.addView(texto(Widgets.pct(f.getDouble("pct")) + " · " + Widgets.dinero(f.getDouble("usdt"), f.isNull("pesos") ? null : f.getDouble("pesos"), simbolo), 13, tinta, false));
                lista.addView(fila);
            }
            if (g.optInt("mas") > 0) lista.addView(texto("+" + g.getInt("mas"), 13, tinta, true));
            if (g.getInt("n") == 0) lista.addView(texto(getString(R.string.w_ninguna), 13, tinta, false));
        } catch (Exception e) {
            lista.addView(texto(getString(R.string.w_sin), 13, tinta, false));
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(lista);
        caja.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(caja);
        DisplayMetrics m = getResources().getDisplayMetrics();
        w.setLayout((int) (m.widthPixels * 0.88f), (int) (m.heightPixels * 0.6f));
        w.setGravity(Gravity.CENTER);
    }

    TextView texto(String s, int sp, int color, boolean negrita) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (negrita) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
}
