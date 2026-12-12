package com.appinfomanager.root;

import android.content.Context;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manages a persistent su + app_process64 RootBridgeMain daemon process.
 */
public class RootClient {
    private static RootClient instance;

    private final String apkPath;
    private Process process;
    private BufferedWriter writer;
    private BufferedReader reader;
    private final AtomicInteger reqSeq = new AtomicInteger(1);
    private boolean available = false;
    private String lastError = "";

    private RootClient(String apkPath) {
        this.apkPath = apkPath;
    }

    public static synchronized RootClient get(Context ctx) {
        if (instance == null) {
            instance = new RootClient(ctx.getApplicationInfo().sourceDir);
        }
        return instance;
    }

    public synchronized boolean isAvailable() {
        return available;
    }

    public synchronized String getLastError() {
        return lastError;
    }

    public synchronized boolean ensureStarted() {
        if (process != null && process.isAlive() && available) {
            return true;
        }
        closeQuietly();
        try {
            String cmd = "CLASSPATH=" + apkPath + " app_process64 /system/bin com.appinfomanager.root.RootBridgeMain";
            process = new ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(false)
                .start();
            writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), "UTF-8"));
            reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));

            String line;
            while ((line = reader.readLine()) != null) {
                if ("READY".equals(line.trim())) {
                    available = true;
                    lastError = "";
                    return true;
                }
            }
            lastError = readStderr();
            if (lastError.isEmpty()) lastError = "Root bridge exited before READY";
            closeQuietly();
            return false;
        } catch (Throwable t) {
            lastError = t.getMessage() != null ? t.getMessage() : t.toString();
            closeQuietly();
            return false;
        }
    }

    private String readStderr() {
        try {
            if (process == null) return "";
            BufferedReader err = new BufferedReader(new InputStreamReader(process.getErrorStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String l;
            int count = 0;
            while (err.ready() && (l = err.readLine()) != null && count < 8) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(l);
                count++;
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public synchronized List<String> send(String... args) throws IOException {
        if (!ensureStarted()) {
            throw new IOException("Root unavailable: " + lastError);
        }
        String id = String.valueOf(reqSeq.getAndIncrement());
        StringBuilder sb = new StringBuilder(id);
        for (String a : args) {
            sb.append('\t').append(a == null ? "" : a.replace('\t', ' ').replace('\n', ' '));
        }
        try {
            writer.write(sb.toString());
            writer.newLine();
            writer.flush();

            String beginMarker = "BEGIN " + id;
            String endOk = "END " + id + " OK";
            String endErr = "END " + id + " ERR";

            List<String> lines = new ArrayList<>();
            boolean inFrame = false;
            String errMsg = null;
            String line;
            while ((line = reader.readLine()) != null) {
                if (!inFrame) {
                    if (beginMarker.equals(line)) {
                        inFrame = true;
                    }
                    continue;
                }
                if (endOk.equals(line)) {
                    return lines;
                }
                if (endErr.equals(line)) {
                    throw new IOException(errMsg != null ? errMsg : "Command failed");
                }
                if (line.startsWith("ERR ")) {
                    errMsg = line.substring(4);
                } else {
                    lines.add(line);
                }
            }
            closeQuietly();
            throw new IOException("Root bridge stream closed unexpectedly");
        } catch (IOException e) {
            if (process == null || !process.isAlive()) {
                closeQuietly();
            }
            throw e;
        }
    }

    public void grantSelfUsageStats(String pkg, int uid) {
        try {
            send("GRANT_SELF", pkg, String.valueOf(uid));
        } catch (Throwable ignored) {}
    }

    public void setNotif(String pkg, int uid, boolean enabled) throws IOException {
        send("SET_NOTIF", pkg, String.valueOf(uid), enabled ? "1" : "0");
    }

    public void setNetPolicy(int uid, int policy) throws IOException {
        send("SET_NET", String.valueOf(uid), String.valueOf(policy));
    }

    public void setBgMode(String pkg, int uid, int mode) throws IOException {
        send("SET_BG", pkg, String.valueOf(uid), String.valueOf(mode));
    }

    public void setManageUnused(String pkg, int uid, boolean manage) throws IOException {
        send("SET_UNUSED", pkg, String.valueOf(uid), manage ? "1" : "0");
    }

    public void setAppOp(int opCode, int uid, String pkg, int mode) throws IOException {
        send("SET_APPOP", String.valueOf(opCode), String.valueOf(uid), pkg, String.valueOf(mode));
    }

    public void setHidden(String pkg, boolean hidden) throws IOException {
        send("SET_HIDDEN", pkg, hidden ? "1" : "0");
    }

    public void clearCache(String pkg) throws IOException {
        send("CLEAR_CACHE", pkg);
    }

    public String shell(String command) throws IOException {
        List<String> out = send("SHELL", command);
        StringBuilder sb = new StringBuilder();
        for (String l : out) {
            if (l.startsWith("OUT ")) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(l.substring(4));
            }
        }
        return sb.toString();
    }

    public synchronized void closeQuietly() {
        available = false;
        try { if (writer != null) writer.close(); } catch (Throwable ignored) {}
        try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
        try { if (process != null) process.destroy(); } catch (Throwable ignored) {}
        writer = null;
        reader = null;
        process = null;
    }
}
