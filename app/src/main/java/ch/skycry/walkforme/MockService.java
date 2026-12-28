package ch.skycry.walkforme;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Envoie la position fictive à Android une fois par seconde, même écran éteint. */
public final class MockService extends Service {
    static final String HOLD = "hold", GO = "go", RESUME = "reprise";
    private static final String CHANNEL = "position";
    private static final int NOTIF = 1;
    private static final long PERIOD = 1000;

    /** Service en cours, ou null. Uniquement touché depuis le fil principal. */
    static MockService running;
    /** Plan déposé par l'écran avant le démarrage (trop gros pour un Intent). */
    static String pending;
    static Runnable onChange;
    static String lastError;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String> providers = new ArrayList<>();
    private LocationManager lm;
    private PowerManager.WakeLock wake;
    /** Plan en cours : {legs:[{pts:[[lat,lng]…], speeds:[…]|absent}…], back:bool, home:[lat,lng]}. */
    private JSONObject plan;
    private int leg, legSeq;
    private boolean back;
    private double[] home;
    private Walker walker;
    private double lat, lng;
    private float bearing;
    private double kmh = 5;
    private boolean paused, walking, arrived;
    private long lastTick;
    private int ticks;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("etat", MODE_PRIVATE); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        lm = getSystemService(LocationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Position fictive", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String action = i == null ? null : i.getAction();
        if (GO.equals(action) && pending != null) {
            kmh = i.getDoubleExtra("kmh", 5);
            paused = arrived = false;
            routePrefs().edit().putString("plan", pending).apply();
            load(pending, 0, 0);
            pending = null;
        } else if (HOLD.equals(action)) {
            lat = i.getDoubleExtra("lat", 0);
            lng = i.getDoubleExtra("lng", 0);
            walking = arrived = back = false;
            walker = null;
            if (i.hasExtra("homeLat")) home = new double[]{i.getDoubleExtra("homeLat", 0), i.getDoubleExtra("homeLng", 0)};
        } else {
            // App fermée par Android ou mise à jour : on reprend exactement où on en était.
            if (running == this) return START_STICKY;
            restore();
        }
        running = this;
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            else startForeground(NOTIF, notification());
            if (providers.isEmpty()) openProviders();
        } catch (RuntimeException e) {
            finish(e instanceof SecurityException ? "reglage" : "demarrage");
            return START_NOT_STICKY;
        }
        if (wake == null) {
            wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "walkforme:marche");
            wake.acquire();
        }
        lastError = null;
        lastTick = SystemClock.elapsedRealtime();
        ticks = 0;
        handler.removeCallbacks(tick);
        tick.run();
        return START_STICKY;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            double dt = (now - lastTick) / 1000.0;
            lastTick = now;
            if (walking && !paused) {
                walker.drive(dt, kmh / 3.6);
                readWalker();
                if (walker.finished()) {
                    ticks = 0;
                    if (!nextLeg()) {
                        walking = false;
                        arrived = true;
                        if (back) { finish(null); return; } // de retour à la vraie position
                    }
                }
            }
            try {
                publish();
            } catch (RuntimeException e) {
                finish("reglage");
                return;
            }
            if (ticks++ % 5 == 0) {
                save(true);
                refreshNotification();
            }
            changed();
            handler.postDelayed(this, PERIOD);
        }
    };

    private void readWalker() {
        double[] p = walker.position();
        lat = p[0];
        lng = p[1];
        bearing = (float) p[2];
    }

    private void openProviders() {
        for (String name : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused"}) {
            if (name.equals("fused") && Build.VERSION.SDK_INT < 31) continue;
            try {
                try { lm.removeTestProvider(name); } catch (IllegalArgumentException ignored) { }
                lm.addTestProvider(name, false, false, false, false, true, true, true, 1, 1);
                lm.setTestProviderEnabled(name, true);
                providers.add(name);
            } catch (SecurityException e) {
                throw e;
            } catch (RuntimeException e) {
                if (name.equals(LocationManager.GPS_PROVIDER)) throw e; // les autres sont un bonus
            }
        }
    }

    private void publish() {
        boolean moving = walking && !paused;
        for (String name : providers) {
            Location l = new Location(name);
            l.setLatitude(lat);
            l.setLongitude(lng);
            l.setAccuracy(4f);
            l.setSpeed(moving ? (float) walker.speed() : 0f);
            if (moving) l.setBearing(bearing);
            l.setTime(System.currentTimeMillis());
            l.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
            lm.setTestProviderLocation(name, l);
        }
    }

    /** Trajet au format [[lat, lng], …]. */
    String route() {
        if (walker == null) return "[]";
        double[][] p = walker.points();
        StringBuilder s = new StringBuilder("[");
        for (int i = 0; i < p[0].length; i++) s.append(i == 0 ? "[" : ",[").append(p[0][i]).append(',').append(p[1][i]).append(']');
        return s.append(']').toString();
    }

    void setPaused(boolean p) { paused = p; save(true); refreshNotification(); changed(); }
    /** Nombre d'étapes qui servent à rejoindre le lieu choisi (le reste est la marche demandée). */
    private int approach() {
        JSONArray legs = plan == null ? null : plan.optJSONArray("legs");
        if (legs == null) return 0;
        int lastCar = -1; // plans enregistrés avant la version 0.5 : déduit de la dernière étape en voiture
        for (int i = 0; i < legs.length(); i++) if (legs.optJSONObject(i).has("speeds")) lastCar = i;
        return plan.optInt("approach", lastCar + 1);
    }

    private boolean canSkip() { return walking && (back || leg < approach()); }

    /** Trajet instantané : saute la route et arrive tout de suite, à l'aller comme au retour. */
    void skip() {
        if (!canSkip()) return;
        if (back) { finish(null); return; }
        paused = false;
        if (!load(plan.toString(), approach(), 0)) {
            // Rien à marcher ensuite : on se pose au bout de la dernière étape.
            load(plan.toString(), plan.optJSONArray("legs").length() - 1, Double.MAX_VALUE);
            walking = false;
            arrived = true;
        }
        lastTick = SystemClock.elapsedRealtime();
        ticks = 0;
        handler.removeCallbacks(tick);
        tick.run();
    }

    void setSpeed(double v) { kmh = v; save(true); changed(); }

    void finish(String error) {
        lastError = error;
        home = null;
        walking = false;
        handler.removeCallbacks(tick);
        cleanProviders(lm);
        providers.clear();
        save(false);
        if (running == this) running = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        changed();
    }

    static void cleanProviders(LocationManager lm) {
        for (String name : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused"}) {
            try { lm.removeTestProvider(name); } catch (RuntimeException ignored) { }
        }
    }

    /** Écrit l'état tout de suite, avant une mise à jour qui va fermer l'app. */
    static void flush() { if (running != null) running.save(true); }

    private SharedPreferences routePrefs() { return getSharedPreferences("trajet", MODE_PRIVATE); }

    /** Charge l'étape n du plan ; renvoie false si le plan est illisible ou terminé. */
    private boolean load(String json, int n, double done) {
        try {
            plan = new JSONObject(json);
            back = plan.optBoolean("back");
            JSONArray h = plan.optJSONArray("home");
            if (h != null) home = new double[]{h.getDouble(0), h.getDouble(1)};
            JSONArray legs = plan.getJSONArray("legs");
            if (n >= legs.length()) return false;
            JSONObject l = legs.getJSONObject(n);
            JSONArray pts = l.getJSONArray("pts"), sp = l.optJSONArray("speeds");
            double[] la = new double[pts.length()], lo = new double[la.length], v = sp == null ? null : new double[la.length - 1];
            for (int i = 0; i < la.length; i++) {
                la[i] = pts.getJSONArray(i).getDouble(0);
                lo[i] = pts.getJSONArray(i).getDouble(1);
                if (v != null && i > 0) v[i - 1] = Math.max(2, Math.min(37, sp.getDouble(i - 1)));
            }
            walker = new Walker(la, lo, v);
            walker.advance(done);
            leg = n;
            legSeq++;
            walking = true;
            readWalker();
            return true;
        } catch (JSONException | IllegalArgumentException e) {
            return false;
        }
    }

    private boolean nextLeg() { return load(plan.toString(), leg + 1, 0); }

    private void restore() {
        SharedPreferences p = prefs(this);
        lat = Double.parseDouble(p.getString("lat", "0"));
        lng = Double.parseDouble(p.getString("lng", "0"));
        kmh = Double.parseDouble(p.getString("kmh", "5"));
        String[] h = p.getString("maison", "").split(",");
        if (h.length == 2) home = new double[]{Double.parseDouble(h[0]), Double.parseDouble(h[1])};
        arrived = p.getBoolean("arrive", false);
        paused = p.getBoolean("pause", false);
        walking = false;
        if (!p.getBoolean("marche", false)) return;
        if (!load(routePrefs().getString("plan", "{}"), p.getInt("etape", 0), Double.parseDouble(p.getString("fait", "0"))))
            walker = null; // plan illisible : on reste sur la dernière position
    }

    private void save(boolean active) {
        prefs(this).edit().putBoolean("actif", active)
                .putBoolean("marche", walking).putBoolean("pause", paused).putBoolean("arrive", arrived)
                .putInt("etape", leg).putString("maison", home == null ? "" : home[0] + "," + home[1])
                .putString("kmh", Double.toString(kmh)).putString("fait", Double.toString(walker == null ? 0 : walker.done()))
                .putString("lat", Double.toString(lat)).putString("lng", Double.toString(lng)).commit();
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        if (wake != null && wake.isHeld()) wake.release();
        if (running == this) running = null;
        changed();
    }

    private static void changed() { if (onChange != null) onChange.run(); }

    void describe(JSONObject o) throws JSONException {
        o.put("mode", walking ? "walk" : HOLD).put("lat", lat).put("lng", lng).put("kmh", kmh)
                .put("paused", paused && walking).put("arrived", arrived);
        o.put("back", back && walking).put("leg", legSeq).put("skip", canSkip());
        if (home != null) o.put("home", new JSONArray().put(home[0]).put(home[1]));
        if (walker != null) o.put("done", walker.done()).put("total", walker.total()).put("car", walker.car())
                .put("eta", walker.remaining(kmh / 3.6));
    }

    private String text() {
        if (walking) {
            String left = String.format(Locale.FRENCH, "encore %.1f km", (walker.total() - walker.done()) / 1000);
            return (paused ? "En pause, " : back ? "Retour vers ta position, " : walker.car() ? "En route, " : "En marche, ") + left;
        }
        return arrived ? "Arrivé, tu restes sur place" : "Tu restes sur le point choisi";
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        // Passe par l'écran : c'est lui qui calcule la route du retour.
        PendingIntent stop = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class).setAction(MainActivity.STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_marche)
                .setColor(getColor(R.color.jaune))
                .setContentTitle("Position fictive active")
                .setContentText(text())
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "Arrêter", stop).build())
                .build();
    }

    private void refreshNotification() { getSystemService(NotificationManager.class).notify(NOTIF, notification()); }
}
