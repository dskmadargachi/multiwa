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
      conn.setReadTimeout(3000);
      alive = conn.getResponseCode() == 200;
    } catch (Throwable ignored) {
    } finally {
      if (conn != null) conn.disconnect();
    }
    if (!alive) {
      try {
        com.therajesh.agent.NodeBridge.appendBridgeLog(c,
            "revival worker: on-phone server dead, restarting background service");
      } catch (Throwable ignored) {}
      BackgroundGuard.logLastExit(c);
      com.therajesh.agent.NodeService.start(c);
    }
    return ListenableWorker.Result.success();
  }
}
