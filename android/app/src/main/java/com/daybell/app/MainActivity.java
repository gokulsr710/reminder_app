package com.daybell.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private WebView web;
    private FrameLayout root;
    private static final int REQ_SAVE = 42, REQ_BACKUP = 43, REQ_RESTORE = 44, REQ_STATEMENT = 45, REQ_IMAGE = 46;
    private byte[] pendingFile;
    private String pendingName;
    private String pendingShare; // text shared to Dayco before the page was ready


    private static String sharedText(Intent i) {
        if (i == null) return null;
        CharSequence t;
        if (Intent.ACTION_SEND.equals(i.getAction())) t = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        else if (Intent.ACTION_PROCESS_TEXT.equals(i.getAction())) t = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        else return null;
        if (t == null) return null;
        String s = t.toString();
        return s.length() > 2000 ? s.substring(0, 2000) : s;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String t = sharedText(intent);
        if (t != null && web != null) web.evaluateJavascript("window.daybellSharedText && window.daybellSharedText(" + JSONObject.quote(t) + ")", null);
    }

    /** Colours the system bars and the page background for the chosen theme. */
    private void applyBars() {
        boolean dark = Store.isDark(this);
        int bg = dark ? 0xFF121212 : 0xFFF2F2F1;
        int bar = dark ? 0xFF1E1E1E : 0xFFFFFFFF;
        root.setBackgroundColor(bg);
        web.setBackgroundColor(bg);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bar);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(dark ? 0 : light, light);
            }
        } else {
            int flags = getWindow().getDecorView().getSystemUiVisibility();
            int light = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(dark ? flags & ~light : flags | light);
        }
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        applyBars();
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        AlarmService.ensureChannels(this);
        pendingShare = sharedText(getIntent());

        root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        applyBars();
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "DaybellNative");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("app.daybell.local".equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
        });
        web.loadDataWithBaseURL("https://app.daybell.local/", page(), "text/html", "utf-8", null);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private String page() {
        String body;
        try (InputStream in = getAssets().open("index.html")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            body = out.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            body = "<p>Could not load Dayco.</p>";
        }
        return "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,viewport-fit=cover\">"
                + "<style>body{margin:0;font-size:14px}img{max-width:100%}[hidden]{display:none!important}</style>"
                + "</head><body>" + body + "</body></html>";
    }

    /** Back closes the open note or form first; only then does it leave the app. */
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (web == null) { super.onBackPressed(); return; }
        web.evaluateJavascript("window.daybellBack ? window.daybellBack() : false", handled -> {
            if (!"true".equals(handled)) MainActivity.super.onBackPressed();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        if (web != null) web.evaluateJavascript("window.daybellResume && window.daybellResume()", null);
    }

    private void startExport(String fmt, String name, String json) {
        try {
            JSONObject report = new JSONObject(json);
            boolean pdf = "pdf".equals(fmt);
            pendingFile = pdf ? Exporter.pdf(report) : Exporter.xlsx(report);
            pendingName = name;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(pdf ? "application/pdf" : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                    .putExtra(Intent.EXTRA_TITLE, name);
            startActivityForResult(i, REQ_SAVE);
        } catch (Exception e) {
            pendingFile = null;
            notifyPage(false, "Couldn't create the file: " + e.getMessage());
        }
    }

    private void notifyPage(boolean ok, String msg) {
        if (web == null) return;
        web.evaluateJavascript("window.daybellExported && window.daybellExported(" + ok + "," + JSONObject.quote(msg) + ")", null);
    }

    /** Backup: let the person choose where to save the file (Drive, Downloads, ...). */
    private void startBackup(String name, String json) {
        pendingFile = json.getBytes(StandardCharsets.UTF_8);
        pendingName = name;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, name);
        try { startActivityForResult(i, REQ_BACKUP); } catch (Exception e) { pendingFile = null; backupResult(false, "Couldn't open the file picker"); }
    }

    private void startRestore() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
        try { startActivityForResult(i, REQ_RESTORE); } catch (Exception e) { backupResult(false, "Couldn't open the file picker"); }
    }

    private void backupResult(boolean ok, String msg) {
        if (web == null) return;
        web.evaluateJavascript("window.daybellBackupDone && window.daybellBackupDone(" + ok + "," + JSONObject.quote(msg) + ")", null);
    }

    private void handleBackupResult(int req, int result, Intent data) {
        Uri uri = data != null ? data.getData() : null;
        if (req == REQ_BACKUP) {
            byte[] bytes = pendingFile; pendingFile = null;
            if (result != RESULT_OK || uri == null || bytes == null) { backupResult(false, "Backup cancelled"); return; }
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                out.write(bytes);
                backupResult(true, "Backup saved: " + pendingName);
            } catch (Exception e) { backupResult(false, "Couldn't save the backup"); }
            return;
        }
        if (result != RESULT_OK || uri == null) return;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[16384]; int n; long total = 0;
            while ((n = in.read(b)) > 0) { total += n; if (total > 150L * 1024 * 1024) throw new Exception("too big"); buf.write(b, 0, n); }
            String text = buf.toString(StandardCharsets.UTF_8.name());
            web.evaluateJavascript("window.daybellRestoreData && window.daybellRestoreData(" + JSONObject.quote(text) + ")", null);
        } catch (Exception e) { backupResult(false, "Couldn't read that file"); }
    }

    /** Note pictures: pick an image; the page shrinks it and stores it with saveNoteImage. */
    private void startImage() {
        Intent i = Build.VERSION.SDK_INT >= 33 ? new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
            : new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try { startActivityForResult(i, REQ_IMAGE); }
        catch (Exception e) {
            try { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_IMAGE); }
            catch (Exception e2) { backupResult(false, "Couldn't open the photo picker"); }
        }
    }
    private void deliverImage(Uri uri) {
        if (uri == null || web == null) return;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[16384]; int n; long total = 0;
            while ((n = in.read(b)) > 0) { total += n; if (total > 25L * 1024 * 1024) throw new Exception("too big"); buf.write(b, 0, n); }
            String type = getContentResolver().getType(uri);
            String b64 = android.util.Base64.encodeToString(buf.toByteArray(), android.util.Base64.NO_WRAP);
            web.evaluateJavascript("window.daybellImageFile && window.daybellImageFile(" + JSONObject.quote(type == null ? "image/jpeg" : type) + "," + JSONObject.quote(b64) + ")", null);
        } catch (Exception e) { backupResult(false, "Couldn't read that picture (it may be too large)"); }
    }
    /** Note pictures live as files in the app's private storage (kept across updates, removed only with the app). */
    private java.io.File noteImage(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,40}")) return null;
        java.io.File dir = new java.io.File(getFilesDir(), "note-images");
        if (!dir.exists()) dir.mkdirs();
        return new java.io.File(dir, id + ".jpg");
    }

    /** Statement import: pick a PDF and hand its bytes to the page, which reads it with the built-in pdf.js. */
    private void startStatement() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf");
        try { startActivityForResult(i, REQ_STATEMENT); } catch (Exception e) { backupResult(false, "Couldn't open the file picker"); }
    }

    private void handleStatement(int result, Intent data) {
        Uri uri = data != null ? data.getData() : null;
        if (result != RESULT_OK || uri == null || web == null) return;
        String name = "Statement";
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {}
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[16384]; int n; long total = 0;
            while ((n = in.read(b)) > 0) { total += n; if (total > 15L * 1024 * 1024) throw new Exception("too big"); buf.write(b, 0, n); }
            String b64 = android.util.Base64.encodeToString(buf.toByteArray(), android.util.Base64.NO_WRAP);
            web.evaluateJavascript("window.daybellStatementFile && window.daybellStatementFile(" + JSONObject.quote(name) + "," + JSONObject.quote(b64) + ")", null);
        } catch (Exception e) { backupResult(false, "Couldn't read that file (it may be too large)"); }
    }

    /** Only the bundled PDF reader files can be read this way. */
    private static final java.util.Set<String> ASSETS = new java.util.HashSet<>(java.util.Arrays.asList(
        "pdfjs/pdf.min.js", "pdfjs/pdf.worker.min.js"));
    private byte[] readBundled(String path) {
        if (!ASSETS.contains(path)) return null;
        try (InputStream in = getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toByteArray();
        } catch (Exception e) { return null; }
    }
    private String readPdfAsset(String path) {
        byte[] b = path != null && path.endsWith(".js") ? readBundled(path) : null;
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }



    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_STATEMENT) { handleStatement(result, data); return; }
        if (req == REQ_IMAGE) { if (result == RESULT_OK && data != null) deliverImage(data.getData()); return; }
        if (req == REQ_BACKUP || req == REQ_RESTORE) { handleBackupResult(req, result, data); return; }
        if (req != REQ_SAVE) return;
        byte[] bytes = pendingFile;
        pendingFile = null;
        if (result != RESULT_OK || data == null || data.getData() == null || bytes == null) {
            notifyPage(false, "Export cancelled");
            return;
        }
        Uri uri = data.getData();
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            out.write(bytes);
            notifyPage(true, "Saved " + pendingName);
        } catch (Exception e) {
            notifyPage(false, "Couldn't save the file");
            return;
        }
        // Open the saved file if the phone has an app for it.
        try {
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, getContentResolver().getType(uri))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(view, "Open " + pendingName));
        } catch (Exception ignored) {}
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (web != null) web.evaluateJavascript("window.daybellResume && window.daybellResume()", null);
    }

    private JSONObject permissionStatus() {
        JSONObject o = new JSONObject();
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            o.put("notifications", nm.areNotificationsEnabled());
            AlarmManager am = getSystemService(AlarmManager.class);
            o.put("exactAlarms", Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms());
            o.put("fullScreen", Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent());
            PowerManager pm = getSystemService(PowerManager.class);
            o.put("battery", pm.isIgnoringBatteryOptimizations(getPackageName()));
        } catch (Exception ignored) {}
        return o;
    }

    private void openNextPermission() {
        JSONObject st = permissionStatus();
        Uri pkg = Uri.parse("package:" + getPackageName());
        try {
            if (!st.optBoolean("notifications", true)) {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        && shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
                } else {
                    startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                }
            } else if (!st.optBoolean("exactAlarms", true)) {
                startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg));
            } else if (!st.optBoolean("fullScreen", true)) {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg));
            } else if (!st.optBoolean("battery", true)) {
                // Opens the phone's battery optimisation list; the person picks Dayco and sets it to
                // "Don't optimise" / Unrestricted. This needs no special permission.
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } else {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg));
            }
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg));
        }
    }

    /** Called from the page's JavaScript. */
    private class Bridge {
        @JavascriptInterface public void sync(String json) {
            Store.put(MainActivity.this, "state", json);
            Scheduler.rescheduleAll(MainActivity.this);
        }
        @JavascriptInterface public void setTheme(String theme) {
            try {
                JSONObject st = Store.state(MainActivity.this);
                JSONObject s = st.optJSONObject("settings");
                if (s == null) { s = new JSONObject(); st.put("settings", s); }
                s.put("theme", theme);
                Store.put(MainActivity.this, "state", st);
            } catch (Exception ignored) {}
            runOnUiThread(MainActivity.this::applyBars);
        }
        @JavascriptInterface public void openStatement() { runOnUiThread(MainActivity.this::startStatement); }
        @JavascriptInterface public void openImage() { runOnUiThread(MainActivity.this::startImage); }
        @JavascriptInterface public boolean saveNoteImage(String id, String b64) {
            java.io.File f = noteImage(id); if (f == null || b64 == null) return false;
            java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
            try (OutputStream out = new java.io.FileOutputStream(tmp)) { out.write(android.util.Base64.decode(b64, android.util.Base64.DEFAULT)); }
            catch (Exception e) { tmp.delete(); return false; }
            return tmp.renameTo(f);
        }
        @JavascriptInterface public String readNoteImage(String id) {
            java.io.File f = noteImage(id); if (f == null || !f.exists()) return null;
            try (InputStream in = new java.io.FileInputStream(f)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] b = new byte[65536]; int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
            } catch (Exception e) { return null; }
        }
        @JavascriptInterface public void deleteNoteImage(String id) { java.io.File f = noteImage(id); if (f != null) f.delete(); }
        @JavascriptInterface public String listNoteImages() {
            org.json.JSONArray a = new org.json.JSONArray();
            java.io.File[] fs = new java.io.File(getFilesDir(), "note-images").listFiles();
            if (fs != null) for (java.io.File f : fs) if (f.getName().endsWith(".jpg")) a.put(f.getName().replace(".jpg", ""));
            return a.toString();
        }
        @JavascriptInterface public String readAsset(String path) { return readPdfAsset(path); }
        @JavascriptInterface public String takeShared() {
            String t = pendingShare; pendingShare = null; return t;
        }
        @JavascriptInterface public void saveBackup(String name, String json) { runOnUiThread(() -> startBackup(name, json)); }
        @JavascriptInterface public void openBackup() { runOnUiThread(MainActivity.this::startRestore); }
        @JavascriptInterface public void exportReport(String fmt, String name, String json) {
            runOnUiThread(() -> startExport(fmt, name, json));
        }
        @JavascriptInterface public void shareText(String subject, String text) {
            runOnUiThread(() -> {
                Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                if (subject != null && !subject.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, subject);
                try { startActivity(Intent.createChooser(send, "Share note")); } catch (Exception ignored) {}
            });
        }
        @JavascriptInterface public String takePending() { return Store.takePending(MainActivity.this); }
        @JavascriptInterface public void testAlarm() { Scheduler.scheduleTest(MainActivity.this); }
        @JavascriptInterface public String permissionStatus() { return MainActivity.this.permissionStatus().toString(); }
        @JavascriptInterface public void openPermissions() { runOnUiThread(MainActivity.this::openNextPermission); }
    }
}
