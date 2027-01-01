package dev.monedas.billetera;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

/**
 * Monedas (APK, paso 3): abre la Billetera de la Dell a pantalla completa, desde la dirección fija (Tailscale Funnel).
 * La página es la misma de siempre; la app solo agrega la huella (MonedasApp) y el botón «atrás» del teléfono.
 * Nada de datos ni llaves vive aquí: todo está en la Dell. En el teléfono solo queda la clave cerrada con la huella (si se activa).
 * La página empieza DEBAJO de la barra del teléfono (hora, señal, batería) y termina ENCIMA de la barra de abajo: nada se tapa.
 */
public class MainActivity extends Activity {
    static final String DIRECCION = "https://ariel-latitude-e6410.tail177c94.ts.net/";
    static final String HOST = "ariel-latitude-e6410.tail177c94.ts.net";
    static final int AZUL = Color.parseColor("#0a3fb5");
    WebView web;
    View barraArriba, barraAbajo;
    Huella huella;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) tonoTipo = b.getString("tonoTipo");   // revisión 3
        huella = new Huella(this);
        registrarAtras();   // v1.9: el «atrás» del teléfono en todas las versiones de Android (10 a 16)
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // la página recuerda el teléfono y las pistas (localStorage)
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);   // los sonidos de los avisos
        s.setUserAgentString(s.getUserAgentString() + " MonedasApp/2");
        web.addJavascriptInterface(new Puente(), "MonedasApp");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;               // la Billetera se queda dentro de la app
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { }   // lo demás, en el navegador
                return true;
            }
        });
        // arriba una franja azul del alto de la barra del teléfono; abajo una blanca del alto de la barra de gestos (o del teclado)
        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(Color.WHITE);
        barraArriba = new View(this); barraArriba.setBackgroundColor(AZUL);
        barraAbajo = new View(this); barraAbajo.setBackgroundColor(Color.WHITE);
        raiz.addView(barraArriba, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0));
        raiz.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        raiz.addView(barraAbajo, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0));
        raiz.setOnApplyWindowInsetsListener((v, ins) -> {
            int arriba, abajo;
            if (Build.VERSION.SDK_INT >= 30) {
                arriba = ins.getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
                abajo = Math.max(ins.getInsets(WindowInsets.Type.navigationBars()).bottom, ins.getInsets(WindowInsets.Type.ime()).bottom);
            } else {
                arriba = ins.getSystemWindowInsetTop();
                abajo = ins.getSystemWindowInsetBottom();
            }
            barraArriba.getLayoutParams().height = arriba;
            barraAbajo.getLayoutParams().height = abajo;
            barraArriba.requestLayout(); barraAbajo.requestLayout();
            return ins;
        });
        setContentView(raiz);
        Window w = getWindow();
        w.setStatusBarColor(AZUL);
        w.setNavigationBarColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= 30) {   // íconos de arriba en blanco (sobre el azul) y los de abajo oscuros (sobre el blanco)
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) c.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        }
        if (b != null) web.restoreState(b); else web.loadUrl(DIRECCION);
        irDesdeAviso(getIntent());
    }

    /** 54: el botón de la notificación «Ver la compra #N»: la página va a esa compra (si aún no se entró, lo hace al entrar). */
    void irDesdeAviso(Intent i) {
        if (i != null && i.getStringExtra("ir_gan") != null) {   // G5: tocar una moneda del widget → la lista «Ganancia» con esa moneda
            String m = i.getStringExtra("ir_gan").replaceAll("[^A-Z0-9]", ""), c = "demo_b".equals(i.getStringExtra("cartera")) ? "demo_b" : ("demo".equals(i.getStringExtra("cartera")) ? "demo" : "real");
            final String js = "(window.monedasIrGanSeguro ? (window.monedasIrGanSeguro('" + m + "', '" + c + "'), 1) : 0)";   // 31-dic: todos los widgets piden seguridad (huella o clave) antes de mostrar nada
            i.removeExtra("ir_gan");
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                int vueltas = 0;
                public void run() { web.evaluateJavascript(js, v -> { if (!"1".equals(v) && ++vueltas < 20) new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this, 700); }); }
            }, 400);
            return;
        }
        if (i == null || i.getStringExtra("ir_moneda") == null) return;
        String m = i.getStringExtra("ir_moneda").replaceAll("[^A-Z0-9]", ""), c = i.getStringExtra("ir_compra");
        c = c == null ? "null" : c.replaceAll("[^0-9]", "");
        if (c.isEmpty()) c = "null";
        String car = i.getStringExtra("ir_cartera");   // 1-ene-2027: la cartera del aviso (real, demo o demo_b); sin ella, como siempre
        car = ("real".equals(car) || "demo".equals(car) || "demo_b".equals(car)) ? "'" + car + "'" : "null";
        final String js = "(window.monedasIrA ? (window.monedasIrA('" + m + "', " + c + ", " + car + "), 1) : 0)";
        i.removeExtra("ir_moneda"); i.removeExtra("ir_cartera");
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            int vueltas = 0;
            public void run() {   // espera a que la página esté cargada
                web.evaluateJavascript(js, v -> { if (!"1".equals(v) && ++vueltas < 20) new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this, 700); });
            }
        }, 400);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        irDesdeAviso(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Actualizar.revisar(this, false);   // paso 5: ¿hay versión nueva en GitHub? (como mucho cada 6 horas)
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if (tonoTipo != null) b.putString("tonoTipo", tonoTipo);   // revisión 3: si Android cierra la app con la lista de tonos abierta
        web.saveState(b);
    }

    /** El «atrás» del teléfono hace lo mismo que «← Volver» de la página; si ya no hay a dónde volver, la app va al fondo. */
    void atras() {
        web.evaluateJavascript("(window.monedasAtras && window.monedasAtras()) ? 1 : 0", valor -> {
            if (!"1".equals(valor)) moveTaskToBack(true);
        });
    }

    /** Android 10, 11 y 12: el «atrás» llega aquí (del 13 en adelante llega a registrarAtras, por enableOnBackInvokedCallback). */
    @Override
    public void onBackPressed() { atras(); }

    /** v1.9: Android 13 en adelante (en Android 16 es la ÚNICA forma: sin esto el gesto mandaba la app al fondo sin preguntarle a la página). */
    void registrarAtras() {
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::atras);
        }
    }

    /** v1.8: «🎵 Elegir del teléfono»: abre la lista de tonos del teléfono para ese tipo de aviso; el elegido se guarda (uri_<tipo>). */
    static final int TONO = 8;
    String tonoTipo = null;
    void elegirTono(String tipo) {
        tonoTipo = tipo;
        Intent i = new Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER);
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE, android.media.RingtoneManager.TYPE_NOTIFICATION | android.media.RingtoneManager.TYPE_ALARM | android.media.RingtoneManager.TYPE_RINGTONE);
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false);
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false);
        String u = Avisos.pref(this).getString("uri_" + tipo, null);
        if (u != null) i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(u));
        try { startActivityForResult(i, TONO); } catch (Exception e) { js("window.monedasTonoElegido && window.monedasTonoElegido(" + comillas(tipo) + ", null)"); }
    }
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != TONO || tonoTipo == null) return;
        String tipo = tonoTipo; tonoTipo = null;
        Uri u = (res == RESULT_OK && data != null) ? data.getParcelableExtra(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI) : null;
        String titulo = null;
        if (u != null) {
            try { titulo = android.media.RingtoneManager.getRingtone(this, u).getTitle(this); } catch (Exception e) { titulo = null; }
            if (titulo == null || titulo.isEmpty()) titulo = "Tono del teléfono";   // revisión 3: algunos tonos de MIUI no traen nombre
            Avisos.pref(this).edit().putString("uri_" + tipo, u.toString()).putString("tit_" + tipo, titulo).putString("son_" + tipo, "tel:" + tipo).putBoolean("porTipo", true).apply();
        }
        js("window.monedasTonoElegido && window.monedasTonoElegido(" + comillas(tipo) + ", " + comillas(titulo) + ")");
    }

    /** Android 13+: el permiso de notificaciones se pide una vez (sin él, los avisos no se ven). */
    void pedirPermiso() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    void js(String codigo) {
        runOnUiThread(() -> web.evaluateJavascript(codigo, null));
    }

    static String comillas(String t) {
        if (t == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (char c : t.toCharArray()) {
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 32 || c == 0x2028 || c == 0x2029) sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.append('"').toString();
    }

    /** Lo que la página puede pedirle a la app (window.MonedasApp). */
    class Puente {
        @JavascriptInterface public boolean huellaDisponible() { return huella.disponible(); }
        @JavascriptInterface public boolean tieneHuella() { return huella.guardada(); }
        /** Guarda la clave cerrada con la huella. Responde llamando window.monedasHuellaGuardada(true/false). */
        @JavascriptInterface public void guardarHuella(String clave) {
            runOnUiThread(() -> huella.guardar(clave, ok -> js("window.monedasHuellaGuardada && window.monedasHuellaGuardada(" + ok + ")")));
        }
        /** Pide la huella y devuelve la clave a window.monedasHuella(clave) (null si se canceló). */
        @JavascriptInterface public void pedirHuella() {
            runOnUiThread(() -> huella.leer(clave -> js("window.monedasHuella && window.monedasHuella(" + comillas(clave) + ")")));
        }
        @JavascriptInterface public void quitarHuella() { huella.borrar(); }
        @JavascriptInterface public String version() { return String.valueOf(Actualizar.miVersion(MainActivity.this)); }
        @JavascriptInterface public void buscarActualizacion() { runOnUiThread(() -> Actualizar.revisar(MainActivity.this, true)); }
        /** Paso 4: la página manda {disp, encendidos, sonido, sonidoVigia, silencio}; se guarda y se prende/apaga el servicio. */
        @JavascriptInterface public void configurarAvisos(String json) {
            try {
                org.json.JSONObject j = new org.json.JSONObject(json);
                android.content.SharedPreferences.Editor e = Avisos.pref(MainActivity.this).edit();
                if (j.has("disp")) e.putString("disp", j.getString("disp"));
                if (j.has("encendidos")) e.putBoolean("encendidos", j.getBoolean("encendidos"));
                if (j.has("sonido")) e.putString("sonido", j.getString("sonido"));
                if (j.has("sonidoVigia")) e.putString("sonidoVigia", j.getString("sonidoVigia"));
                if (j.has("silencio")) e.putBoolean("silencio", j.getBoolean("silencio"));
                if (j.has("t_compra")) e.putString("t_compra", j.getString("t_compra"));   // 54: textos de los botones, en el idioma de la página
                if (j.has("t_moneda")) e.putString("t_moneda", j.getString("t_moneda"));
                if (j.has("tira_ms")) e.putInt("tira_ms", j.getInt("tira_ms"));
                if (j.has("porTipo")) e.putBoolean("porTipo", j.getBoolean("porTipo"));   // v1.7: un sonido y un interruptor por cada tipo de aviso
                java.util.Iterator<String> ks = j.keys();
                while (ks.hasNext()) { String k = ks.next(); if (k.startsWith("son_")) e.putString(k, j.getString(k)); else if (k.startsWith("on_")) e.putBoolean(k, j.getBoolean(k)); else if (k.startsWith("vol_")) e.putInt(k, j.getInt(k)); else if (k.startsWith("fijo_")) e.putBoolean(k, j.getBoolean(k)); }
                if (j.has("modo")) e.putString("modo", j.getString("modo"));               // v1.7: modo reunión
                if (j.has("vol_general")) e.putInt("vol_general", j.getInt("vol_general"));   // v1.7: volumen general, el mismo de la página
                if (j.has("modo_hasta")) e.putLong("modo_hasta", j.getLong("modo_hasta"));
                e.apply();
                runOnUiThread(() -> { pedirPermiso(); Avisos.aplicar(MainActivity.this); });
            } catch (Exception ex) { }
        }
        @JavascriptInterface public String avisos() {
            android.content.SharedPreferences p = Avisos.pref(MainActivity.this);
            try {
                org.json.JSONObject o = new org.json.JSONObject().put("encendidos", p.getBoolean("encendidos", true)).put("sonido", p.getString("sonido", "campana"))
                        .put("sonidoVigia", p.getString("sonidoVigia", "alarma")).put("silencio", p.getBoolean("silencio", true))
                        .put("tipos", true).put("porTipo", p.getBoolean("porTipo", false));   // v1.7: esta APK sabe de sonidos por tipo
                org.json.JSONObject son = new org.json.JSONObject(), on = new org.json.JSONObject(), vol = new org.json.JSONObject(), fijo = new org.json.JSONObject();
                for (java.util.Map.Entry<String, String> x : Avisos.SONIDO_DE.entrySet()) { son.put(x.getKey(), p.getString("son_" + x.getKey(), x.getValue())); on.put(x.getKey(), p.getBoolean("on_" + x.getKey(), true)); vol.put(x.getKey(), p.getInt("vol_" + x.getKey(), 100)); fijo.put(x.getKey(), p.getBoolean("fijo_" + x.getKey(), "vigia".equals(x.getKey()))); }
                return o.put("son", son).put("on", on).put("vol", vol).put("fijo", fijo).put("modo", Avisos.modoActual(p)).put("modo_hasta", p.getLong("modo_hasta", 0)).put("vol_general", p.getInt("vol_general", 100)).toString();
            } catch (Exception e) { return "{}"; }
        }
        @JavascriptInterface public void probarSonido(String nombre) { Avisos.sonar(MainActivity.this, nombre); }
        @JavascriptInterface public void probarSonidoVol(String nombre, int vol) { Avisos.sonar(MainActivity.this, nombre, vol); }   // v1.7
        /** v1.8: los sonidos que trae esta APK (los de siempre y los nuevos «k_…» grabados, CC0 de Kenney). */
        @JavascriptInterface public String sonidos() {
            org.json.JSONArray a = new org.json.JSONArray();
            for (java.lang.reflect.Field f : R.raw.class.getFields()) a.put(f.getName());
            return a.toString();
        }
        @JavascriptInterface public void elegirTono(String tipo) { runOnUiThread(() -> MainActivity.this.elegirTono(tipo)); }   // v1.8
        @JavascriptInterface public String tonoDe(String tipo) { return Avisos.pref(MainActivity.this).getString("tit_" + tipo, ""); }
        /** Punto 38: manda el archivo de la app por el menú de compartir del teléfono (Telegram, WhatsApp, Instagram…). */
        @JavascriptInterface public void compartirApk() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("application/vnd.android.package-archive");
                i.putExtra(Intent.EXTRA_STREAM, Uri.parse("content://" + ApkProveedor.AUTORIDAD + "/Monedas.apk"));
                i.putExtra(Intent.EXTRA_TEXT, "Monedas: la app de la Billetera");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i, "Enviar la app"));
            });
        }
        /** Punto 38: manda un texto (el enlace) por el menú de compartir. */
        @JavascriptInterface public void compartirTexto(String texto) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND); i.setType("text/plain"); i.putExtra(Intent.EXTRA_TEXT, texto);
                startActivity(Intent.createChooser(i, "Compartir el enlace"));
            });
        }
        /** Punto 38: copia un texto al portapapeles. */
        @JavascriptInterface public void copiar(String texto) {
            runOnUiThread(() -> ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("Monedas", texto)));
        }
    }
}
