package com.campusbin.alert;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;

/**
 * Shows the campus map app (assets/index.html) in a WebView and hands its
 * settings to BinWatchService, which keeps alerting in the background.
 */
public class MainActivity extends Activity {
    private static final int FILE_REQ = 1;
    private static final int NOTIF_REQ = 2;
    private static final int LOC_REQ = 3;
    // Serves assets/ from a secure https:// address so GPS (geolocation) works in the WebView
    private static final String APP_URL = "https://appassets.androidplatform.net/assets/index.html";
    private static final String APP_HOST = "appassets.androidplatform.net";

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private boolean pageReady = false;
    private String pendingBinId;
    private WebViewAssetLoader assetLoader;
    private GeolocationPermissions.Callback geoCallback;
    private String geoOrigin;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // keeps bins, map and settings
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setGeolocationEnabled(true);

        assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        web.addJavascriptInterface(new Bridge(), "Android");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                if (pendingBinId != null) { locate(pendingBinId); pendingBinId = null; }
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return assetLoader.shouldInterceptRequest(req.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (APP_HOST.equals(u.getHost())) return false;     // our own page
                if ("http".equals(u.getScheme()) || "https".equals(u.getScheme())) {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));  // open links in the browser
                    return true;
                }
                return false;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            // Lets the map use the phone's GPS
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                if (hasLocationPermission()) {
                    callback.invoke(origin, true, false);
                } else {
                    geoOrigin = origin;
                    geoCallback = callback;
                    requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, LOC_REQ);
                }
            }

            // Lets file inputs open the gallery
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), FILE_REQ);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        handleIntent(getIntent());
        web.loadUrl(APP_URL);
        askNotificationPermission();

        // Resume background watching if it was set up before
        SharedPreferences p = getSharedPreferences(BinWatchService.PREFS, MODE_PRIVATE);
        if (p.getBoolean("enabled", false) && !p.getString("prefix", "").isEmpty()) {
            BinWatchService.start(this);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** Tapping a "bin full" notification opens the app on that bin. */
    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String id = intent.getStringExtra(BinWatchService.EXTRA_BIN_ID);
        if (id == null) return;
        if (pageReady) locate(id); else pendingBinId = id;
    }

    private void locate(String id) {
        web.evaluateJavascript("window.locateById && window.locateById(" + JSONObject.quote(id) + ")", null);
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIF_REQ);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == LOC_REQ && geoCallback != null) {
            boolean ok = hasLocationPermission();
            geoCallback.invoke(geoOrigin, ok, false);
            geoCallback = null;
            if (!ok) Toast.makeText(this, "Location is off. Allow it in Android settings to use GPS.", Toast.LENGTH_LONG).show();
            return;
        }
        if (code == NOTIF_REQ && results.length > 0) {
            Toast.makeText(this, results[0] == PackageManager.PERMISSION_GRANTED
                    ? "Notifications on" : "Notifications are off. Turn them on in Android settings to get alerts.",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_REQ && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            fileCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    /** Functions the web page can call as window.Android.xxx() */
    private class Bridge {
        @JavascriptInterface
        public void configure(String json) {
            try {
                JSONObject j = new JSONObject(json);
                SharedPreferences.Editor e = getSharedPreferences(BinWatchService.PREFS, MODE_PRIVATE).edit();
                e.putString("host", j.optString("host", "broker.hivemq.com"));
                e.putInt("port", j.optInt("port", 1883));
                e.putString("prefix", j.optString("prefix", ""));
                e.putInt("full", j.optInt("full", 80));
                e.putInt("odor", j.optInt("odor", 400));
                e.putBoolean("enabled", j.optBoolean("enabled", true));
                JSONObject names = j.optJSONObject("names");
                e.putString("names", names == null ? "{}" : names.toString());
                e.apply();
                if (j.optBoolean("enabled", true)) BinWatchService.start(MainActivity.this);
                else stopService(new Intent(MainActivity.this, BinWatchService.class));
            } catch (Exception ignored) { }
        }

        /** Settings saved by the previous version, so the topic prefix survives the update */
        @JavascriptInterface
        public String getConfig() {
            SharedPreferences p = getSharedPreferences(BinWatchService.PREFS, MODE_PRIVATE);
            try {
                JSONObject j = new JSONObject();
                if (!p.getString("prefix", "").isEmpty()) j.put("prefix", p.getString("prefix", ""));
                j.put("full", p.getInt("full", 80));
                return j.toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface
        public void testOdor(String binId) {
            BinWatchService.testOdor(MainActivity.this, binId);
        }

        @JavascriptInterface
        public void copy(String text) {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("Campus Bin Alert", text));
            });
        }

        @JavascriptInterface
        public void requestNotifications() {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    askNotificationPermission();
                } else {
                    Toast.makeText(MainActivity.this, "Notifications are already on", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }
}
