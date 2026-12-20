package com.example.messenger;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
  public void onReceive(Context c, Intent i) {
    if (i.getAction() != null) com.therajesh.agent.NodeService.start(c);
  }
}
