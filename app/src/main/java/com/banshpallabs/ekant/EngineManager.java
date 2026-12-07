package com.banshpallabs.ekant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.banshpallabs.ekant.core.GgufInfo;
import com.banshpallabs.ekant.core.LlamaClient;
import com.banshpallabs.ekant.core.MemoryPlanner;
import com.banshpallabs.ekant.core.Preset;

/**
 * Runs llama.cpp's llama-server as a child process and manages its life cycle.
 *
 * Why a separate process instead of JNI:
 *  - a native crash or out-of-memory kill takes down only the engine, never the app;
 *  - llama-server already has prompt caching, KV snapshots, context shift, chat templates
 *    and an OpenAI-compatible API, so the same engine can serve other devices on the LAN.
 *
 * The binary ships as lib/arm64-v8a/libllama_server.so. Android extracts it to
 * nativeLibraryDir, the one app location where executing a file is allowed (W^X policy).
 */
public final class EngineManager {
    public enum State { STOPPED, LOADING, READY, ERROR }

    public interface Listener {
        void onEngineState(State state, String message);
    }

    private static EngineManager instance;

    public static synchronized EngineManager get(Context ctx) {
        if (instance == null) instance = new EngineManager(ctx.getApplicationContext());
        return instance;
    }

    public static final String EXE = "libllama_server.so";
    public static final int LAN_PORT = 8080;

    private final Context app;
    private final Prefs prefs;
    private final DeviceProfile device;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ArrayDeque<String> log = new ArrayDeque<>();

    private volatile State state = State.STOPPED;
    private volatile String message = "No model loaded";
    private volatile Process process;
    private volatile LlamaClient client;
    private volatile int generation;

    // what is loaded
    private volatile File modelFile;
    private volatile GgufInfo modelInfo;
    private volatile Preset loadedPreset;
    private volatile String loadedSystemPrompt;
    private volatile int ctx;
    private volatile int threads;
    private volatile int port;
    private volatile boolean lan;
    private volatile String snapshotName;
    private volatile boolean snapshotOnDisk;
    private volatile long loadMillis;
    private volatile File adapter;
    private volatile boolean vision;
    private volatile boolean audio;

    private EngineManager(Context app) {
        this.app = app;
        this.prefs = new Prefs(app);
        this.device = DeviceProfile.read(app);
    }

    public DeviceProfile device() { return device; }
    public State state() { return state; }
    public String message() { return message; }
    public LlamaClient client() { return client; }
    public File modelFile() { return modelFile; }
    public GgufInfo modelInfo() { return modelInfo; }
    public Preset loadedPreset() { return loadedPreset; }
    public int ctx() { return ctx; }
    public int threads() { return threads; }
    public int port() { return port; }
    public boolean lan() { return lan; }
    public long loadMillis() { return loadMillis; }
    /** True when the loaded model + adapter accept images (from the engine's /props). */
    public boolean vision() { return state == State.READY && vision; }
    public boolean audio() { return state == State.READY && audio; }
    public File adapter() { return adapter; }

    public void addListener(Listener l) {
        listeners.addIfAbsent(l);
        l.onEngineState(state, message);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public File exe() {
        return new File(app.getApplicationInfo().nativeLibraryDir, EXE);
    }

    public boolean engineBundled() {
        return exe().isFile();
    }

    /** Planned context for a model with the current settings. */
    public int planContext(File f, GgufInfo info, Preset p) {
        int override = prefs.ctxOverride();
        if (override > 0) {
            int cap = info != null && info.contextLength > 0 ? (int) Math.min(override, info.contextLength) : override;
            return Math.max(512, cap);
        }
        return MemoryPlanner.bestContext(weightBytes(f), info, p.ctx, device.totalRam, prefs.kvQuant());
    }

    /** Model file + its adapter (if it will be loaded): the memory the weights take. */
    public long weightBytes(File f) {
        File mm = prefs.loadAdapters() ? new ModelStore(app).mmprojFor(f) : null;
        return f.length() + (mm == null ? 0 : mm.length());
    }

    public int planThreads() {
        return prefs.threads() > 0 ? prefs.threads() : device.recommendedThreads;
    }

    public void load(File model, GgufInfo info, Preset preset) {
        final int gen = ++generation;
        setState(State.LOADING, "Starting engine…");
        worker.execute(() -> doLoad(gen, model, info, preset, prefs.kvQuant()));
    }

    public void stop() {
        ++generation;
        worker.execute(() -> {
            stopProcess();
            setState(State.STOPPED, "No model loaded");
            modelFile = null;
            modelInfo = null;
        });
    }

    /** True if the loaded engine must restart for this preset (context size differs). */
    public boolean needsReload(Preset p) {
        if (state != State.READY || modelFile == null) return false;
        return planContext(modelFile, modelInfo, p) != ctx;
    }

    private void doLoad(int gen, File model, GgufInfo info, Preset preset, boolean kvq) {
        stopProcess();
        killStale();
        clearLog();
        if (gen != generation) return;
        if (!engineBundled()) {
            setState(State.ERROR, "Engine binary missing from this APK (" + EXE + "). Build the APK with the GitHub Actions workflow, which compiles llama.cpp for arm64.");
            return;
        }
        if (!model.isFile()) {
            setState(State.ERROR, "Model file not found: " + model.getName());
            return;
        }
        modelFile = model;
        modelInfo = info;
        loadedPreset = preset;
        loadedSystemPrompt = prefs.effectiveSystemPrompt(preset);
        ctx = planContext(model, info, preset);
        threads = planThreads();
        lan = prefs.lanServer();
        try {
            port = lan ? (portFree(LAN_PORT) ? LAN_PORT : freePort()) : freePort();
        } catch (IOException e) {
            setState(State.ERROR, "No free network port: " + e.getMessage());
            return;
        }

        File slots = new File(app.getFilesDir(), "slots");
        slots.mkdirs();
        // The sh wrapper prints the PID and then exec()s, so the engine keeps that PID. This lets
        // a fresh app process kill an engine orphaned by a crash, without hidden-API reflection.
        List<String> cmd = new ArrayList<>(Arrays.asList(
                "/system/bin/sh", "-c", "echo PID:$$; exec \"$0\" \"$@\"",
                exe().getAbsolutePath(),
                "-m", model.getAbsolutePath(),
                "--host", lan ? "0.0.0.0" : "127.0.0.1",
                "--port", String.valueOf(port),
                "-c", String.valueOf(ctx),
                "-t", String.valueOf(threads),
                "-tb", String.valueOf(threads),
                "-b", "512",
                "-ub", "512",
                "-np", "1",
                "--jinja",
                "--context-shift",
                "--cache-reuse", "256",
                "--slot-save-path", slots.getAbsolutePath() + "/",
                "-a", info != null ? info.displayName(model.getName()) : model.getName()
        ));
        if (kvq) {
            cmd.addAll(Arrays.asList("-fa", "on", "-ctk", "q8_0", "-ctv", "q8_0"));
        } else {
            cmd.addAll(Arrays.asList("-fa", "auto"));
        }
        if (lan) {
            cmd.addAll(Arrays.asList("--api-key", prefs.apiKey()));
        } else {
            cmd.add("--no-webui");
        }
        adapter = prefs.loadAdapters() ? new ModelStore(app).mmprojFor(model) : null;
        vision = false;
        audio = false;
        if (adapter != null) {
            // Multimodal adapter: lets the model see images / hear audio. Images are sent as
            // base64 data URIs, so no --media-path is needed.
            cmd.addAll(Arrays.asList("--mmproj", adapter.getAbsolutePath()));
        }

        appendLog("$ " + android.text.TextUtils.join(" ", cmd));
        long t0 = System.currentTimeMillis();
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(app.getFilesDir());
            pb.redirectErrorStream(true);
            String libDir = app.getApplicationInfo().nativeLibraryDir;
            pb.environment().put("LD_LIBRARY_PATH", libDir);
            pb.environment().put("HOME", app.getFilesDir().getAbsolutePath());
            pb.environment().put("TMPDIR", app.getCacheDir().getAbsolutePath());
            process = pb.start();
        } catch (IOException e) {
            setState(State.ERROR, "Could not start engine: " + e.getMessage());
            return;
        }
        final Process p = process;
        Thread pump = new Thread(() -> pumpLog(p), "engine-log");
        pump.setDaemon(true);
        pump.start();

        client = new LlamaClient("127.0.0.1", port, lan ? prefs.apiKey() : null);
        setState(State.LOADING, "Loading " + model.getName() + " · ctx " + ctx + " · " + threads + " threads");

        long deadline = System.currentTimeMillis() + 10 * 60 * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (gen != generation) return;
            if (!alive(p)) {
                if (kvq && logText(80).contains("does not divide")) {
                    // Unusual head size: quantized KV cache is not possible for this model.
                    appendLog("retrying with f16 KV cache");
                    doLoad(gen, model, info, preset, false);
                    return;
                }
                setState(State.ERROR, explainExit(p));
                return;
            }
            if (client.health()) break;
            sleep(300);
        }
        if (!client.health()) {
            stopProcess();
            setState(State.ERROR, "Engine did not become ready in time.");
            return;
        }
        loadMillis = System.currentTimeMillis() - t0;
        prefs.lastModel(model.getAbsolutePath());

        String note = kvq ? "" : " · f16 KV cache";
        try {
            org.json.JSONObject mod = client.props().optJSONObject("modalities");
            if (mod != null) {
                vision = mod.optBoolean("vision");
                audio = mod.optBoolean("audio");
            }
        } catch (Exception e) {
            appendLog("props failed: " + e.getMessage());
        }
        if (vision || audio) note += " · can read " + (vision ? "images" : "") + (vision && audio ? " + " : "") + (audio ? "audio" : "");
        if (prefs.snapshots()) {
            snapshotName = snapshotKey(model, preset, loadedSystemPrompt, ctx, kvq);
            File snap = new File(slots, snapshotName);
            snapshotOnDisk = snap.isFile();
            if (snapshotOnDisk) {
                try {
                    org.json.JSONObject r = client.slotRestore(snapshotName);
                    int n = r.optInt("n_restored", 0);
                    note = " · ♻ prompt snapshot restored (" + n + " tokens)";
                } catch (Exception e) {
                    appendLog("snapshot restore failed: " + e.getMessage());
                    snap.delete();
                    snapshotOnDisk = false;
                }
            }
        } else {
            snapshotName = null;
            snapshotOnDisk = false;
        }
        setState(State.READY, String.format(Locale.US, "Ready in %.1fs%s", loadMillis / 1000.0, note));
    }

    /**
     * After the first reply of a session, save the KV cache. Next time this model + preset +
     * system prompt is loaded, the system prompt is restored from disk instead of recomputed.
     */
    public void maybeSaveSnapshot(Preset preset, String systemPrompt) {
        final String name = snapshotName;
        final LlamaClient c = client;
        if (name == null || c == null || snapshotOnDisk || state != State.READY) return;
        if (preset != loadedPreset || !systemPrompt.equals(loadedSystemPrompt)) return;
        snapshotOnDisk = true;
        worker.execute(() -> {
            try {
                c.slotSave(name);
                appendLog("prompt snapshot saved: " + name);
                pruneSnapshots();
            } catch (Exception e) {
                snapshotOnDisk = false;
                appendLog("snapshot save failed: " + e.getMessage());
            }
        });
    }

    public void forgetSnapshots(File model) {
        File[] files = new File(app.getFilesDir(), "slots").listFiles();
        if (files == null) return;
        String prefix = "snap_" + shortHash(model.getName()) + "_";
        for (File f : files) if (f.getName().startsWith(prefix)) f.delete();
    }

    private void pruneSnapshots() {
        File[] files = new File(app.getFilesDir(), "slots").listFiles();
        if (files == null || files.length <= 12) return;
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = 12; i < files.length; i++) files[i].delete();
    }

    private static String snapshotKey(File model, Preset p, String sys, int ctx, boolean kvq) {
        String raw = model.getName() + "|" + model.length() + "|" + p.id + "|" + sys + "|" + ctx + "|" + kvq;
        return "snap_" + shortHash(model.getName()) + "_" + shortHash(raw) + ".bin";
    }

    private static String shortHash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    // ---- LAN -------------------------------------------------------------------------------

    public List<String> lanUrls() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        out.add("http://" + a.getHostAddress() + ":" + port);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ---- logs ------------------------------------------------------------------------------

    public synchronized String logText(int lastLines) {
        List<String> l = new ArrayList<>(log);
        int from = Math.max(0, l.size() - lastLines);
        return android.text.TextUtils.join("\n", l.subList(from, l.size()));
    }

    private synchronized void clearLog() {
        log.clear();
    }

    private synchronized void appendLog(String line) {
        log.addLast(line);
        while (log.size() > 500) log.removeFirst();
    }

    private void pumpLog(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("PID:")) {
                    try {
                        prefs.enginePid(Integer.parseInt(line.substring(4).trim()));
                    } catch (NumberFormatException ignored) {
                    }
                    continue;
                }
                appendLog(line);
                if (state == State.LOADING && (line.contains("load_tensors") || line.contains("llama_context")
                        || line.contains("loading model") || line.contains("warming up"))) {
                    String s = line.length() > 90 ? line.substring(0, 90) + "…" : line;
                    setState(State.LOADING, s.trim());
                }
            }
        } catch (IOException ignored) {
        }
    }

    private String explainExit(Process p) {
        int code;
        try {
            code = p.exitValue();
        } catch (IllegalThreadStateException e) {
            code = -1;
        }
        String tail = logText(40).toLowerCase(Locale.US);
        if (code == 137 || code == 9 || code == 128 + 9) {
            return "Android killed the engine (out of memory). Pick a smaller model or a smaller context in Device → Settings.";
        }
        if (tail.contains("unknown model architecture") || tail.contains("unknown architecture")) {
            return "This llama.cpp build does not support this model's architecture yet.";
        }
        if (tail.contains("failed to allocate") || tail.contains("out of memory") || tail.contains("bad_alloc")) {
            return "Not enough memory for this model + context. Lower the context or pick a smaller quant.";
        }
        if (adapter != null && (tail.contains("mmproj") || tail.contains("clip_") || tail.contains("mtmd"))
                && (tail.contains("fail") || tail.contains("error"))) {
            return "The image/audio adapter does not match this model. Remove the adapter in Models, or turn off adapters in Settings.";
        }
        if (tail.contains("failed to load model") || tail.contains("error loading model")) {
            return "The engine could not read this model file (corrupt or unsupported GGUF). See the engine log.";
        }
        if (tail.contains("permission denied")) {
            return "Android blocked the engine binary (permission denied). Reinstall the APK built by the workflow.";
        }
        if (tail.contains("cannot locate symbol") || tail.contains("library") && tail.contains("not found")) {
            return "Engine libraries missing from the APK. Rebuild with the workflow.";
        }
        return "Engine stopped (exit " + code + "). See the engine log in Device.";
    }

    // ---- process helpers -------------------------------------------------------------------

    private void stopProcess() {
        Process p = process;
        process = null;
        client = null;
        if (p != null) {
            p.destroy();
            for (int i = 0; i < 20 && alive(p); i++) sleep(100);
            if (alive(p) && android.os.Build.VERSION.SDK_INT >= 26) p.destroyForcibly();
        }
        prefs.enginePid(-1);
    }

    /** Kills an engine left over from a previous app process (same uid only). */
    private void killStale() {
        int pid = prefs.enginePid();
        if (pid <= 0 || pid == android.os.Process.myPid()) return;
        try {
            String cmdline = new String(java.nio.file.Files.readAllBytes(new File("/proc/" + pid + "/cmdline").toPath()),
                    StandardCharsets.UTF_8);
            if (cmdline.contains(EXE)) android.os.Process.killProcess(pid);
        } catch (Exception ignored) {
        }
        prefs.enginePid(-1);
    }

    private static boolean alive(Process p) {
        try {
            p.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return s.getLocalPort();
        }
    }

    private static boolean portFree(int port) {
        try (ServerSocket s = new ServerSocket(port)) {
            return s.isBound();
        } catch (IOException e) {
            return false;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private void setState(State s, String msg) {
        state = s;
        message = msg;
        appendLog("[state] " + s + ": " + msg);
        main.post(() -> {
            for (Listener l : listeners) l.onEngineState(s, msg);
        });
    }
}
