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
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Shows the campus map app (assets/index.html) in a WebView and hands its
 * settings to BinWatchService, which keeps alerting in the background.
 */
public class MainActivity extends Activity {
    private static final int FILE_REQ = 1;
    private static final int NOTIF_REQ = 2;

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private boolean pageReady = false;
    private String pendingBinId;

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

        web.addJavascriptInterface(new Bridge(), "Android");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                if (pendingBinId != null) { locate(pendingBinId); pendingBinId = null; }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("http".equals(u.getScheme()) || "https".equals(u.getScheme())) {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));  // open links in the browser
                    return true;
                }
                return false;
            }
        });

        // Lets the "Campus map image" picker in Settings open the gallery
        web.setWebChromeClient(new WebChromeClient() {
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
        web.loadUrl("file:///android_asset/index.html");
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

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIF_REQ);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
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
                e.putBoolean("enabled", j.optBoolean("enabled", true));
                JSONObject names = j.optJSONObject("names");
                e.putString("names", names == null ? "{}" : names.toString());
                e.apply();
                if (j.optBoolean("enabled", true)) BinWatchService.start(MainActivity.this);
                else stopService(new Intent(MainActivity.this, BinWatchService.class));
            } catch (Exception ignored) { }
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
