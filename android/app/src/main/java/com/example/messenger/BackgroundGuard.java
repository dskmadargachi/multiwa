package com.example.messenger;
// Background revival safety net (v1.42). The foreground :node service is
// the primary keep-alive, but Honor/MagicOS can kill the whole app
// process despite START_STICKY, and then nothing restarted it until the
// owner opened the app - messages looked "missed". WorkManager periodic
// work (15 min, the platform minimum) survives process death and
// reboot via JobScheduler; the worker only restarts the service when
// the on-phone server is actually dead, so it can never duplicate a
// socket. Force-stop by the user still cannot be auto-restarted by any
// app (Android rule) - the Settings screen says so plainly.
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import androidx.work.Configuration;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class BackgroundGuard {
  // Root cause of the v1.42 log fault ("WorkManager is not initialized
  // properly... explicitly disabled WorkManagerInitializer"): the App
  // Startup InitializationProvider that normally initializes WorkManager
  // runs only in the MAIN process, but enqueueRevival is also called
  // from the :node foreground-service process, where WorkManager was
  // never initialized and getInstance() threw every time - the 15-min
  // revival safety net never actually armed from the service. Initialize
  // manually on demand (idempotent, thread-safe) so every process works.
  private static WorkManager workManager(Context c) {
    Context app = c.getApplicationContext();
    try {
      return WorkManager.getInstance(app);
    } catch (IllegalStateException notInitialized) {
      synchronized (BackgroundGuard.class) {
        try {
          return WorkManager.getInstance(app);
        } catch (IllegalStateException stillNot) {
          WorkManager.initialize(app, new Configuration.Builder().build());
          return WorkManager.getInstance(app);
        }
      }
    }
  }

  public static void enqueueRevival(Context c) {
    // v1.50: main process only. Initializing WorkManager in :node
    // without work-multiprocess caused SQLite contention/duplicate
    // schedulers; MainActivity/BootReceiver/worker already enqueue.
    try {
      String proc = "";
      if (Build.VERSION.SDK_INT >= 28) proc = android.app.Application.getProcessName();
      if (proc != null && proc.contains(":")) return;
    } catch (Throwable ignored) {}
    try {
      PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(
          RevivalWorker.class, 15, TimeUnit.MINUTES)
          .build();
      workManager(c)
          .enqueueUniquePeriodicWork("multiwa-revival",
              ExistingPeriodicWorkPolicy.UPDATE, req);
    } catch (Throwable e) {
      try { com.therajesh.agent.NodeBridge.appendBridgeLog(c,
          "revival work enqueue failed: " + e); } catch (Throwable ignored) {}
    }
  }

  // Why did the app die last time? ApplicationExitInfo (Android 11+)
  // records kill reason (low memory, user request, OEM freezer, crash).
  // Log each new exit once so the owner's Log shows the real cause
  // instead of guessing. No message content is logged.
  public static void logLastExit(Context c) {
    if (Build.VERSION.SDK_INT < 30) return;
    try {
      ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
      if (am == null) return;
      List<ApplicationExitInfo> exits =
          am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 5);
      if (exits == null || exits.isEmpty()) return;
      File marker = new File(c.getFilesDir(), "node-bridge/last-exit-logged.txt");
      long seen = 0;
      try {
        if (marker.exists())
          seen = Long.parseLong(new String(Files.readAllBytes(marker.toPath()), "UTF-8").trim());
      } catch (Throwable ignored) {}
      long newest = seen;
      for (ApplicationExitInfo e : exits) {
        if (e.getTimestamp() <= seen) continue;
        newest = Math.max(newest, e.getTimestamp());
        String desc = e.getDescription();
        com.therajesh.agent.NodeBridge.appendBridgeLog(c,
            "previous process exit: process=" + e.getProcessName()
            + " reason=" + e.getReason() + " status=" + e.getStatus()
            + " importance=" + e.getImportance()
            + (desc == null || desc.isEmpty() ? "" : " desc=" + desc)
            + " at=" + new java.util.Date(e.getTimestamp()).toInstant());
      }
      if (newest > seen) {
        marker.getParentFile().mkdirs();
        FileOutputStream fos = new FileOutputStream(marker);
        fos.write(String.valueOf(newest).getBytes("UTF-8"));
        fos.close();
      }
    } catch (Throwable ignored) {}
  }
}
