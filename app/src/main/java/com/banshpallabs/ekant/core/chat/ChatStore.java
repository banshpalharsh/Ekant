package com.banshpallabs.ekant.core.chat;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Chats on disk: &lt;root&gt;/&lt;id&gt;/chat.json plus attachment payload files in the same folder.
 * Writes are atomic (temp file + rename) so a crash never leaves a half-written chat.
 */
public final class ChatStore {
    private final File root;

    public ChatStore(File root) {
        this.root = root;
        root.mkdirs();
    }

    public static final class Summary {
        public String id;
        public String title;
        public String preview;
        public long updated;
        public boolean pinned;
        public int messages;
        public String searchText;
    }

    public Conversation create() {
        Conversation c = new Conversation();
        c.id = Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1296), 36);
        return c;
    }

    public File dir(String id) {
        if (id == null || !id.matches("[a-z0-9]+")) throw new IllegalArgumentException("bad chat id");
        File d = new File(root, id);
        d.mkdirs();
        return d;
    }

    public synchronized void save(Conversation c) throws IOException {
        save(c, true);
    }

    /** Saves without moving the chat to the top of the list (rename, pin). */
    public synchronized void saveMeta(Conversation c) throws IOException {
        save(c, false);
    }

    private void save(Conversation c, boolean touch) throws IOException {
        if (touch) c.updated = System.currentTimeMillis();
        c.autoTitle();
        File d = dir(c.id);
        // persist pending attachment payloads
        int seq = 0;
        for (Conversation.Message m : c.messages) {
            for (Attachment a : m.attachments) {
                seq++;
                if (a.file == null && (a.pendingText != null || a.pendingBytes != null)) {
                    String ext = a.kind == Attachment.Kind.TEXT ? "txt" : a.kind == Attachment.Kind.IMAGE ? "jpg" : a.audioFormat;
                    a.file = "att_" + Long.toString(System.currentTimeMillis(), 36) + "_" + seq + "." + ext;
                    byte[] payload = a.pendingText != null ? a.pendingText.getBytes(StandardCharsets.UTF_8) : a.pendingBytes;
                    writeAtomic(new File(d, a.file), payload);
                    a.pendingText = null;
                    a.pendingBytes = null;
                }
            }
        }
        try {
            writeAtomic(new File(d, "chat.json"), c.toJson().toString().getBytes(StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IOException(e.getMessage());
        }
    }

    public synchronized Conversation load(String id) throws IOException {
        File f = new File(dir(id), "chat.json");
        if (!f.isFile()) throw new IOException("Chat not found");
        try {
            return Conversation.fromJson(new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
        } catch (JSONException e) {
            throw new IOException("Chat file is damaged");
        }
    }

    public synchronized List<Summary> list() {
        List<Summary> out = new ArrayList<>();
        File[] dirs = root.listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            File f = new File(d, "chat.json");
            if (!f.isFile()) continue;
            try {
                Conversation c = Conversation.fromJson(new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
                if (c.messages.isEmpty()) continue;
                Summary s = new Summary();
                s.id = c.id;
                s.title = c.title;
                s.preview = c.preview();
                s.updated = c.updated;
                s.pinned = c.pinned;
                s.messages = c.messages.size();
                StringBuilder all = new StringBuilder(c.title);
                for (Conversation.Message m : c.messages) {
                    all.append('\n').append(m.content);
                    for (Attachment at : m.attachments) all.append('\n').append(at.name);
                }
                s.searchText = all.toString().toLowerCase(Locale.ROOT);
                out.add(s);
            } catch (Exception ignored) {
            }
        }
        out.sort((a, b) -> a.pinned != b.pinned ? (a.pinned ? -1 : 1) : Long.compare(b.updated, a.updated));
        return out;
    }

    public synchronized void rename(String id, String title) throws IOException {
        Conversation c = load(id);
        c.title = title.trim().isEmpty() ? "Untitled chat" : title.trim();
        saveMeta(c);
    }

    public synchronized void delete(String id) {
        deleteTree(new File(root, id));
    }

    public synchronized int deleteAll() {
        File[] dirs = root.listFiles();
        int n = 0;
        if (dirs != null) for (File d : dirs) {
            if (d.isDirectory()) {
                deleteTree(d);
                n++;
            }
        }
        return n;
    }

    public long sizeOnDisk() {
        return treeSize(root);
    }

    public String readText(Conversation c, String file) throws IOException {
        return new String(Files.readAllBytes(new File(dir(c.id), safe(file)).toPath()), StandardCharsets.UTF_8);
    }

    public byte[] readBytes(Conversation c, String file) throws IOException {
        return Files.readAllBytes(new File(dir(c.id), safe(file)).toPath());
    }

    public void writeFile(Conversation c, String file, byte[] data) throws IOException {
        writeAtomic(new File(dir(c.id), safe(file)), data);
    }

    private static String safe(String f) throws IOException {
        if (f == null || f.contains("/") || f.contains("\\") || f.startsWith(".")) throw new IOException("bad attachment path");
        return f;
    }

    static void writeAtomic(File f, byte[] data) throws IOException {
        File tmp = new File(f.getParentFile(), "." + f.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(data);
            o.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            if (!tmp.renameTo(f)) throw new IOException("Could not write " + f.getName());
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static long treeSize(File f) {
        if (f.isFile()) return f.length();
        long n = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) n += treeSize(k);
        return n;
    }
}
