package com.example.messenger;
// Runs every ~15 minutes (WorkManager periodic minimum). If the
// on-phone Node server answers, do nothing. If it is dead (Honor killed
// the :node process and START_STICKY did not bring it back), restart
// the foreground service so Baileys reconnects and WhatsApp re-delivers
// offline messages. Starting an already-running service is a no-op in
// NodeService, and the relay keeps one socket per account, so this can
// never create a duplicate connection.
import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.ListenableWorker;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import java.net.HttpURLConnection;
import java.net.URL;

public class RevivalWorker extends Worker {
  public RevivalWorker(@NonNull Context c, @NonNull WorkerParameters p) {
    super(c, p);
  }

  @NonNull
  public ListenableWorker.Result doWork() {
    Context c = getApplicationContext();
    boolean alive = false;
    HttpURLConnection conn = null;
    try {
      conn = (HttpURLConnection) new URL("http://127.0.0.1:18765/").openConnection();
      conn.setConnectTimeout(3000);
      conn.setReadTimeout(8000); // v1.50: match NodeService watchdog; 3s flagged busy-but-alive as dead
      alive = conn.getResponseCode() == 200;
    } catch (Throwable ignored) {
    } finally {
      if (conn != null) conn.disconnect();
    }
    if (!alive) {
      // Classify: fresh extracting/starting is normal, wait. Stale
      // status heartbeat = frozen/hung :node (duplicate start no-ops
      // against it) -> force_restart extra. Battery exemption gates
      // background FGS start; log it so the owner Log shows the cause.
      long age = -1; String state = "";
      try {
        java.io.File f = new java.io.File(c.getFilesDir(), "node-bridge/status.json");
        org.json.JSONObject j = new org.json.JSONObject(new String(
            java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
        state = j.optString("state", "");
        age = System.currentTimeMillis() - j.optLong("updatedAt", 0);
      } catch (Throwable ignored) {}
      boolean freshStarting = age >= 0 && age < 120000
          && ("extracting".equals(state) || "starting".equals(state));
      if (freshStarting) return ListenableWorker.Result.success();
      // v1.64: fresh heartbeat = Node alive but busy/frozen briefly;
      // restarting it causes the disconnect. Only stale = dead.
      if (age >= 0 && age < 90000) return ListenableWorker.Result.success();
      // v1.64 dedupe: two revival lines/restarts in the same second.
      try {
        java.io.File mark = new java.io.File(c.getFilesDir(), "node-bridge/revival-at.txt");
        long last = 0;
        try { last = Long.parseLong(new String(java.nio.file.Files.readAllBytes(mark.toPath()), "UTF-8").trim()); } catch (Throwable ignored2) {}
        if (System.currentTimeMillis() - last < 300000) return ListenableWorker.Result.success();
        mark.getParentFile().mkdirs();
        java.nio.file.Files.write(mark.toPath(), String.valueOf(System.currentTimeMillis()).getBytes("UTF-8"));
      } catch (Throwable ignored) {}
      boolean batteryOk = false;
      try { batteryOk = ((android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE))
          .isIgnoringBatteryOptimizations(c.getPackageName()); } catch (Throwable ignored) {}
      try {
        com.therajesh.agent.NodeBridge.appendBridgeLog(c,
            "revival worker: on-phone server dead (state=" + state
            + " statusAgeMs=" + age + " batteryUnrestricted=" + batteryOk
            + "), restarting background service");
      } catch (Throwable ignored) {}
      BackgroundGuard.logLastExit(c);
      com.therajesh.agent.NodeService.startForce(c);
      // Verify instead of blind success: poll up to ~20s, retry work if still dead.
      for (int i = 0; i < 10; i++) {
        try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
        HttpURLConnection c2 = null;
        try {
          c2 = (HttpURLConnection) new URL("http://127.0.0.1:18765/").openConnection();
          c2.setConnectTimeout(2000); c2.setReadTimeout(4000);
          if (c2.getResponseCode() == 200) return ListenableWorker.Result.success();
        } catch (Throwable ignored) {} finally { if (c2 != null) c2.disconnect(); }
      }
      return ListenableWorker.Result.retry();
    }
    return ListenableWorker.Result.success();
  }
}
