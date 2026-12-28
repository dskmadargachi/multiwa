package com.therajesh.agent;
// Foreground service that hosts embedded Node in its own ":node" process.
// Manifest:
//   <service android:name=".NodeService" android:exported="false"
//       android:process=":node" android:stopWithTask="false"
//       android:foregroundServiceType="remoteMessaging" />
// remoteMessaging (not dataSync): dataSync FGS is boot-blocked on
// Android 15 and capped at 6h/24h when targeting API 35 - a messaging
// service must use the messaging type or background running dies.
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
  private final java.util.concurrent.atomic.AtomicBoolean healthBusy =
      new java.util.concurrent.atomic.AtomicBoolean(false);
  private android.net.ConnectivityManager.NetworkCallback netCallback = null;
  private long lastNetLogAt = 0;

  public IBinder onBind(Intent i) { return null; }
  public static void startForce(Context c) {
    try {
      Intent i = new Intent(c, NodeService.class);
      i.putExtra("force_restart", true);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    } catch (Throwable e) {
      try { NodeBridge.appendBridgeLog(c, "service force-start failed: " + NodeBridge.errDetail(e)); } catch (Throwable ignored) {}
    }
  }
  // v1.53: app opened/resumed - thaw :node and tell relay to
  // reconnect waiting accounts at once (foreground.json).
  public static void startForegroundPing(Context c) {
    try {
      java.io.File f = new java.io.File(c.getFilesDir(), "node-bridge/foreground.json");
      f.getParentFile().mkdirs();
      java.nio.file.Files.write(f.toPath(),
          ("{\"at\":" + System.currentTimeMillis() + "}").getBytes("UTF-8"));
    } catch (Throwable ignored) {}
    try {
      Intent i = new Intent(c, NodeService.class);
      i.putExtra("foreground_ping", true);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    } catch (Throwable ignored) {}
  }
  public static void start(Context c) {
    try {
      Intent i = new Intent(c, NodeService.class);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    } catch (Throwable e) {
      // Log only: writing status.json here (often from the UI process)
      // clobbered the JS "ready" state with a stale error.
      try { NodeBridge.appendBridgeLog(c, "service start failed: " + NodeBridge.errDetail(e)); } catch (Throwable ignored) {}
    }
  }

  public int onStartCommand(Intent i, int flags, int id) {
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26)
      nm.createNotificationChannel(new NotificationChannel("whatsapp2", "WhatsApp (on-phone)", NotificationManager.IMPORTANCE_DEFAULT)); // v1.53: LOW channel + Honor freezer froze :node; new id because channel importance cannot be raised after creation
    try {
      String first = startedOnce ? "WhatsApp running on this phone" : "WhatsApp starting on this phone…";
      if (Build.VERSION.SDK_INT >= 29)
        startForeground(3, note(first), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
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
    if (startedOnce) {
      // Duplicate start (revival worker / alarm / app open): Node should
      // already run here. If it exited, restart the whole process -
      // Node can start only once per process, and returning STICKY with
      // a dead Node left WhatsApp offline until the watchdog's slow path.
      boolean force = i != null && i.getBooleanExtra("force_restart", false);
      boolean ping = i != null && (i.getBooleanExtra("wake_ping", false)
          || i.getBooleanExtra("foreground_ping", false));
      try { if (wake != null && !wake.isHeld()) wake.acquire(); } catch (Throwable ignored) {}
      try { if (wifi != null && !wifi.isHeld()) wifi.acquire(); } catch (Throwable ignored) {}
      JSONObject st0 = NodeBridge.readStatus(this);
      long age0 = st0 == null ? Long.MAX_VALUE
          : System.currentTimeMillis() - st0.optLong("updatedAt", 0);
      // v1.50: isStarted() only means native thread alive; a frozen
      // event loop kept it true and revival no-opped forever. Force
      // extra or stale heartbeat (>120s) restarts the process.
      // v1.53: wake/foreground ping must NEVER kill Node. Owner Log
      // 06:21/06:31 duplicate-start killed a frozen-but-alive Node
      // (status stale >120s because Honor froze it), causing the
      // very disconnect it was meant to cure. Kill only on explicit
      // force, dead native thread, or >10m stale heartbeat.
      if (!ping && (force || age0 > 600000 || !NodeBridge.isStarted())
          && System.currentTimeMillis() - startedAt > 60000) {
        NodeBridge.appendBridgeLog(this,
            "duplicate start but Node not running - restarting :node process");
        restartProcessSoon(3000);
      }
      scheduleWakePing();
      return START_STICKY;
    }
    startedOnce = true;
    startedAt = System.currentTimeMillis();
    NodeBridge.appendBridgeLog(this, "background service started (remoteMessaging FGS)");
    try { com.example.messenger.BackgroundGuard.enqueueRevival(this); } catch (Throwable ignored) {}
    registerNetworkCallback();
    try {  // keep CPU awake so the WhatsApp socket survives screen-off (battery cost)
      PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
      wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rajesh:whatsapp");
      wake.setReferenceCounted(false);
      // Timed acquire, refreshed every tick: an indefinite lock held by a
      // hung process drains the battery and invites the OEM killer.
      wake.acquire(); // indefinite while FGS runs, released onDestroy; timed lock expired during >10min freeze
    } catch (Exception ignored) {}
    try {  // keep WiFi radio awake so the socket is not dropped screen-off
      android.net.wifi.WifiManager wm =
          (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
      if (wm != null) {
        // FULL, not FULL_LOW_LATENCY: low-latency mode is a battery
        // drain Honor's killer punishes; FULL keeps the radio awake.
        int mode = android.net.wifi.WifiManager.WIFI_MODE_FULL;
        wifi = wm.createWifiLock(mode, "rajesh:whatsapp");
        wifi.setReferenceCounted(false);
        // WifiLock has no timed acquire (that is WakeLock only); held
        // while the service runs, released in onDestroy, re-checked in
        // refreshNote().
        if (!wifi.isHeld()) wifi.acquire();
      }
    } catch (Exception ignored) {}
    scheduleWakePing();
    NodeBridge.start(this);

    // 2s tick: message notifications must not wait 5s; the ongoing-note
    // refresh and health probe run less often inside the same tick.
    h.postDelayed(new Runnable() { int tick = 0; public void run() {
      checkMessageNotification();
      if (tick % 8 == 0) refreshNote();
      if (++tick % 8 == 0) healthCheck();
      h.postDelayed(this, 2000); } }, 2000);
    return START_STICKY;
  }

  // Watchdog: if the embedded Node process hangs or dies while this
  // service stays alive, WhatsApp would silently stay offline forever.
  // Probe the on-phone local server; after ~1 minute of failures (and a
  // 90s grace period at startup for extraction/first boot), restart the
  // whole :node process so Baileys reconnects by itself.
  private void restartProcessSoon(long delayMs) {
    try {
      Intent i = new Intent(this, NodeService.class);
      PendingIntent pi = Build.VERSION.SDK_INT >= 26
          ? PendingIntent.getForegroundService(this, 9, i,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)
          : PendingIntent.getService(this, 9, i,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
      if (am != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
          System.currentTimeMillis() + delayMs + 1500, pi);
    } catch (Throwable ignored) {}
    try { com.example.messenger.BackgroundGuard.enqueueRevival(this); } catch (Throwable ignored) {}
    stopSelf();
    new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
      public void run() { android.os.Process.killProcess(android.os.Process.myPid()); }
    }, delayMs);
  }

  // v1.52/v1.53: Honor froze :node screen-off despite FGS+WakeLock+
  // battery-unrestricted (freeze gaps 135/519/233s in owner Log).
  // setAndAllowWhileIdle is doze-quota'd to ~9m/app - exactly the
  // 519s gap. setAlarmClock is exempt from doze quotas, so a 4m
  // alarm-clock ping thaws the process for keepalive/reconnect.
  // Duplicate-start handler never kills Node on a ping (above).
  private void scheduleWakePing() {
    try {
      Intent i = new Intent(this, NodeService.class);
      i.putExtra("wake_ping", true);
      PendingIntent pi = Build.VERSION.SDK_INT >= 26
          ? PendingIntent.getForegroundService(this, 12, i,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)
          : PendingIntent.getService(this, 12, i,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
      if (am != null) {
        long at = System.currentTimeMillis() + 4 * 60 * 1000L;
        try {
          Intent show = new Intent(this, MainActivity.class);
          PendingIntent showPi = PendingIntent.getActivity(this, 13, show,
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
          am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showPi), pi);
        } catch (Throwable e) {
          am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
      }
    } catch (Throwable ignored) {}
  }

  // Network regain (Wi-Fi <-> mobile, airplane off): tell the relay at
  // once via network.json so a socket waiting out a long reconnect
  // backoff retries immediately instead of minutes later.
  private void registerNetworkCallback() {
    try {
      final android.net.ConnectivityManager cm =
          (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
      if (cm == null || netCallback != null) return;
      netCallback = new android.net.ConnectivityManager.NetworkCallback() {
        public void onAvailable(android.net.Network n) {
          long now = System.currentTimeMillis();
          try {
            java.io.File f = new java.io.File(getFilesDir(), "node-bridge/network.json");
            f.getParentFile().mkdirs();
            java.nio.file.Files.write(f.toPath(),
                ("{\"at\":" + now + "}").getBytes("UTF-8"));
          } catch (Throwable ignored) {}
          if (now - lastNetLogAt > 60000) {
            lastNetLogAt = now;
            try { NodeBridge.appendBridgeLog(NodeService.this,
                "network available - relay will reconnect now if needed"); } catch (Throwable ignored) {}
          }
        }
      };
      cm.registerDefaultNetworkCallback(netCallback);
    } catch (Throwable ignored) {}
  }

  private void healthCheck() {
    if (!healthBusy.compareAndSet(false, true)) return;
    try { healthCheckInner(); } finally { /* cleared in thread below */ }
  }
  private void healthCheckInner() {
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
    if (fresh && ("extracting".equals(state) || "starting".equals(state))) { healthFails = 0; healthBusy.set(false); return; }
    if (System.currentTimeMillis() - startedAt < 300000 && !fresh && st == null) { healthBusy.set(false); return; }
    new Thread(new Runnable() { public void run() {
      boolean ok = false;
      java.net.HttpURLConnection c = null;
      try {
        c = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:18765/").openConnection();
        c.setConnectTimeout(3000); c.setReadTimeout(8000); // v1.44: 3s read timeout flagged a busy-but-alive Node (backup/history sync) as hung
        ok = c.getResponseCode() == 200;
      } catch (Exception ignored) {
      } finally { if (c != null) c.disconnect(); }
      if (ok) {
        if (healthFails > 0) {
          try { NodeBridge.appendBridgeLog(NodeService.this,
              "watchdog: local server answering again after " + healthFails + " failed check(s)"); }
          catch (Throwable ignored) {}
        }
        healthFails = 0; healthBusy.set(false); return;
      }
      healthFails++;
      try { NodeBridge.appendBridgeLog(NodeService.this, "watchdog: local server not answering (" + healthFails + ")"); } catch (Throwable ignored) {}
      if (healthFails >= 3) {
        healthFails = 0;
        NodeBridge.appendBridgeLog(NodeService.this,
            "watchdog: Node hung/dead - restarting :node process");
        restartProcessSoon(2500);
      }
      healthBusy.set(false);
    } }).start();
  }

  private void refreshNote() {
    try { if (wake != null && !wake.isHeld()) wake.acquire(10 * 60 * 1000L); } catch (Exception ignored) {}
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
    if (text.equals(lastNoteText)) return;
    lastNoteText = text;
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    nm.notify(3, note(text));
  }
  private String lastNoteText = "";

  // New-message notifications: local-server appends every incoming
  // message to notify-queue.json (the old single notify.json was
  // overwritten by bursts, and seeding on service restart silently
  // dropped the pending one - messages arrived with no notification).
  // Seen-id persists in a file so a restart neither re-notifies old
  // messages nor drops ones that arrived while this process was dead
  // (recent ones, <30 min, are shown on restart).
  private long lastNotifiedId = -2;
  private long lastQueueMtime = -1;
  private long lastQueueLength = -1;
  private long readSeenId() {
    try {
      java.io.File f = new java.io.File(getFilesDir(), "node-bridge/notify-seen.txt");
      if (f.exists())
        return Long.parseLong(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8").trim());
    } catch (Throwable ignored) {}
    return -1;
  }
  private void writeSeenId(long id) {
    try {
      java.io.File f = new java.io.File(getFilesDir(), "node-bridge/notify-seen.txt");
      f.getParentFile().mkdirs();
      java.nio.file.Files.write(f.toPath(), String.valueOf(id).getBytes("UTF-8"));
    } catch (Throwable ignored) {}
  }
  private void checkMessageNotification() {
    try {
      java.io.File f = new java.io.File(getFilesDir(), "node-bridge/notify-queue.json");
      if (!f.exists()) return;
      // Skip the parse when the queue file has not changed (2s tick).
      long mtime = f.lastModified();
      long length = f.length();
      if (mtime == lastQueueMtime && length == lastQueueLength) return;
      lastQueueMtime = mtime;
      lastQueueLength = length;
      String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
      org.json.JSONArray arr = new org.json.JSONArray(s);
      if (lastNotifiedId == -2) lastNotifiedId = readSeenId();
      NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
      if (Build.VERSION.SDK_INT >= 26) {
        NotificationChannel ch = new NotificationChannel("messages_high", "Messages",
            NotificationManager.IMPORTANCE_HIGH);
        ch.setShowBadge(true);
        nm.createNotificationChannel(ch);
      }
      boolean pinSet = !getSharedPreferences("cfg", MODE_PRIVATE)
          .getString("pin_hash", "").isEmpty();
      long now = System.currentTimeMillis();
      for (int k = 0; k < arr.length(); k++) {
        JSONObject j = arr.optJSONObject(k);
        if (j == null) continue;
        long id = j.optLong("id", 0);
        if (id <= lastNotifiedId) continue;
        lastNotifiedId = id;
        writeSeenId(id);
        // Stale queue entries (app was dead for hours) are already in
        // the chat list with unread counts; do not buzz for old news.
        if (now - j.optLong("ts", now) > 30 * 60 * 1000L) continue;
        int accountId = j.optInt("account_id", 0);
        String number = j.optString("number", "");
        String accountName = j.optString("account_name", "");
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra("open_account", accountId);
        i.putExtra("open_number", number);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        String tag = com.example.messenger.LogUtil.chatNotificationTag(accountId, number);
        int nid = com.example.messenger.LogUtil.chatNotificationId(accountId, number);
        PendingIntent pi = PendingIntent.getActivity(this, nid, i,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String title = pinSet ? "MultiWA" : j.optString("title", "MultiWA");
        String body = pinSet ? "New message"
            : j.optString("body", "New message")
                + (accountName.isEmpty() ? "" : "  (" + accountName + ")");
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, "messages_high") : new Notification.Builder(this);
        if (pinSet) b.setVisibility(Notification.VISIBILITY_SECRET);
        nm.notify(tag, nid, b.setContentTitle(title).setContentText(body)
            .setStyle(new Notification.BigTextStyle().bigText(body))
            .setSmallIcon(com.example.messenger.R.drawable.ic_stat_multiwa)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setWhen(j.optLong("ts", now)).setShowWhen(true)
            .setContentIntent(pi).setAutoCancel(true).build());
      }
    } catch (Throwable ignored) {}
  }

  private Notification note(String text) {
    Intent i = new Intent(this, MainActivity.class);
    PendingIntent p = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b = Build.VERSION.SDK_INT >= 26
        ? new Notification.Builder(this, "whatsapp2") : new Notification.Builder(this);
    return b.setContentTitle("MultiWA").setContentText(text)
        .setSmallIcon(com.example.messenger.R.drawable.ic_stat_multiwa).setContentIntent(p)
        .setCategory(Notification.CATEGORY_SERVICE)
        .setOnlyAlertOnce(true).setShowWhen(false)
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
      if (am != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
          System.currentTimeMillis() + 3000, pi);
    } catch (Throwable ignored) {}
    try { NodeBridge.appendBridgeLog(this,
        "task removed (swiped from Recents) - service kept, revival armed"); } catch (Throwable ignored) {}
    try { com.example.messenger.BackgroundGuard.enqueueRevival(this); } catch (Throwable ignored) {}
    super.onTaskRemoved(root);
  }
  public void onDestroy() {
    try { NodeBridge.appendBridgeLog(this, "background service onDestroy"); } catch (Throwable ignored) {}
    try {
      android.net.ConnectivityManager cm =
          (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
      if (cm != null && netCallback != null) cm.unregisterNetworkCallback(netCallback);
    } catch (Throwable ignored) {}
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
