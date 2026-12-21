package com.example.messenger;
// Log reading/writing WITHOUT touching NodeBridge: loading libnode in the
// main (UI) process crashed launch in v2.1. UI must only use this class.
import android.content.Context;
import java.io.*;
public class LogUtil {
  public static File dataDir(Context c){return new File(c.getFilesDir(),"node-bridge");}
  public static void appendLog(Context c,String msg){try{dataDir(c).mkdirs();FileOutputStream f=new FileOutputStream(new File(dataDir(c),"bridge.log"),true);f.write((new java.util.Date()+" [java] "+msg+"\n").getBytes("UTF-8"));f.close();}catch(Exception ignored){}}
  public static void writeCrash(Context c,Throwable e){try{dataDir(c).mkdirs();java.io.StringWriter sw=new java.io.StringWriter();e.printStackTrace(new java.io.PrintWriter(sw));FileOutputStream f=new FileOutputStream(new File(dataDir(c),"crash.log"));f.write((new java.util.Date()+" crash in "+android.os.Process.myPid()+"\n"+sw.toString()).getBytes("UTF-8"));f.close();}catch(Exception ignored){}}
  // crash.log keeps its HEAD (exception type + first frames - the part that
  // names the fault) plus tail; other logs keep their tail. Before v1.15
  // only the last 6000 bytes of crash.log were shown, which cut off the
  // exception itself and made a tap crash undiagnosable from the Log screen.
  public static String logTail(Context c){StringBuilder o=new StringBuilder();for(String n:new String[]{"crash.log","bridge.log","node-stdio.log","status.json"}){try{File f=new File(dataDir(c),n);if(!f.isFile())continue;long len=f.length();if(n.equals("crash.log")&&len>9000){byte[] h=new byte[6000];FileInputStream in=new FileInputStream(f);int r=in.read(h);byte[] t=new byte[3000];in.skip(len-9000);int r2=in.read(t);in.close();o.append(n).append(":\n");if(r>0)o.append(new String(h,0,r,"UTF-8"));o.append("\n...[middle cut]...\n");if(r2>0)o.append(new String(t,0,r2,"UTF-8"));o.append("\n");continue;}byte[] a=new byte[(int)Math.min(len,6000)];FileInputStream in=new FileInputStream(f);in.skip(Math.max(0,len-a.length));int r=in.read(a);in.close();if(r>0)o.append(n).append(":\n").append(new String(a,0,r,"UTF-8")).append("\n");}catch(Exception ignored){}}return o.length()==0?"No log yet. Node service may not have started.":o.toString();}
}
