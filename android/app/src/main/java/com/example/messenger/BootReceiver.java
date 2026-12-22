package com.example.messenger;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
  public void onReceive(Context c, Intent i) {
    String action = i.getAction();
    if (action == null) return;
    // BOOT_COMPLETED / MY_PACKAGE_REPLACED are FGS-start exemptions for
    // remoteMessaging (dataSync was boot-blocked on Android 15 - one
    // reason background running died after reboot/update).
    try {
      com.therajesh.agent.NodeBridge.appendBridgeLog(c,
          "boot/update receiver: " + action + " - starting background service");
    } catch (Throwable ignored) {}
    BackgroundGuard.enqueueRevival(c);
    com.therajesh.agent.NodeService.start(c);
  }
}
