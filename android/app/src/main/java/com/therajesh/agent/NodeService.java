package com.therajesh.agent;
// Foreground service that hosts embedded Node in its own ":node" process.
// Manifest (parent adds):
//   <service android:name=".NodeService" android:exported="false"
//       android:process=":node" android:foregroundServiceType="dataSync" />
// Separate process is essential: Node can start only once per process, so
// stop/restart = kill this process; the UI/queue process stays alive.
// Also ask the owner to exempt the app from battery optimization, otherwise
// Android/OEM killers will stop the bot when the screen is off.
import android.app.*;
import android.content.*;
import android.os.*;
import org.json.JSONObject;
import com.example.messenger.MainActivity;

public class NodeService extends Service {
  private PowerManager.WakeLock wake;
  private android.net.wifi.WifiManager.WifiLock wifi;
  private final Handler h = new Handler(Looper.getMainLooper());
  private boolean startedOnce = false;
  private long startedAt = 0;
  private int healthFails = 0;

  public IBinder onBind(Intent i) { return null; }
  public static void start(Context c) {
    try {
      Intent i = new Intent(c, NodeService.class);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    } catch (Throwable e) {
      try { NodeBridge.writeDiagnosticStatus(c, "error", "service-start", NodeBridge.errDetail(e)); } catch (Throwable ignored) {}
    }
  }

  public int onStartCommand(Intent i, int flags, int id) {
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("whatsapp", "WhatsApp (on-phone)", NotificationManager.IMPORTANCE_LOW));
    try {
      String first = startedOnce ? "WhatsApp running on this phone" : "WhatsApp starting on this phone…";
      if (Build.VERSION.SDK_INT >= 29)
        startForeground(3, note(first), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
      else
        startForeground(3, note(first));
    } catch (Throwable e) {
      // FGS start can be refused (background-start restrictions, Android
      // 14/15 dataSync rules). Record why instead of crashing silently -
      // status.json is the only diagnostics surface the owner can see.
      try { startForeground(3, note("WhatsApp starting on this phone…")); }
      catch (Throwable e2) {
        NodeBridge.writeDiagnosticStatus(this, "error", "foreground-service",
            "Foreground service start failed: " + NodeBridge.errDetail(e2));
        stopSelf();
        return START_NOT_STICKY;
      }
    }
    if (startedOnce) return START_STICKY;   // duplicate start: Node already running in this process
    startedOnce = true;
    startedAt = System.currentTimeMillis();
    try {  // keep CPU awake so the WhatsApp socket survives screen-off (battery cost)
      PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
      wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rajesh:whatsapp");
      wake.setReferenceCounted(false);
      if (!wake.isHeld()) wake.acquire();
    } catch (Exception ignored) {}
    try {  // keep WiFi radio awake so the socket is not dropped screen-off
      android.net.wifi.WifiManager wm =
          (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
      if (wm != null) {
        int mode = Build.VERSION.SDK_INT >= 29
            ? android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            : android.net.wifi.WifiManager.WIFI_MODE_FULL;
        wifi = wm.createWifiLock(mode, "rajesh:whatsapp");
        wifi.setReferenceCounted(false);
        if (!wifi.isHeld()) wifi.acquire();
      }
    } catch (Exception ignored) {}
    NodeBridge.start(this);

    h.postDelayed(new Runnable() { int tick = 0; public void run() {
      refreshNote(); checkMessageNotification();
      if (++tick % 3 == 0) healthCheck();
      h.postDelayed(this, 5000); } }, 5000);
    return START_STICKY;
  }

  // Watchdog: if the embedded Node process hangs or dies while this
  // service stays alive, WhatsApp would silently stay offline forever.
  // Probe the on-phone local server; after ~1 minute of failures (and a
  // 90s grace period at startup for extraction/first boot), restart the
  // whole :node process so Baileys reconnects by itself.
  private void healthCheck() {
    // First boot after an update extracts thousands of JS files and imports
    // Baileys; on a slow/low-battery phone that can take minutes. Killing
    // :node mid-extraction (old 90s grace + 4 fails) restarted extraction
    // from scratch forever - accounts never loaded. Never kill while the
    // status file is fresh and says extracting/starting; only a stale
    // status + dead server means Node really hung.
    JSONObject st = NodeBridge.readStatus(this);
    String state = st == null ? "" : st.optString("state", "");
    long upd = st == null ? 0 : st.optLong("updatedAt", 0);
    boolean fresh = upd > 0 && System.currentTimeMillis() - upd < 60000;
    if (fresh && ("extracting".equals(state) || "starting".equals(state))) { healthFails = 0; return; }
    if (System.currentTimeMillis() - startedAt < 300000 && !fresh && st == null) return;
    new Thread(new Runnable() { public void run() {
      boolean ok = false;
      java.net.HttpURLConnection c = null;
      try {
        c = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:18765/").openConnection();
        c.setConnectTimeout(3000); c.setReadTimeout(3000);
        ok = c.getResponseCode() == 200;
      } catch (Exception ignored) {
      } finally { if (c != null) c.disconnect(); }
      if (ok) { healthFails = 0; return; }
      healthFails++;
      try { NodeBridge.appendBridgeLog(NodeService.this, "watchdog: local server not answering (" + healthFails + ")"); } catch (Throwable ignored) {}
      if (healthFails >= 4) {
        healthFails = 0;
        try {
          Intent i = new Intent(NodeService.this, NodeService.class);
          PendingIntent pi = Build.VERSION.SDK_INT >= 26
              ? PendingIntent.getForegroundService(NodeService.this, 9, i,
                  PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)
              : PendingIntent.getService(NodeService.this, 9, i,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
          AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
          if (am != null) am.set(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 4000, pi);
        } catch (Exception ignored) {}
        stopSelf();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
          public void run() { android.os.Process.killProcess(android.os.Process.myPid()); }
        }, 2500);
      }
    } }).start();
  }

  private void refreshNote() {
    try { if (wake != null && !wake.isHeld()) wake.acquire(); } catch (Exception ignored) {}
    try { if (wifi != null && !wifi.isHeld()) wifi.acquire(); } catch (Exception ignored) {}
    JSONObject s = NodeBridge.readStatus(this);
    String state = s == null ? "starting" : s.optString("state", "starting");
    String err = s == null ? "" : s.optString("error", "");
    long updatedAt = s == null ? 0 : s.optLong("updatedAt", 0);
    boolean stale = updatedAt > 0 && System.currentTimeMillis() - updatedAt > 45000
        && !"ready".equals(state) && !"qr".equals(state);
    String text = "ready".equals(state) ? "WhatsApp online"
        : "qr".equals(state) ? "Open MultiWA to link an account"
        : stale ? "WhatsApp: " + state + " (status stale - Node may have died)"
        : ("error".equals(state) || "disconnected".equals(state)) && !err.isEmpty()
            ? "WhatsApp " + state + ": " + (err.length() > 90 ? err.substring(0, 90) + "…" : err)
        : "WhatsApp: " + state;
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    nm.notify(3, note(text));
  }

  // New-message notification: local-server writes notify.json on each
  // incoming message; without this, background messages arrived silently
  // and looked like "message is not coming". First read only seeds the id.
  private long lastNotifiedId = -1;
  private void checkMessageNotification() {
    try {
      java.io.File f = new java.io.File(getFilesDir(), "node-bridge/notify.json");
      if (!f.exists()) return;
      String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
      JSONObject j = new JSONObject(s);
      long id = j.optLong("id", 0);
      if (lastNotifiedId < 0) { lastNotifiedId = id; return; }
      if (id <= lastNotifiedId) return;
      lastNotifiedId = id;
      NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
      if (Build.VERSION.SDK_INT >= 26)
        nm.createNotificationChannel(new NotificationChannel("messages", "Messages", NotificationManager.IMPORTANCE_DEFAULT));
      int accountId = j.optInt("account_id", 0);
      String number = j.optString("number", "");
      String accountName = j.optString("account_name", "");
      Intent i = new Intent(this, MainActivity.class);
      i.putExtra("open_account", accountId);
      i.putExtra("open_number", number);
      i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
      // Per-chat notification id + request code: chats no longer
      // overwrite each other, and tap opens that exact chat.
      int nid = 1000 + Math.abs((accountId + ":" + number).hashCode() % 100000);
      PendingIntent pi = PendingIntent.getActivity(this, nid, i,
          PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      boolean pinSet = !getSharedPreferences("cfg", MODE_PRIVATE)
          .getString("pin_hash", "").isEmpty();
      String title = pinSet ? "MultiWA" : j.optString("title", "MultiWA");
      String body = pinSet ? "New message"
          : j.optString("body", "New message")
              + (accountName.isEmpty() ? "" : "  (" + accountName + ")");
      Notification.Builder b = Build.VERSION.SDK_INT >= 26
          ? new Notification.Builder(this, "messages") : new Notification.Builder(this);
      if (pinSet) b.setVisibility(Notification.VISIBILITY_SECRET);
      nm.notify(nid, b.setContentTitle(title).setContentText(body)
          .setStyle(new Notification.BigTextStyle().bigText(body))
          .setSmallIcon(com.example.messenger.R.drawable.ic_stat_multiwa)
          .setContentIntent(pi).setAutoCancel(true).build());
    } catch (Throwable ignored) {}
  }

  private Notification note(String text) {
    Intent i = new Intent(this, MainActivity.class);
    PendingIntent p = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26
        ? new Notification.Builder(this, "whatsapp") : new Notification.Builder(this);
    return b.setContentTitle("MultiWA").setContentText(text)
        .setSmallIcon(com.example.messenger.R.drawable.ic_stat_multiwa).setContentIntent(p)
        .setOngoing(true).build();
  }

  public void onTaskRemoved(Intent root) {
    // Swiped away from Recents: foreground service should keep running,
    // but Honor/MagicOS may kill the :node process anyway. Schedule a
    // restart alarm with a FOREGROUND-service pending intent (the old
    // getService version was rejected by Android 8+ from background).
    try {
      Intent i = new Intent(this, NodeService.class);
      PendingIntent pi = Build.VERSION.SDK_INT >= 26
          ? PendingIntent.getForegroundService(this, 11, i,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)
          : PendingIntent.getService(this, 11, i,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
      if (am != null) am.set(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 5000, pi);
    } catch (Throwable ignored) {}
    super.onTaskRemoved(root);
  }
  public void onDestroy() {
    h.removeCallbacksAndMessages(null);
    NodeBridge.sendControl(this, "stop", null);   // JS exits the process itself
    try { if (wake != null && wake.isHeld()) wake.release(); } catch (Exception ignored) {}
    try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (Exception ignored) {}
    super.onDestroy();
    // Node cannot restart in this process; make sure the process really dies
    // so the next startService() gets a fresh one.
    new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
      public void run() { android.os.Process.killProcess(android.os.Process.myPid()); }
    }, 3000);
  }
}
