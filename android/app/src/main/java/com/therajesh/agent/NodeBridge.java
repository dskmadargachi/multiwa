package com.therajesh.agent;
// Copied from proven Android Agent bridge (same package so exact
// libnodebridge.so JNI symbols match). Adapted: no agent/gemini config,
// DATA_DIR env for Messenger multi-account data.
import android.content.Context;
import org.json.JSONObject;
import java.io.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class NodeBridge {
  // Native load failure must NOT crash the class: MainActivity references
  // NodeBridge.readStatus()/sendControl() in the UI process, so a static-init
  // UnsatisfiedLinkError (wrong ABI, 16 KB-page device, missing lib) would
  // crash the whole app instead of showing "Status: error - <reason>".
  private static String nativeLoadError = null;
  static {
    // Order matters: libnode.so needs libc++_shared.so, libnodebridge.so needs libnode.so.
    try { System.loadLibrary("c++_shared"); } catch (Throwable ignored) {}
    try {
      System.loadLibrary("node");
      System.loadLibrary("nodebridge");
    } catch (Throwable e) {
      nativeLoadError = errDetail(e);
    }
  }
  public static boolean isNativeLoaded() { return nativeLoadError == null; }
  public static String nativeLoadError() { return nativeLoadError; }

  // Blocks until Node exits. Can run only ONCE per process (nodejs-mobile rule):
  // run it in the ":node" process (NodeService) so restart = new process.
  public static native int startNodeWithArguments(String[] args);
  public static native void setEnv(String name, String value);
  public static native boolean redirectStdio(String logFilePath);

  private static volatile boolean started = false;
  public static boolean isStarted() { return started; }

  public static File projectDir(Context c) { return new File(c.getFilesDir(), "nodejs-project"); } // extracted JS (replaceable)
  public static File bridgeDir(Context c) { return new File(c.getFilesDir(), "node-bridge"); }     // config/status/auth (keep!)

  static String errDetail(Throwable e) {
    if (e == null) return "";
    StringBuilder b = new StringBuilder();
    b.append(e.getClass().getSimpleName());
    if (e.getMessage() != null) b.append(": ").append(e.getMessage());
    StackTraceElement[] st = e.getStackTrace();
    for (int i = 0; i < Math.min(3, st.length); i++) b.append(" | at ").append(st[i]);
    if (e.getCause() != null && e.getCause() != e) b.append(" | cause: ").append(errDetail(e.getCause()));
    String s = b.toString();
    return s.length() > 1200 ? s.substring(0, 1200) : s;
  }

  /** Start Node on a background thread: extract JS assets if needed, write
   *  config.json, then block in native Node. Safe to call repeatedly. */
  public static synchronized Thread start(final Context ctx) {
    if (started) return null;
    started = true;
    final Context c = ctx.getApplicationContext();
    Thread t = new Thread(new Runnable() {
      public void run() {
        String stage = "extracting";
        try {
          bridgeDir(c).mkdirs();
          if (nativeLoadError != null) {
            writeStatus(c, "error", "native-load", "Embedded Node library failed to load: " + nativeLoadError);
            return;
          }
          clearStaleStopControl(c);
          writeStatus(c, "extracting", stage, "");
          extractProjectIfNeeded(c);
          stage = "start-node";
          setEnv("HOME", c.getFilesDir().getAbsolutePath());
          File tmpDir = new File(c.getCacheDir(), "tmp"); tmpDir.mkdirs();
          setEnv("TMPDIR", tmpDir.getAbsolutePath());
          setEnv("TEMP", tmpDir.getAbsolutePath());
          setEnv("TMP", tmpDir.getAbsolutePath());
          setEnv("UV_THREADPOOL_SIZE", "2");
          File data = new File(bridgeDir(c), "wa-data"); data.mkdirs();
          setEnv("DATA_DIR", data.getAbsolutePath());
          boolean redirected = false;
          try { redirected = redirectStdio(new File(bridgeDir(c), "node-stdio.log").getAbsolutePath()); } catch (Throwable ignored) {}
          if (!redirected) appendBridgeLog(c, "WARNING redirectStdio failed - native Node output will not be in node-stdio.log");
          appendBridgeLog(c, "Java starting embedded Node, main=" + new File(projectDir(c), "main.js").getAbsolutePath());
          writeStatus(c, "starting", stage, "");
          String mainJs = new File(projectDir(c), "main.js").getAbsolutePath();
          String config = new File(bridgeDir(c), "config.json").getAbsolutePath();
          int code = startNodeWithArguments(new String[]{"node", "--max-old-space-size=256", "--max-semi-space-size=4", mainJs, config});
          writeStatus(c, "stopped", "node-exited", "Node exited with code " + code);
        } catch (Throwable e) {
          writeStatus(c, "error", stage, errDetail(e));
        } finally {
          started = false;
        }
      }
    }, "embedded-node");
    t.start();
    return t;
  }

  /** Latest JS status: {state, qr, number, error, stage, logTail, diag,
   *  updatedAt, lastControl}. state: extracting|starting|no-key|qr|
   *  authenticated|ready|disconnected|error|loggedout|stopped.
   *  updatedAt older than ~45 s = Node dead / status stale. The UI should
   *  show `error` (and ideally `logTail`) whenever state is error or
   *  disconnected - "Status: error" alone is not actionable. */
  public static JSONObject readStatus(Context c) {
    try {
      File f = new File(bridgeDir(c), "status.json");
      if (!f.exists()) return null;
      return new JSONObject(readFile(f));
    } catch (Exception e) { return null; }
  }

  /** Java-side diagnostic status (service start, FGS failure, secret
   *  missing) with the same shape JS writes, incl. log tail. */
  public static void writeDiagnosticStatus(Context c, String state, String stage, String error) {
    writeStatus(c, state, stage, error == null ? "" : error);
  }

  /** Send a command to JS: restart-wa | logout | stop | send | send-image.
   *  extra for send: {to, text}; for send-image: {to, path, caption}.
   *  Result appears in status.json lastControl. "stop" exits the Node process. */
  /** Delete a leftover "stop" control from a previous run. Without this,
   *  every new Node start re-reads the old stop and exits ~1s after QR. */
  public static void clearStaleStopControl(Context c) {
    try {
      File f = new File(bridgeDir(c), "control.json");
      if (!f.exists()) return;
      JSONObject j = new JSONObject(readFile(f));
      if ("stop".equals(j.optString("action"))) f.delete();
    } catch (Exception ignored) {}
  }
  public static void sendControl(Context c, String action, JSONObject extra) {
    try {
      bridgeDir(c).mkdirs();
      JSONObject j = extra == null ? new JSONObject() : new JSONObject(extra.toString());
      j.put("id", String.valueOf(System.currentTimeMillis()));
      j.put("action", action);
      writeAtomic(new File(bridgeDir(c), "control.json"), j.toString());
    } catch (Exception ignored) {}
  }

  // Files that must exist for Baileys to have any chance of loading. The
  // old version check only looked at main.js, so an interrupted/partial
  // extraction (or an older trial APK with the same bridge-version) was
  // trusted forever and Node died on a missing module.
  private static final String[] KEY_FILES = {
    "main.js", "local-server.mjs", "relay.mjs", "package.json",
    "node_modules/@whiskeysockets/baileys/lib/index.js",
    "node_modules/@whiskeysockets/baileys/WAProto/index.js",
    "node_modules/baileys-core/package.json",
    "node_modules/pino/package.json",
    "node_modules/ws/index.js",
  };
  private static String missingKeyFile(Context c) {
    for (String rel : KEY_FILES) {
      File f = new File(projectDir(c), rel);
      if (!f.isFile() || f.length() == 0) return rel;
    }
    return null;
  }

  // ---- assets/nodejs-project.zip -> filesDir/nodejs-project (version-checked) ----
  private static void extractProjectIfNeeded(Context c) throws Exception {
    String want = null;
    ZipInputStream zin = new ZipInputStream(c.getAssets().open("nodejs-project.zip"));
    try {
      ZipEntry e;
      while ((e = zin.getNextEntry()) != null) {           // bridge-version.txt is the first entry
        if (e.getName().equals("bridge-version.txt")) { want = readStream(zin).trim(); break; }
      }
    } finally { zin.close(); }
    File marker = new File(projectDir(c), ".bridge-version");
    String missing = missingKeyFile(c);
    if (want != null && marker.exists() && want.equals(readFile(marker).trim()) && missing == null) return;   // already current + complete
    appendBridgeLog(c, "Extracting nodejs-project.zip (want version " + want
        + (missing != null ? ", missing " + missing : "") + ")");
    // Extract beside the live project and swap only after verification:
    // if the process is killed mid-extraction the old project stays usable
    // and the next start simply re-extracts instead of facing a half tree.
    File tmpDir = new File(c.getFilesDir(), "nodejs-project.tmp");
    deleteRecursive(tmpDir);
    if (!tmpDir.mkdirs() && !tmpDir.isDirectory())
      throw new IOException("could not create " + tmpDir);
    zin = new ZipInputStream(c.getAssets().open("nodejs-project.zip"));
    int files = 0;
    try {
      byte[] buf = new byte[65536];
      ZipEntry e;
      String rootPath = tmpDir.getCanonicalPath();
      while ((e = zin.getNextEntry()) != null) {
        File out = new File(tmpDir, e.getName());
        if (!out.getCanonicalPath().startsWith(rootPath)) continue; // zip-slip guard
        if (e.isDirectory()) { out.mkdirs(); continue; }
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        long written = 0;
        FileOutputStream fos = new FileOutputStream(out);
        try {
          int n;
          // != -1, not > 0: a 0-byte read must not silently truncate a file.
          while ((n = zin.read(buf)) != -1) { if (n > 0) { fos.write(buf, 0, n); written += n; } }
        } finally { fos.close(); }
        if (e.getSize() >= 0 && written != e.getSize())
          throw new IOException("extracted size mismatch for " + e.getName() + ": " + written + " != " + e.getSize());
        files++;
        if (files % 400 == 0) writeStatus(c, "extracting", "extracting", ""); // heartbeat for watchdog/UI
      }
    } finally { zin.close(); }
    for (String rel : KEY_FILES) {
      File kf = new File(tmpDir, rel);
      if (!kf.isFile() || kf.length() == 0) throw new IOException("extraction incomplete, missing " + rel + " (" + files + " files extracted)");
    }
    deleteRecursive(projectDir(c));
    if (!tmpDir.renameTo(projectDir(c))) throw new IOException("could not move extracted project into place");
    appendBridgeLog(c, "Extraction complete: " + files + " files, version " + want);
    if (want != null) writeAtomic(marker, want);   // marker last, only after verification
  }

  public static void appendBridgeLog(Context c, String msg) {
    try {
      bridgeDir(c).mkdirs();
      File log = new File(bridgeDir(c), "bridge.log");
      com.example.messenger.LogUtil.trimLogFile(log);
      FileOutputStream fos = new FileOutputStream(log, true);
      fos.write((new java.util.Date().toInstant().toString() + " [java] " + msg + "\n").getBytes("UTF-8"));
      fos.close();
    } catch (Exception ignored) {}
  }

  private static String tail(File f, int maxChars) {
    try {
      if (!f.isFile()) return "";
      long len = f.length();
      int want = (int) Math.min(len, maxChars * 2L);
      byte[] buf = new byte[want];
      RandomAccessFile raf = new RandomAccessFile(f, "r");
      try { raf.seek(len - want); raf.readFully(buf); } finally { raf.close(); }
      String s = new String(buf, "UTF-8");
      return s.length() > maxChars ? s.substring(s.length() - maxChars) : s;
    } catch (Exception e) { return ""; }
  }

  private static void writeStatus(Context c, String state, String stage, String error) {
    try {
      bridgeDir(c).mkdirs();
      JSONObject j = new JSONObject();
      j.put("state", state); j.put("qr", ""); j.put("number", "");
      j.put("error", error == null ? "" : error);
      j.put("stage", stage == null ? "" : stage);
      if (error != null && !error.isEmpty()) j.put("errorAt", System.currentTimeMillis());
      // Log tail readable by the UI even when JS never started (extraction
      // or native-load failure): bridge.log (JS+Java) + node-stdio.log.
      String logTail = tail(new File(bridgeDir(c), "bridge.log"), 3000);
      String stdio = tail(new File(bridgeDir(c), "node-stdio.log"), 1500);
      if (!stdio.isEmpty()) logTail = (logTail + "\n--- node-stdio.log ---\n" + stdio);
      j.put("logTail", logTail.length() > 4096 ? logTail.substring(logTail.length() - 4096) : logTail);
      JSONObject diag = new JSONObject();
      diag.put("nativeLoaded", nativeLoadError == null);
      if (nativeLoadError != null) diag.put("nativeLoadError", nativeLoadError);
      diag.put("pid", android.os.Process.myPid());
      j.put("diag", diag);
      j.put("updatedAt", System.currentTimeMillis());
      writeAtomic(new File(bridgeDir(c), "status.json"), j.toString());
    } catch (Exception ignored) {}
  }
  static void writeAtomic(File f, String s) throws Exception {
    File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
    FileOutputStream fos = new FileOutputStream(tmp);
    fos.write(s.getBytes("UTF-8")); fos.close();
    if (!tmp.renameTo(f)) { fos = new FileOutputStream(f); fos.write(s.getBytes("UTF-8")); fos.close(); tmp.delete(); }
  }
  private static String readFile(File f) throws Exception {
    FileInputStream in = new FileInputStream(f);
    try { return readStream(in); } finally { in.close(); }
  }
  private static String readStream(InputStream in) throws Exception {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    byte[] buf = new byte[8192]; int n;
    while ((n = in.read(buf)) != -1) { if (n > 0) b.write(buf, 0, n); }
    return new String(b.toByteArray(), "UTF-8");
  }
  private static void deleteRecursive(File f) {
    if (f.isDirectory()) { File[] kids = f.listFiles(); if (kids != null) for (File k : kids) deleteRecursive(k); }
    f.delete();
  }
}
