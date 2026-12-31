// PURPLE EDIT
package app.dickprint;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Dick Print: the screens are app.html, and this gives them the card files, the picture picker and the printer. */
public final class MainActivity extends Activity {
    private static final int PICK = 1, POWER = 2, ALLOW = 3;
    private WebView web; private ValueCallback<Uri[]> picking; private File dir;
    private volatile String step = "", why = "", what = ""; private volatile int value, copy, copies; private volatile boolean running, stop;
    private String nextId; private int nextCopies;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        dir = new File(getFilesDir(), "cards"); dir.mkdirs();
        web = new WebView(this);
        web.setBackgroundColor(0xFFFFF8F0);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setTextZoom(100);
        web.setOnApplyWindowInsetsListener((v, in) -> { v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom()); return in; });
        web.addJavascriptInterface(new Hands(), "Phone");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }   // it never leaves its own page
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (picking != null) picking.onReceiveValue(null);
                picking = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(i, PICK); } catch (ActivityNotFoundException e) { picking = null; return false; }
                return true;
            }
        });
        setContentView(web);
        try (InputStream in = getAssets().open("app.html")) { web.loadDataWithBaseURL("https://dickprint.invalid/", new String(all(in), StandardCharsets.UTF_8), "text/html", "utf-8", null); }
        catch (IOException e) { throw new RuntimeException(e); }
    }
    private static byte[] all(InputStream in) throws IOException { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; for (int n; (n = in.read(b)) > 0;) o.write(b, 0, n); return o.toByteArray(); }
    private byte[] read(String id, String ext) throws IOException { try (InputStream in = new FileInputStream(new File(dir, id + ext))) { return all(in); } }
    private void write(String id, String ext, byte[] d) throws IOException {
        File t = new File(dir, id + ext + ".new");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(d); o.getFD().sync(); }
        if (!t.renameTo(new File(dir, id + ext))) throw new IOException("rename");
    }
    private static boolean ok(String id) { return id != null && id.matches("[a-z0-9]{1,24}"); }

    /** Everything app.html can ask the phone to do. */
    final class Hands {
        @JavascriptInterface public String list() {
            JSONArray a = new JSONArray();
            String[] names = dir.list();
            if (names != null) { Arrays.sort(names); for (String n : names) if (n.endsWith(".txt")) try {
                String id = n.substring(0, n.length() - 4);
                a.put(new JSONObject().put("id", id).put("name", new String(read(id, ".txt"), StandardCharsets.UTF_8)));
            } catch (Exception e) { } }
            return a.toString();
        }
        @JavascriptInterface public String look(String id) { try { return ok(id) ? "data:image/jpeg;base64," + Base64.encodeToString(read(id, ".look"), Base64.NO_WRAP) : ""; } catch (IOException e) { return ""; } }
        // the name goes last, so a card that did not finish saving never shows up
        @JavascriptInterface public boolean save(String id, String name, String jpg, String warm, String look) {
            if (!ok(id)) return false;
            try { write(id, ".jpg", Base64.decode(jpg, 0)); write(id, ".warm", Base64.decode(warm, 0)); write(id, ".look", Base64.decode(look, 0)); write(id, ".txt", name.getBytes(StandardCharsets.UTF_8)); return true; }
            catch (Exception e) { remove(id); return false; }
        }
        @JavascriptInterface public boolean name(String id, String name) { try { if (!ok(id)) return false; write(id, ".txt", name.getBytes(StandardCharsets.UTF_8)); return true; } catch (IOException e) { return false; } }
        @JavascriptInterface public void remove(String id) { if (ok(id)) for (String x : new String[] { ".txt", ".jpg", ".warm", ".look" }) new File(dir, id + x).delete(); }
        @JavascriptInterface public void print(String id, int n) { runOnUiThread(() -> { if (running || !ok(id)) return; nextId = id; nextCopies = Math.max(1, Math.min(5, n)); running = true; stop = false; copy = 1; copies = nextCopies; why = what = ""; step = "look"; value = 0; ready(); }); }
        @JavascriptInterface public void cancel() { stop = true; }
        @JavascriptInterface public String state() { try { return new JSONObject().put("run", running).put("step", step).put("value", value).put("copy", copy).put("copies", copies).put("why", why).put("what", what).toString(); } catch (JSONException e) { return "{}"; } }
    }
    private void fail(String a, String b) { why = a; what = b; step = "fail"; running = false; getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }

    // permission first, then Bluetooth on, then print
    private String[] needs() { return Build.VERSION.SDK_INT >= 31 ? new String[] { "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT" } : new String[] { Manifest.permission.ACCESS_FINE_LOCATION }; }
    private boolean allowed() { for (String p : needs()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false; return true; }
    private void ready() {
        BluetoothManager m = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        BluetoothAdapter bt = m == null ? null : m.getAdapter();
        if (bt == null) { fail("This phone has no Bluetooth", "Try another phone."); return; }
        if (!allowed()) { requestPermissions(needs(), ALLOW); return; }
        if (!bt.isEnabled()) { startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), POWER); return; }
        go(bt);
    }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code != ALLOW || !running) return;
        if (allowed()) ready(); else fail("Android said no", "Dick Print needs the " + (Build.VERSION.SDK_INT >= 31 ? "Nearby devices" : "Location") + " permission to reach the printer. Allow it in the phone's settings under Apps, Dick Print, Permissions.");
    }
    @Override protected void onActivityResult(int code, int result, Intent d) {
        super.onActivityResult(code, result, d);
        if (code == POWER) { if (running) { if (result == RESULT_OK) ready(); else fail("Bluetooth is off", "Turn it on and try again."); } }
        if (code == PICK && picking != null) {
            List<Uri> u = new ArrayList<>();
            if (result == RESULT_OK && d != null) { ClipData c = d.getClipData(); if (c != null) for (int i = 0; i < c.getItemCount(); i++) u.add(c.getItemAt(i).getUri()); else if (d.getData() != null) u.add(d.getData()); }
            picking.onReceiveValue(u.isEmpty() ? null : u.toArray(new Uri[0]));
            picking = null;
        }
    }
    private void go(BluetoothAdapter bt) {
        final String id = nextId;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        final Say say = new Say() {
            @Override public void step(String s, int v) { value = v; step = s; }
            @Override public boolean cancelled() { return stop; }
        };
        new Thread(() -> {
            String a = null, b = "";
            try {
                byte[] jpg = read(id, ".jpg"), warm = read(id, ".warm");
                Radio r = new Radio(getApplicationContext(), bt, getSharedPreferences("printer", 0), say);
                for (int k = 1; k <= copies; k++) { copy = k; r.print(jpg, warm); if (k < copies) Radio.nap(2500); }
            } catch (Say.Stop e) { a = e.getMessage(); b = e.what; if (copy > 1) b = (copy - 1) + (copy == 2 ? " card" : " cards") + " came out first. " + b; }
            catch (IOException e) { a = "That card will not open"; b = "Delete it and add it again."; }
            catch (RuntimeException e) { a = "Android stopped it"; b = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ", " + e.getMessage()); }
            final String x = a, y = b;
            runOnUiThread(() -> { if (x != null) fail(x, y); else { step = "done"; running = false; getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); } });
        }, "printer").start();
    }
    @Override public void onBackPressed() { web.evaluateJavascript("window.back ? back() : false", r -> { if (!"true".equals(r)) moveTaskToBack(true); }); }
    @Override protected void onDestroy() { stop = true; web.destroy(); super.onDestroy(); }
}
