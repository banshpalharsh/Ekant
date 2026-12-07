package com.banshpallabs.ekant;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

import com.banshpallabs.ekant.core.MemoryPlanner;

/** What this phone can do: RAM, CPU clusters, ARM features, best thread count. */
public final class DeviceProfile {
    public long totalRam;
    public long availRam;
    public int cores;
    /** max freq (kHz) -> core count, sorted ascending. */
    public final TreeMap<Long, Integer> clusters = new TreeMap<>();
    public final Set<String> features = new HashSet<>();
    public String soc;
    public String abi;
    public int recommendedThreads;

    public static DeviceProfile read(Context ctx) {
        DeviceProfile p = new DeviceProfile();
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        p.totalRam = mi.totalMem;
        p.availRam = mi.availMem;
        p.cores = Runtime.getRuntime().availableProcessors();
        p.abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?";
        String socName = Build.VERSION.SDK_INT >= 31 ? (Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL) : null;
        p.soc = (socName != null && !socName.trim().isEmpty() && !socName.contains("unknown"))
                ? socName.trim() : Build.HARDWARE;

        int possible = Math.max(p.cores, countCpuDirs());
        for (int i = 0; i < possible; i++) {
            long f = readLong("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (f <= 0) continue;
            Integer c = p.clusters.get(f);
            p.clusters.put(f, c == null ? 1 : c + 1);
        }
        readFeatures(p.features);
        p.recommendedThreads = pickThreads(p);
        return p;
    }

    /**
     * Use only performance cores. Mixing in efficiency cores makes every token wait for the
     * slowest thread, which is why "use all 8 cores" is usually slower on phones.
     */
    static int pickThreads(DeviceProfile p) {
        int counted = 0;
        for (int c : p.clusters.values()) counted += c;
        if (p.clusters.size() >= 2) {
            int little = p.clusters.firstEntry().getValue();
            int fast = counted - little;
            return clamp(fast, 2, 8);
        }
        return clamp(Math.min(p.cores, 4), 1, 8);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public boolean has(String f) {
        return features.contains(f);
    }

    /** The llama.cpp CPU kernel variant ggml will pick at runtime for this CPU. */
    public String kernelTier() {
        if (has("sme") && has("sve2")) return "ARMv9.2 + SME (fastest)";
        if (has("sve2") && has("i8mm")) return "ARMv9 + SVE2 + i8mm";
        if (has("i8mm") && has("asimddp")) return "ARMv8.6 + i8mm (fast int8 matmul)";
        if (has("asimddp") && (has("asimdhp") || has("fphp"))) return "ARMv8.2 + dotprod + fp16";
        if (has("asimddp")) return "ARMv8.2 + dotprod";
        return "ARMv8.0 baseline (older CPU)";
    }

    public String clusterSummary() {
        List<String> parts = new ArrayList<>();
        List<Long> keys = new ArrayList<>(clusters.keySet());
        Collections.reverse(keys);
        for (long k : keys) {
            parts.add(clusters.get(k) + "× " + String.format(Locale.US, "%.2f GHz", k / 1_000_000.0));
        }
        return parts.isEmpty() ? cores + " cores" : android.text.TextUtils.join(" + ", parts);
    }

    public String recommendation() {
        long max = MemoryPlanner.maxComfortableModel(totalRam);
        String size;
        if (max >= 2_400L * MemoryPlanner.MB) size = "3B-4B models (Q4) run well";
        else if (max >= 1_800L * MemoryPlanner.MB) size = "up to 3B models (Q4)";
        else if (max >= 1_000L * MemoryPlanner.MB) size = "1B-1.7B models (Q4)";
        else if (max >= 500L * MemoryPlanner.MB) size = "0.5B-1B models (Q4)";
        else size = "only the tiniest models";
        return size + " · model files up to ~" + MemoryPlanner.human(max);
    }

    private static int countCpuDirs() {
        File[] f = new File("/sys/devices/system/cpu").listFiles();
        int n = 0;
        if (f != null) for (File x : f) if (x.getName().matches("cpu\\d+")) n++;
        return n;
    }

    private static void readFeatures(Set<String> out) {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/cpuinfo"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.toLowerCase(Locale.US).startsWith("features")) {
                    int i = line.indexOf(':');
                    if (i < 0) continue;
                    for (String f : line.substring(i + 1).trim().split("\\s+")) out.add(f.toLowerCase(Locale.US));
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static long readLong(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String s = r.readLine();
            return s == null ? -1 : Long.parseLong(s.trim());
        } catch (IOException | NumberFormatException e) {
            return -1;
        }
    }
}
