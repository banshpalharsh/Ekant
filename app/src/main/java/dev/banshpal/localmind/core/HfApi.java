package dev.banshpal.localmind.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Hugging Face Hub public API: search GGUF repos and list their files. */
public final class HfApi {
    private HfApi() {}

    public static final String BASE = "https://huggingface.co";
    private static final Pattern SPLIT = Pattern.compile("(?i).*-(\\d{5})-of-(\\d{5})\\.gguf$");

    public static final class Repo {
        public String id;
        public long downloads;
        public long likes;
        public String task;
    }

    public static final class FileEntry {
        public String repo;
        public String path;
        public long size;
        public boolean mmproj;
        public boolean splitPart;
        public boolean firstSplit;

        public String fileName() {
            int i = path.lastIndexOf('/');
            return i >= 0 ? path.substring(i + 1) : path;
        }

        public String url() {
            return resolveUrl(repo, path);
        }
    }

    public static List<Repo> search(String query, String token) throws IOException, JSONException {
        String q = URLEncoder.encode(query.trim(), "UTF-8");
        String url = BASE + "/api/models?search=" + q + "&filter=gguf&sort=downloads&direction=-1&limit=30";
        JSONArray arr = new JSONArray(get(url, token));
        List<Repo> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Repo r = new Repo();
            r.id = o.optString("id", o.optString("modelId"));
            r.downloads = o.optLong("downloads");
            r.likes = o.optLong("likes");
            r.task = o.optString("pipeline_tag", "");
            if (!r.id.isEmpty()) out.add(r);
        }
        return out;
    }

    public static List<FileEntry> listGguf(String repo, String token) throws IOException, JSONException {
        String url = BASE + "/api/models/" + encodePath(repo) + "/tree/main?recursive=true";
        JSONArray arr = new JSONArray(get(url, token));
        List<FileEntry> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (!"file".equals(o.optString("type"))) continue;
            String path = o.optString("path");
            if (!path.toLowerCase(java.util.Locale.US).endsWith(".gguf")) continue;
            FileEntry f = new FileEntry();
            f.repo = repo;
            f.path = path;
            JSONObject lfs = o.optJSONObject("lfs");
            f.size = lfs != null ? lfs.optLong("size", o.optLong("size")) : o.optLong("size");
            String lower = f.fileName().toLowerCase(java.util.Locale.US);
            f.mmproj = lower.contains("mmproj");
            java.util.regex.Matcher m = SPLIT.matcher(f.fileName());
            if (m.matches()) {
                f.splitPart = true;
                f.firstSplit = "00001".equals(m.group(1));
            }
            out.add(f);
        }
        out.sort((a, b) -> Long.compare(a.size, b.size));
        return out;
    }

    public static String resolveUrl(String repo, String path) {
        return BASE + "/" + encodePath(repo) + "/resolve/main/" + encodePath(path) + "?download=true";
    }

    static String encodePath(String path) {
        StringBuilder sb = new StringBuilder();
        for (String seg : path.split("/")) {
            if (sb.length() > 0) sb.append('/');
            try {
                sb.append(URLEncoder.encode(seg, "UTF-8").replace("+", "%20"));
            } catch (java.io.UnsupportedEncodingException e) {
                throw new IllegalStateException(e);
            }
        }
        return sb.toString();
    }

    static String get(String url, String token) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "LocalMind-Android/1.0");
        if (token != null && !token.trim().isEmpty()) {
            c.setRequestProperty("Authorization", "Bearer " + token.trim());
        }
        try {
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = in == null ? "" : readAll(in);
            if (code == 401 || code == 403) {
                throw new IOException("Hugging Face says this repo is gated or private (HTTP " + code
                        + "). Accept the license on huggingface.co and add your HF token in Device → Settings.");
            }
            if (code == 404) throw new IOException("Not found on Hugging Face (HTTP 404)");
            if (code >= 400) throw new IOException("Hugging Face error HTTP " + code);
            return body;
        } finally {
            c.disconnect();
        }
    }

    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) bos.write(b, 0, n);
        in.close();
        return bos.toString("UTF-8");
    }
}
