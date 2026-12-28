package ch.skycry.walkforme;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AppOpsManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.IOException;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    static final String STOP = "ch.skycry.walkforme.ARRET";
    private WebView web;
    private boolean loaded, visible, dead, resume, askStop;
    private int top, bottom;
    private final Runnable push = this::push, pushUpdate = this::pushUpdate;

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setTextZoom(100);
        // OpenStreetMap demande que chaque application s'identifie.
        s.setUserAgentString(s.getUserAgentString() + " WalkForMe/1.0 (ch.skycry.walkforme)");
        web.addJavascriptInterface(new Bridge(), "Natif");
        web.setWebViewClient(new Client());
        setContentView(web);
        edgeToEdge();
        askStop = b == null && STOP.equals(getIntent().getAction());
        MockService.onChange = push;
        Updater.get(this).onChange = pushUpdate;
        if (MockService.running == null) {
            if (MockService.prefs(this).getBoolean("actif", false)) resume = true;
            // Une session coupée brutalement peut laisser traîner une fausse source GPS.
            else MockService.cleanProviders(getSystemService(LocationManager.class));
        }
        web.loadUrl("https://" + HOST + "/index.html");
    }

    @SuppressWarnings("deprecation")
    private void edgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        else web.setSystemUiVisibility(web.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | ((getResources().getConfiguration().uiMode & 0x30) == 0x20 ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR));
        web.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = i.top;
                bottom = i.bottom;
            } else {
                top = in.getSystemWindowInsetTop();
                bottom = in.getStableInsetBottom();
            }
            pushInsets();
            return in;
        });
    }

    @Override protected void onResume() { super.onResume(); visible = true;
        if (dead) { recreate(); return; }
        if (resume) resumePosition();
        push();
        pushUpdate();
    }

    /** Après une mise à jour ou une fermeture forcée : la position fictive repart d'où elle en était. */
    private void resumePosition() {
        resume = false;
        if (MockService.running != null) return;
        if (has(Manifest.permission.ACCESS_FINE_LOCATION) && isMockApp()) {
            start(new Intent(MockService.RESUME));
        } else {
            MockService.prefs(this).edit().putBoolean("actif", false).apply();
            MockService.lastError = "coupe";
        }
    }
    @Override protected void onNewIntent(Intent i) { if (STOP.equals(i.getAction())) askStop = true; }
    @Override protected void onPause() { super.onPause(); visible = false; }

    @Override protected void onDestroy() {
        if (MockService.onChange == push) MockService.onChange = null;
        if (Updater.get(this).onChange == pushUpdate) Updater.get(this).onChange = null;
        web.destroy();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        // Refus définitif : Android n'affiche plus la demande, seuls les réglages permettent de revenir en arrière.
        if (code == 1 && !has(Manifest.permission.ACCESS_FINE_LOCATION)
                && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
        push();
    }

    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    @SuppressWarnings("deprecation")
    private boolean isMockApp() {
        try {
            return getSystemService(AppOpsManager.class).checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION,
                    Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    private void push() {
        if (!loaded || !visible) return;
        try {
            JSONObject o = new JSONObject()
                    .put("loc", has(Manifest.permission.ACCESS_FINE_LOCATION))
                    .put("dev", Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1)
                    .put("mock", isMockApp())
                    .put("notif", getSystemService(android.app.NotificationManager.class).areNotificationsEnabled())
                    .put("error", MockService.lastError)
                    .put("active", MockService.running != null);
            if (MockService.running != null) MockService.running.describe(o);
            js("app.state(" + o + ")");
            if (askStop) { askStop = false; js("app.leave()"); }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void pushUpdate() {
        if (!loaded || !visible) return;
        try { js("app.update(" + Updater.get(this).describe() + ")"); } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    @SuppressWarnings("deprecation")
    private void barIcons(boolean darkTheme) {
        if (Build.VERSION.SDK_INT >= 30) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(darkTheme ? 0 : light, light);
        } else {
            int v = web.getSystemUiVisibility(), f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            web.setSystemUiVisibility(darkTheme ? v & ~f : v | f);
        }
    }

    private void pushInsets() {
        float d = getResources().getDisplayMetrics().density;
        if (loaded) js(String.format(Locale.ROOT, "app.insets(%.1f,%.1f)", top / d, bottom / d));
    }

    private void js(String code) { web.evaluateJavascript(code, null); }

    private void start(Intent i) { startForegroundService(i.setClass(this, MockService.class)); }

    @SuppressLint("MissingPermission")
    private Location lastReal() {
        LocationManager lm = getSystemService(LocationManager.class);
        Location best = null;
        for (String p : lm.getProviders(true)) {
            Location l = lm.getLastKnownLocation(p);
            if (l != null && !l.isFromMockProvider() && (best == null || l.getTime() > best.getTime())) best = l;
        }
        return best;
    }

    private void replyReal(Location l) {
        if (loaded) js(l == null ? "app.real(null)" : String.format(Locale.ROOT, "app.real([%.7f,%.7f])", l.getLatitude(), l.getLongitude()));
    }

    /** Essaie chaque source l'une après l'autre, puis la dernière position connue. */
    @SuppressLint("MissingPermission")
    private void findReal(int n) {
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) { replyReal(null); return; }
        Location last = lastReal();
        if (last != null && System.currentTimeMillis() - last.getTime() < 120_000) { replyReal(last); return; }
        String[] sources = {"fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER};
        LocationManager lm = getSystemService(LocationManager.class);
        while (n < sources.length && !lm.getProviders(true).contains(sources[n])) n++;
        if (n == sources.length || Build.VERSION.SDK_INT < 30) { replyReal(last); return; }
        int next = n + 1;
        android.os.CancellationSignal stop = new android.os.CancellationSignal();
        boolean[] answered = {false};
        java.util.function.Consumer<Location> done = l -> {
            if (answered[0]) return;
            answered[0] = true;
            if (l != null && !l.isFromMockProvider()) replyReal(l); else findReal(next);
        };
        web.postDelayed(() -> { if (!answered[0]) { stop.cancel(); done.accept(null); } }, 8000);
        lm.getCurrentLocation(sources[n], stop, getMainExecutor(), done);
    }

    private void sendReal(Location l) {
        if (l != null && loaded) js(String.format(Locale.ROOT, "app.here(%.7f,%.7f)", l.getLatitude(), l.getLongitude()));
        else if (loaded) js("app.here(null)");
    }

    /** Appelé depuis la page ; tout repasse sur le fil principal. */
    private final class Bridge {
        @JavascriptInterface public void ready() {
            runOnUiThread(() -> { loaded = true; pushInsets(); push(); pushUpdate(); });
        }

        @JavascriptInterface public void hold(double lat, double lng) {
            runOnUiThread(() -> start(new Intent(MockService.HOLD).putExtra("lat", lat).putExtra("lng", lng)));
        }

        @JavascriptInterface public void holdFrom(double lat, double lng, double homeLat, double homeLng) {
            runOnUiThread(() -> start(new Intent(MockService.HOLD).putExtra("lat", lat).putExtra("lng", lng)
                    .putExtra("homeLat", homeLat).putExtra("homeLng", homeLng)));
        }

        /** Lance un plan de déplacement (voir MockService.plan). */
        @JavascriptInterface public void go(String plan, double kmh) {
            runOnUiThread(() -> {
                MockService.pending = plan;
                start(new Intent(MockService.GO).putExtra("kmh", kmh));
            });
        }

        /** Vraie position, la plus fraîche possible ; répond par app.real(). */
        @JavascriptInterface public void real() { runOnUiThread(() -> findReal(0)); }

        /** Redessine le trajet en cours quand l'écran a été rouvert. */
        @JavascriptInterface public void route() {
            runOnUiThread(() -> { if (MockService.running != null) js("app.route(" + MockService.running.route() + ")"); });
        }

        @JavascriptInterface public void pause(boolean p) {
            runOnUiThread(() -> { if (MockService.running != null) MockService.running.setPaused(p); });
        }

        @JavascriptInterface public void speed(double kmh) {
            runOnUiThread(() -> { if (MockService.running != null) MockService.running.setSpeed(kmh); });
        }

        @JavascriptInterface public void skip() {
            runOnUiThread(() -> { if (MockService.running != null) MockService.running.skip(); });
        }

        @JavascriptInterface public void stop() {
            runOnUiThread(() -> { if (MockService.running != null) MockService.running.finish(null); });
        }

        @JavascriptInterface public void checkUpdate() { runOnUiThread(() -> Updater.get(MainActivity.this).check(false)); }
        @JavascriptInterface public void installUpdate() { runOnUiThread(() -> Updater.get(MainActivity.this).install()); }
        @JavascriptInterface public void updateLater() { runOnUiThread(() -> Updater.get(MainActivity.this).later()); }
        @JavascriptInterface public void bars(boolean dark) { runOnUiThread(() -> barIcons(dark)); }
        @JavascriptInterface public void openVpn() { runOnUiThread(() -> open(new Intent(Settings.ACTION_VPN_SETTINGS))); }

        @JavascriptInterface public void openNotifications() {
            runOnUiThread(() -> open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        }

        /** Pays où l'adresse internet du téléphone est vue, d'après Cloudflare. */
        @JavascriptInterface public void checkIp() {
            Updater.get(MainActivity.this).io(() -> {
                String country = "";
                try {
                    String t = Updater.text("https://www.cloudflare.com/cdn-cgi/trace");
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^loc=([A-Z]{2})$").matcher(t == null ? "" : t);
                    if (m.find()) country = m.group(1);
                } catch (IOException ignored) { }
                String c = country;
                runOnUiThread(() -> { if (loaded) js("app.ip('" + c + "')"); });
            });
        }

        @JavascriptInterface public void seen() { runOnUiThread(() -> MockService.lastError = null); }

        @JavascriptInterface public void askPermission() {
            runOnUiThread(() -> requestPermissions(Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1));
        }

        @JavascriptInterface public void openAbout() { runOnUiThread(() -> open(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))); }

        @JavascriptInterface public void openDeveloper() {
            runOnUiThread(() -> open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)));
        }

        @SuppressLint("MissingPermission")
        @JavascriptInterface public void locate() {
            runOnUiThread(() -> {
                if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) { sendReal(null); return; }
                LocationManager lm = getSystemService(LocationManager.class);
                Location best = lastReal();
                if (best != null || Build.VERSION.SDK_INT < 30) { sendReal(best); return; }
                String p = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : LocationManager.GPS_PROVIDER;
                lm.getCurrentLocation(p, null, getMainExecutor(), MainActivity.this::sendReal);
            });
        }
    }

    /** Sert les fichiers embarqués et bloque toute navigation hors de l'application. */
    private final class Client extends WebViewClient {
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if (!HOST.equals(u.getHost())) return null;
            String path = u.getPath().substring(1);
            String type = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "text/javascript"
                    : path.endsWith(".css") ? "text/css" : "font/woff2";
            try {
                return new WebResourceResponse(type, type.startsWith("text") ? "utf-8" : null, getAssets().open(path));
            } catch (IOException e) {
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, null);
            }
        }

        /** Android peut fermer l'affichage pour récupérer de la mémoire : la position, elle, doit continuer. */
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            loaded = false;
            dead = true;
            if (visible) recreate();
            return true;
        }

        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (HOST.equals(r.getUrl().getHost())) return false;
            if (r.hasGesture()) open(new Intent(Intent.ACTION_VIEW, r.getUrl()));
            return true;
        }
    }
}
