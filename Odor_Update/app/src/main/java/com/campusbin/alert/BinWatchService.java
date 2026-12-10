package com.campusbin.alert;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;

import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Runs in the background (with a small "Watching bins" notification, which
 * Android requires) and stays connected to the MQTT broker. When any bin
 * reports a fill level at or above the alert threshold, it posts a loud
 * notification, even if the app is closed or the phone is locked.
 */
public class BinWatchService extends Service {
    public static final String PREFS = "bin_watch";
    public static final String EXTRA_BIN_ID = "binId";
    private static final String CH_ALERT = "bin_full_alerts";
    private static final String CH_SERVICE = "bin_watch_service";
    private static final int FG_ID = 1;

    private HandlerThread thread;
    private Handler handler;
    private MqttClient client;
    private final Set<String> alerted = new HashSet<>();
    private final Set<String> odorAlerted = new HashSet<>();
    private String prefix = "";

    public static void start(Context c) {
        Intent i = new Intent(c, BinWatchService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Exception ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
        thread = new HandlerThread("mqtt");
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = serviceNotification("Connecting…");
        int type = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        ServiceCompat.startForeground(this, FG_ID, n, type);
        String testId = intent == null ? null : intent.getStringExtra("testOdor");
        if (testId != null) {                      // test notification only, keep the connection
            notifyOdor(testId, prefs().getInt("odor", 400) + 150);
            if (client != null) return START_STICKY;
        }
        handler.removeCallbacksAndMessages(null);
        handler.post(this::connect);   // (re)connect with the latest settings
        return START_STICKY;
    }

    private SharedPreferences prefs() { return getSharedPreferences(PREFS, MODE_PRIVATE); }

    private void connect() {
        disconnect();
        SharedPreferences p = prefs();
        prefix = p.getString("prefix", "");
        String host = p.getString("host", "broker.hivemq.com");
        int port = p.getInt("port", 1883);
        if (prefix.isEmpty()) { stopSelf(); return; }

        try {
            client = new MqttClient("tcp://" + host + ":" + port,
                    "cba-android-" + UUID.randomUUID().toString().substring(0, 8), new MemoryPersistence());
            MqttConnectOptions o = new MqttConnectOptions();
            o.setAutomaticReconnect(true);
            o.setCleanSession(true);
            o.setKeepAliveInterval(60);
            o.setConnectionTimeout(15);
            client.setCallback(new MqttCallbackExtended() {
                @Override public void connectComplete(boolean reconnect, String uri) {
                    handler.post(() -> {
                        try {
                            client.subscribe(new String[]{prefix + "/bins/+/status"}, new int[]{1});
                            updateServiceNotification("Watching your bins");
                        } catch (Exception e) { updateServiceNotification("Subscribe failed, retrying"); }
                    });
                }
                @Override public void connectionLost(Throwable cause) {
                    updateServiceNotification("Connection lost, reconnecting…");
                }
                @Override public void messageArrived(String topic, MqttMessage msg) {
                    handleMessage(topic, new String(msg.getPayload()));
                }
                @Override public void deliveryComplete(IMqttDeliveryToken token) { }
            });
            client.connect(o);
        } catch (MqttException e) {
            updateServiceNotification("Can't reach broker, retrying…");
            handler.postDelayed(this::connect, 15000);
        }
    }

    private void disconnect() {
        if (client == null) return;
        try { if (client.isConnected()) client.disconnect(2000); } catch (Exception ignored) { }
        try { client.close(true); } catch (Exception ignored) { }
        client = null;
    }

    /** topic: <prefix>/bins/<id>/status  payload: {"fill":82,...} or just 82 */
    private void handleMessage(String topic, String payload) {
        if (!topic.startsWith(prefix + "/bins/")) return;
        String[] parts = topic.substring(prefix.length() + 6).split("/");
        if (parts.length < 2 || !"status".equals(parts[1])) return;
        String id = parts[0];

        double fill;
        double gas = -1;
        try {
            if (payload.trim().startsWith("{")) {
                JSONObject j = new JSONObject(payload);
                fill = j.getDouble("fill");
                gas = j.optDouble("gas", -1);
            } else {
                fill = Double.parseDouble(payload.trim());
            }
        } catch (Exception e) { return; }

        int odorLevel = prefs().getInt("odor", 400);
        if (gas >= odorLevel) {
            if (odorAlerted.add(id)) notifyOdor(id, (int) Math.round(gas));
        } else if (gas >= 0 && odorAlerted.remove(id)) {
            NotificationManagerCompat.from(this).cancel(("odor:" + id).hashCode());   // smell is gone
        }

        int threshold = prefs().getInt("full", 80);
        if (fill >= threshold) {
            if (alerted.add(id)) notifyFull(id, (int) Math.round(fill));
        } else if (alerted.remove(id)) {
            NotificationManagerCompat.from(this).cancel(id.hashCode());   // bin was emptied
        }
    }

    private String binName(String id) {
        try { return new JSONObject(prefs().getString("names", "{}")).optString(id, id); }
        catch (Exception e) { return id; }
    }

    private void notifyFull(String id, int fill) {
        Intent open = new Intent(this, MainActivity.class)
                .putExtra(EXTRA_BIN_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, id.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new NotificationCompat.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_stat_bin)
                .setContentTitle("Trash bin full: " + binName(id))
                .setContentText(fill + "% full. Tap to see it on the map.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        try { NotificationManagerCompat.from(this).notify(id.hashCode(), n); }
        catch (SecurityException ignored) { }   // notification permission not granted
    }

    void notifyOdor(String id, int gas) {
        Intent open = new Intent(this, MainActivity.class)
                .putExtra(EXTRA_BIN_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, ("odor:" + id).hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new NotificationCompat.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_stat_bin)
                .setContentTitle("Odor detected: " + binName(id))
                .setContentText("Gas reading " + gas + ". Tap to see it on the map.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        try { NotificationManagerCompat.from(this).notify(("odor:" + id).hashCode(), n); }
        catch (SecurityException ignored) { }
    }

    /** Used by the app's "Test odor alert" button to show a real phone notification. */
    static void testOdor(Context c, String id) {
        Intent i = new Intent(c, BinWatchService.class).putExtra("testOdor", id);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Exception ignored) { }
    }

    private Notification serviceNotification(String text) {
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CH_SERVICE)
                .setSmallIcon(R.drawable.ic_stat_bin)
                .setContentTitle("Campus Bin Alert")
                .setContentText(text)
                .setOngoing(true)
                .setSilent(true)
                .setContentIntent(pi)
                .build();
    }

    private void updateServiceNotification(String text) {
        try { NotificationManagerCompat.from(this).notify(FG_ID, serviceNotification(text)); }
        catch (SecurityException ignored) { }
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel alerts = new NotificationChannel(CH_ALERT, "Bin alerts (full and odor)", NotificationManager.IMPORTANCE_HIGH);
        alerts.setDescription("Alerts when a trash bin is full or smells");
        alerts.enableVibration(true);
        alerts.setVibrationPattern(new long[]{0, 400, 200, 400});
        nm.createNotificationChannel(alerts);
        NotificationChannel svc = new NotificationChannel(CH_SERVICE, "Background monitoring", NotificationManager.IMPORTANCE_LOW);
        svc.setDescription("Shown while the app watches your bins in the background");
        nm.createNotificationChannel(svc);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        handler.post(() -> { disconnect(); thread.quitSafely(); });
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
