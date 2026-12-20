package com.example.messenger;
// Pure startup decision, unit-testable without Android: the UI must never
// sit on a blank splash forever. Loading shows progress; after the timeout
// it shows an error screen with Log + Retry while polling continues.
public final class StartupLogic {
  public static final int READY = 0;
  public static final int LOADING = 1;
  public static final int ERROR = 2;
  public static final long ERROR_AFTER_SECONDS = 45;

  public static int decide(long elapsedSeconds, boolean serverReady) {
    if (serverReady) return READY;
    return elapsedSeconds >= ERROR_AFTER_SECONDS ? ERROR : LOADING;
  }

  // Watchdog mirror: never kill :node while extraction/first boot is
  // reporting fresh progress; only stale status + dead server = hung.
  public static boolean watchdogMayKill(String state, long statusAgeMs, long serviceAgeMs) {
    boolean fresh = statusAgeMs >= 0 && statusAgeMs < 60000;
    if (fresh && ("extracting".equals(state) || "starting".equals(state))) return false;
    if (serviceAgeMs < 300000 && statusAgeMs < 0) return false;
    return true;
  }
}
