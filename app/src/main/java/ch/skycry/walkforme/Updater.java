package ch.skycry.walkforme;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Mises à jour, comme dans AI Clip This : la release GitHub « dev-build » contient version.json et l'APK.
 * Vit en dehors de l'écran : fermer la fenêtre de progression n'arrête pas le téléchargement.
 * Les champs ne sont touchés que depuis le fil principal.
 */
final class Updater {
    private static final String API = "https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases/tags/dev-build";
    private static Updater instance;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    Runnable onChange;

    private boolean checking, running, done, announce;
    private String result, reason, message, error, url, sha;
    private int build;
    private long size;
    private double progress;

    static Updater get(Context c) {
        if (instance == null) instance = new Updater(c.getApplicationContext());
        return instance;
    }

    private Updater(Context c) {
        app = c;
        // Au démarrage : ménage, puis vérification discrète après quelques secondes.
        io.execute(() -> clean(BuildConfig.VERSION_CODE + 1));
        main.postDelayed(() -> check(true), 3000);
    }

    static File dir(Context c) {
        File d = new File(c.getCacheDir(), "maj");
        d.mkdirs();
        return d;
    }

    void check(boolean quiet) {
        if (checking || running) return;
        checking = true;
        if (!quiet) { result = null; changed(); }
        io.execute(() -> {
            String res, why = null, u = null, h = null;
            int b = 0;
            long s = 0;
            try {
                JSONObject release = json(API);
                if (release == null) throw new Unavailable("Impossible de joindre la page des mises à jour (dépôt privé ou pas encore de version publiée).");
                JSONObject version = null, apk = null;
                JSONArray assets = release.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (a.getString("name").equals("version.json")) version = json(a.getString("browser_download_url"));
                    if (a.getString("name").equals(BuildConfig.UPDATE_FILE)) apk = a;
                }
                if (version == null) throw new Unavailable("Aucune version publiée pour l’instant.");
                b = version.getInt("build");
                if (b <= BuildConfig.VERSION_CODE) {
                    res = "uptodate";
                } else {
                    // Le fichier doit être entièrement en ligne et correspondre à l'annonce.
                    JSONObject f = version.getJSONObject("files").optJSONObject(BuildConfig.UPDATE_FILE);
                    if (f == null || apk == null || apk.getLong("size") != f.getLong("size"))
                        throw new Unavailable("Une nouvelle version est en cours de publication. Réessaie dans quelques minutes.");
                    u = apk.getString("browser_download_url");
                    h = f.getString("sha256");
                    s = f.getLong("size");
                    res = "available";
                }
            } catch (Unavailable e) {
                res = "unavailable";
                why = e.getMessage();
            } catch (IOException e) {
                res = "unavailable";
                why = "Pas de connexion internet.";
            } catch (JSONException e) {
                res = "unavailable";
                why = "Vérification impossible : la réponse de GitHub est illisible.";
            }
            final String fr = res, fw = why, fu = u, fh = h;
            final int fb = b;
            final long fs = s;
            main.post(() -> {
                checking = false;
                if (!quiet || fr.equals("available")) { result = fr; reason = fw; }
                if (fr.equals("available")) {
                    build = fb;
                    url = fu;
                    sha = fh;
                    size = fs;
                    if (quiet) announce = true;
                }
                changed();
            });
        });
    }

    void later() { announce = false; changed(); }

    /** Télécharge (ou réutilise le fichier déjà là), vérifie, puis ouvre l'installation d'Android. */
    void install() {
        if (running || url == null) return;
        announce = done = false;
        running = true;
        error = null;
        report(0, "Recherche d’un fichier déjà téléchargé…");
        final int b = build;
        final String u = url, h = sha;
        final long s = size;
        io.execute(() -> {
            String problem = null;
            File apk = new File(dir(app), "v" + b + ".apk");
            try {
                clean(b);
                if (!(apk.exists() && apk.length() == s && hash(apk).equals(h))) {
                    download(u, apk, s);
                    post(0.92, "Vérification du fichier…");
                    if (!hash(apk).equals(h)) {
                        apk.delete();
                        problem = "Le fichier téléchargé ne correspond pas à la version annoncée. Réessaie dans quelques minutes.";
                    }
                }
            } catch (IOException e) {
                problem = "Le téléchargement a été interrompu. Vérifie ta connexion internet.";
            }
            final String p = problem;
            main.post(() -> {
                running = false;
                error = p;
                if (p == null) open(apk);
                changed();
            });
        });
    }

    private void open(File apk) {
        report(1, "Ouverture de l’installation…");
        MockService.flush();
        Uri uri = Uri.parse("content://" + app.getPackageName() + ".maj/" + apk.getName());
        try {
            app.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
            done = true;
        } catch (ActivityNotFoundException | SecurityException e) {
            error = "Android n’a pas ouvert l’installation. Autorise Walk for Me à installer des applis inconnues, puis réessaie.";
        }
    }

    private void download(String from, File to, long expected) throws IOException {
        HttpURLConnection c = connect(from);
        try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[65536];
            long got = 0;
            int shown = -1;
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                got += n;
                int pc = (int) Math.min(100, got * 100 / Math.max(1, expected));
                if (pc != shown) { shown = pc; post(pc * 0.009, "Téléchargement : " + pc + " %"); }
            }
        } finally {
            c.disconnect();
        }
    }

    private void clean(int keep) {
        File[] files = dir(app).listFiles();
        if (files != null) for (File f : files) if (!f.getName().equals("v" + keep + ".apk")) f.delete();
    }

    private static HttpURLConnection connect(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "Walk-for-Me");
        return c;
    }

    /** Contenu de la page, ou null si elle répond par une erreur. */
    static String text(String url) throws IOException {
        HttpURLConnection c = connect(url);
        try {
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                return out.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    private static JSONObject json(String url) throws IOException, JSONException {
        String t = text(url);
        return t == null ? null : new JSONObject(t);
    }

    private static String hash(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) d.update(buf, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte b : d.digest()) s.append(String.format("%02x", b));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    void io(Runnable r) { io.execute(r); }
    private void post(double p, String m) { main.post(() -> report(p, m)); }
    private void report(double p, String m) { progress = p; message = m; changed(); }
    private void changed() { if (onChange != null) onChange.run(); }

    JSONObject describe() throws JSONException {
        return new JSONObject().put("version", BuildConfig.VERSION_NAME).put("commit", BuildConfig.COMMIT)
                .put("checking", checking).put("result", result).put("reason", reason).put("next", "0." + build)
                .put("announce", announce).put("running", running).put("done", done)
                .put("progress", progress).put("message", message).put("error", error);
    }

    private static final class Unavailable extends Exception { Unavailable(String m) { super(m); } }
}
