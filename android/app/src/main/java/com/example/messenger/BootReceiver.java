package com.example.messenger;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
  public void onReceive(Context c, Intent i) {
    String action = i.getAction();
    // Exported receiver: only the three system actions in the manifest
    // may start the service. Any other app sending an explicit broadcast
    // with a junk action must do nothing.
    if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
        && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
        && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
    // BOOT_COMPLETED / MY_PACKAGE_REPLACED are FGS-start exemptions for
    // remoteMessaging (dataSync was boot-blocked on Android 15 - one
    // reason background running died after reboot/update).
    try {
      com.therajesh.agent.NodeBridge.appendBridgeLog(c,
          "boot/update receiver: " + action + " - starting background service");
    } catch (Throwable ignored) {}
    com.therajesh.agent.NodeService.start(c); // exempt start first, slow work after
    BackgroundGuard.enqueueRevival(c);
  }
}
