package dev.monedas.billetera;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * APK paso 4: con la app cerrada, cada minuto pregunta a la Dell si hay avisos nuevos (los mismos de Telegram) y los muestra
 * como notificación. Suena con el sonido elegido; si «sonar aunque esté en silencio» está prendido, suena por el canal de alarma.
 * Android exige una notificación fija («Monedas · avisos activos») para poder revisar cada minuto.
 */
public class Avisos extends Service {
    static final String CANAL_FIJO = "fija", CANAL_AVISOS = "avisos", CANAL_BANDEJA = "bandeja";
    static final int AZUL = 0xFF0A3FB5;
    static final java.util.regex.Pattern MONEDA = java.util.regex.Pattern.compile("[0-9][0-9.,]*\\s+([A-Z0-9]{2,12})\\b"),
            COMPRA = java.util.regex.Pattern.compile("#(\\d+)");
    static final int ID_FIJA = 1;
    static final long CADA = 60_000;
    static final long CADA_WIDGETS = 30_000;   // 1.18: los widgets se refrescan cada 30 s, aparte de la vuelta de avisos (que sigue cada minuto)
    Handler h;
    HandlerThread hilo;
    int siguiente = 100;

    static SharedPreferences pref(Context c) { return c.getSharedPreferences("avisos", MODE_PRIVATE); }

    /** Prende o apaga el servicio según lo guardado (lo llama la página y el arranque del teléfono). */
    static void aplicar(Context c) {
        SharedPreferences p = pref(c);
        Intent i = new Intent(c, Avisos.class);
        if (p.getBoolean("encendidos", true) && p.getString("disp", "").length() > 10) {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } else {
            c.stopService(i);
        }
    }

    static void canales(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel fija = new NotificationChannel(CANAL_FIJO, "Avisos activos (fija)", NotificationManager.IMPORTANCE_MIN);
        fija.setShowBadge(false);
        nm.createNotificationChannel(fija);
        NotificationChannel av = new NotificationChannel(CANAL_AVISOS, "Avisos de Monedas", NotificationManager.IMPORTANCE_HIGH);
        av.setSound(null, null);          // el sonido lo pone la app (para poder sonar aunque esté en silencio)
        av.enableVibration(true);
        av.setVibrationPattern(new long[]{0, 250, 150, 250});
        nm.createNotificationChannel(av);
        // 54: después de la tira de arriba, el aviso queda en la bandeja por este canal (sin volver a sonar ni a salir arriba)
        NotificationChannel bandeja = new NotificationChannel(CANAL_BANDEJA, "Avisos de Monedas (bandeja)", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(bandeja);
    }

    PendingIntent abrirApp() { return abrirApp(null, null, 0); }

    /** 54: abre la app; con moneda (y compra), la página va a esa compra en la Billetera. */
    PendingIntent abrirApp(String moneda, String compra, int pedido) { return abrirApp(moneda, compra, pedido, null); }

    /** 1-ene-2027: cada aviso sabe de qué cartera es («💰 REAL:», «🧪 DEMO:», «🤖 DEMO B:»): al tocarlo la página abre la moneda en ESA cartera. */
    static String carteraDe(String texto) {
        if (texto == null) return null;
        String t = texto.trim();
        if (t.startsWith("💰")) return "real";
        if (t.startsWith("🤖")) return "demo_b";
        if (t.startsWith("🧪")) return "demo";
        return null;
    }

    PendingIntent abrirApp(String moneda, String compra, int pedido, String cartera) {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (moneda != null) { i.putExtra("ir_moneda", moneda); if (compra != null) i.putExtra("ir_compra", compra); if (cartera != null) i.putExtra("ir_cartera", cartera); }
        return PendingIntent.getActivity(this, pedido, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        canales(this);
        Notification fija = new Notification.Builder(this, CANAL_FIJO)
                .setSmallIcon(R.drawable.ic_noti)
                .setContentTitle("Monedas · avisos activos")
                .setContentText("Revisando tu Billetera cada minuto. Toca para abrir.")
                .setContentIntent(abrirApp())
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID_FIJA, fija, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(ID_FIJA, fija);
        hilo = new HandlerThread("avisos");
        hilo.start();
        h = new Handler(hilo.getLooper());
        h.post(this::revisar);
        h.postDelayed(this::widgets, CADA_WIDGETS);
    }

    @Override public int onStartCommand(Intent i, int f, int id) { return START_STICKY; }
    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onDestroy() {
        if (h != null) h.removeCallbacksAndMessages(null);
        if (hilo != null) hilo.quitSafely();
        super.onDestroy();
    }

    void widgets() {
        Widgets.siToca(this);
        if (h != null) h.postDelayed(this::widgets, CADA_WIDGETS);
    }

    void revisar() {
        Widgets.siToca(this);   // G5: también aquí (si ya pasaron 30 s); el ritmo normal lo lleva widgets()
        try {
            SharedPreferences p = pref(this);
            JSONObject pide = new JSONObject().put("disp", p.getString("disp", ""));
            if (p.contains("desde")) pide.put("desde", p.getInt("desde", 0));
            JSONObject r = post(MainActivity.DIRECCION + "api/disp/avisos", pide.toString());
            if (r != null) {
                JSONArray lista = r.optJSONArray("avisos");
                String sonidoFinal = null; int volFinal = 0; boolean urgFinal = false;
                for (int k = 0; lista != null && k < lista.length(); k++) {
                    JSONObject a = lista.getJSONObject(k);
                    boolean urg = a.optBoolean("urgente");
                    String tipo = a.optString("tipo", "");
                    if (p.getBoolean("porTipo", false) && !tipo.isEmpty() && !p.getBoolean("on_" + tipo, true)) continue;   // v1.7: ese tipo de aviso está apagado
                    mostrar(a.optString("texto"), urg, tipo);
                    String s = sonidoDe(p, tipo, urg);
                    int vt = p.getBoolean("porTipo", false) && !tipo.isEmpty() ? volumenDe(p, tipo) : 100;   // v1.7: su barrita y el modo reunión
                    // el del Vigía (urgente) manda siempre; entre iguales, el de más volumen (revisión: antes uno normal más fuerte le ganaba al Vigía)
                    if (vt > 0 && (sonidoFinal == null || (urg && !urgFinal) || (urg == urgFinal && vt > volFinal))) { sonidoFinal = s; volFinal = vt; urgFinal |= urg; }   // un solo sonido por vuelta; el del Vigía manda
                }
                if (sonidoFinal != null && volFinal > 0) sonar(this, sonidoFinal, volFinal);   // un solo sonido aunque lleguen varios (v1.7: con el volumen de ese tipo)
                p.edit().putInt("desde", r.optInt("ultimo", p.getInt("desde", 0))).apply();
            }
        } catch (Exception e) { /* sin internet o la Dell apagada: se vuelve a probar en un minuto */ }
        h.postDelayed(this::revisar, CADA);
    }

    /** v1.10 (tiras verdes): en vez de «HECHO» va la actividad en mayúscula (COMPRA, VENTA…); sin nombre conocido queda solo el ✅, como antes. */
    static String actividad(String texto, String tipo) {
        if ("compra".equals(tipo)) return "COMPRA";
        if ("venta".equals(tipo) || "venta5".equals(tipo)) return "VENTA";
        if ("meta_compra".equals(tipo)) return "META DE COMPRA";
        if ("meta_venta".equals(tipo)) return "META DE VENTA";
        if (texto.contains("Sacaste $")) return "SACAR GANANCIA";
        if (texto.contains("Importé de tu historial")) return "IMPORTACIÓN";
        return null;
    }

    void mostrar(String texto, boolean urgente, String tipo) {
        String[] partes = texto.split("\n", 2);
        String act = actividad(texto, tipo);
        String titulo = partes[0].replace("✅ HECHO · ", act != null ? "✅ " + act + " · " : "✅ ").replace("⏳ ESPERANDO · ", "⏳ ").replace("⚠️ ATENCIÓN · ", "⚠️ ");
        if (titulo.length() > 70) titulo = titulo.substring(0, 67) + "…";
        final int id = siguiente++;
        NotificationManager nm = getSystemService(NotificationManager.class);
        try {   // 54: moderna — color de la app, hora, la moneda arriba, agrupadas por moneda y un botón «Ver la compra #N» / «Ver la moneda»
            java.util.regex.Matcher mm = MONEDA.matcher(texto), mc = COMPRA.matcher(texto);
            String moneda = mm.find() ? mm.group(1) : null, compra = (moneda != null && mc.find()) ? mc.group(1) : null;
            final String cartera = carteraDe(texto);
            SharedPreferences p = pref(this);
            final Notification.Builder b = new Notification.Builder(this, CANAL_AVISOS)
                    .setSmallIcon(R.drawable.ic_noti)
                    .setColor(AZUL)
                    .setContentTitle(titulo)
                    .setContentText(partes.length > 1 ? partes[1] : texto)
                    .setStyle(new Notification.BigTextStyle().bigText(texto))
                    .setCategory(urgente ? Notification.CATEGORY_ALARM : Notification.CATEGORY_MESSAGE)
                    .setShowWhen(true).setWhen(System.currentTimeMillis())
                    .setContentIntent(abrirApp(moneda, compra, id, cartera))
                    .setAutoCancel(true);
            if (moneda != null) {
                b.setSubText(moneda).setGroup("moneda_" + moneda);
                String et = compra != null ? p.getString("t_compra", "Ver la compra") + " #" + compra : p.getString("t_moneda", "Ver la moneda");
                b.addAction(new Notification.Action.Builder(null, et, abrirApp(moneda, compra, id + 500000, cartera)).build());
            }
            nm.notify(id, b.build());
            // 1) la tira de arriba sale corta; 2) después el aviso queda en la bandeja (canal silencioso: no sale arriba ni suena otra vez)
            long tira = Math.max(300, p.getInt("tira_ms", 300));
            h.postDelayed(() -> {
                try { b.setChannelId(CANAL_BANDEJA).setOnlyAlertOnce(true); nm.cancel(id); nm.notify(id, b.build()); } catch (Exception e) { }
            }, tira);
        } catch (Exception e) {   // si algo falla, como antes
            nm.notify(id, new Notification.Builder(this, CANAL_AVISOS).setSmallIcon(R.drawable.ic_noti).setContentTitle(titulo)
                    .setContentText(partes.length > 1 ? partes[1] : texto).setStyle(new Notification.BigTextStyle().bigText(texto))
                    .setContentIntent(abrirApp()).setAutoCancel(true).build());
        }
    }

    /** v1.7 (punto 2): cada tipo de aviso con su propio sonido. Sin elegir nada, el de siempre (uno para todo y otro para el Vigía). */
    static final java.util.Map<String, String> SONIDO_DE = new java.util.HashMap<>();
    static {
        String[][] d = {{"compra", "burbuja"}, {"venta", "caja"}, {"venta5", "moneda"}, {"meta_compra", "gota"}, {"meta_venta", "triunfo"}, {"meta_aviso", "campana"},
                        {"subida", "trino"}, {"bajita", "silbido"}, {"vigia", "alarma"}, {"arreglar", "sirena"}, {"resumen", "cristal"}, {"otro", "campana"}};
        for (String[] x : d) SONIDO_DE.put(x[0], x[1]);
    }
    /** v1.7 · modo reunión: «bajito» = 30 % y «silencio» = nada, salvo los avisos marcados «📌 Siempre» (el Vigía lo trae marcado). */
    static String modoActual(SharedPreferences p) {
        String m = p.getString("modo", "normal");
        long hasta = p.getLong("modo_hasta", 0);
        if (!"normal".equals(m) && hasta > 0 && System.currentTimeMillis() > hasta) { p.edit().putString("modo", "normal").putLong("modo_hasta", 0).apply(); return "normal"; }
        return m;
    }
    static int volumenDe(SharedPreferences p, String tipo) {
        if (p.getBoolean("fijo_" + tipo, "vigia".equals(tipo))) return p.getInt("vol_" + tipo, 100);   // «📌 Siempre»: suena con SU volumen, aunque haya reunión o el general esté bajo (revisión 2)
        int v = Math.round(p.getInt("vol_" + tipo, 100) * Math.max(0, Math.min(100, p.getInt("vol_general", 100))) / 100f);   // la barra general (la misma de la página) baja o sube todo lo demás
        String m = modoActual(p);
        if ("silencio".equals(m)) return 0;
        if ("bajito".equals(m)) return Math.round(v * 0.3f);
        return v;
    }
    static String sonidoDe(SharedPreferences p, String tipo, boolean urgente) {
        if (!p.getBoolean("porTipo", false) || tipo == null || tipo.isEmpty())
            return urgente ? p.getString("sonidoVigia", "alarma") : p.getString("sonido", "campana");
        String def = SONIDO_DE.containsKey(tipo) ? SONIDO_DE.get(tipo) : "campana";
        return p.getString("son_" + tipo, def);
    }

    /** Suena el sonido elegido. Si «sonar aunque esté en silencio» está prendido, por el canal de alarma (Android lo deja sonar en silencio). */
    static void sonar(Context c, String nombre) { sonar(c, nombre, 100); }
    /** v1.7: con volumen (0-100) para cada tipo de aviso. */
    static void sonar(Context c, String nombre, int vol) {
        android.net.Uri fuente;
        final boolean tel = nombre != null && nombre.startsWith("tel:");
        final String plan_b = tel ? (SONIDO_DE.containsKey(nombre.substring(4)) ? SONIDO_DE.get(nombre.substring(4)) : "campana") : null;
        if (tel) {   // v1.8: tono del teléfono elegido para ese aviso; si no se puede leer, suena el de siempre de ese aviso (revisión 3)
            String u = pref(c).getString("uri_" + nombre.substring(4), null);
            if (u == null) { sonar(c, plan_b, vol); return; }
            fuente = android.net.Uri.parse(u);
        } else {
            int id = c.getResources().getIdentifier(nombre, "raw", c.getPackageName());
            if (id == 0) return;
            fuente = android.net.Uri.parse("android.resource://" + c.getPackageName() + "/" + id);
        }
        boolean silencio = pref(c).getBoolean("silencio", true);
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(silencio ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            mp.setDataSource(c, fuente);
            float v = Math.max(0, Math.min(100, vol)) / 100f; mp.setVolume(v, v);
            mp.setOnCompletionListener(MediaPlayer::release);
            mp.prepare();
            mp.start();
        } catch (Exception e) { if (tel) sonar(c, plan_b, vol); }   // el tono del teléfono no se pudo leer (permiso o borrado): suena el de siempre
    }

    static JSONObject post(String url, String cuerpo) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15000); con.setReadTimeout(20000);
        con.setRequestMethod("POST"); con.setDoOutput(true);
        con.setRequestProperty("Content-Type", "application/json");
        try (OutputStream o = con.getOutputStream()) { o.write(cuerpo.getBytes(StandardCharsets.UTF_8)); }
        if (con.getResponseCode() != 200) return null;
        try (InputStream in = con.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[4096]; int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return new JSONObject(b.toString("UTF-8"));
        }
    }
}
