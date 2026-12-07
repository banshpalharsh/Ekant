package dev.banshpal.localmind.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import dev.banshpal.localmind.core.files.Chunker;
import dev.banshpal.localmind.core.files.DocumentReader;
import dev.banshpal.localmind.core.files.PdfText;

/** Runs every generated document through DocumentReader and checks the expected phrases. */
public class FilesTest {
    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]);
        JSONObject exp = new JSONObject(new String(Files.readAllBytes(new File(dir, "expected.json").toPath()), "UTF-8"));
        int fail = 0, pass = 0;
        for (String key : exp.keySet()) {
            JSONObject e = exp.getJSONObject(key);
            String file = e.optString("file", key);
            byte[] data = Files.readAllBytes(new File(dir, file).toPath());
            String expect = e.optString("expect", "text");
            long t0 = System.nanoTime();
            try {
                DocumentReader.Doc d = DocumentReader.read(file, null, data, e.optString("password", ""));
                long ms = (System.nanoTime() - t0) / 1_000_000;
                if (expect.equals("password")) {
                    System.out.println("FAIL  " + key + ": expected password error");
                    fail++;
                    continue;
                }
                if (expect.equals("scanned")) {
                    boolean ok = d.scanned;
                    System.out.println((ok ? "PASS  " : "FAIL  ") + key + ": scanned=" + d.scanned + " pages=" + d.pages);
                    if (ok) pass++; else fail++;
                    continue;
                }
                String norm = d.text.replaceAll("[ ]+", " ");
                StringBuilder missing = new StringBuilder();
                JSONArray ph = e.getJSONArray("phrases");
                for (int i = 0; i < ph.length(); i++) {
                    if (!norm.contains(ph.getString(i))) missing.append(" [").append(ph.getString(i)).append("]");
                }
                JSONArray ab = e.optJSONArray("absent");
                if (ab != null) for (int i = 0; i < ab.length(); i++) if (norm.contains(ab.getString(i))) missing.append(" unexpected[").append(ab.getString(i)).append("]");
                if (missing.length() == 0) {
                    pass++;
                    System.out.println("PASS  " + key + " (" + d.kind + ", " + d.pages + " pages, " + d.text.length() + " chars, " + ms + " ms)");
                } else {
                    fail++;
                    System.out.println("FAIL  " + key + " missing:" + missing + "\n----- got -----\n" + d.text + "\n---------------");
                }
            } catch (PdfText.PasswordRequiredException pe) {
                boolean ok = expect.equals("password");
                System.out.println((ok ? "PASS  " : "FAIL  ") + key + ": password required");
                if (ok) pass++; else fail++;
            } catch (Exception ex) {
                fail++;
                System.out.println("FAIL  " + key + ": " + ex);
                ex.printStackTrace(System.out);
            }
        }
        // chunker
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 400; i++) big.append("Paragraph ").append(i).append(" talks about local models on phones and why prefill speed matters.\n\n");
        List<String> chunks = Chunker.split(big.toString(), 1000);
        boolean chunkOk = chunks.size() >= 3;
        for (String c : chunks) chunkOk &= Chunker.tokens(c) <= 1100;
        chunkOk &= String.join("\n\n", chunks).replaceAll("\\s+", " ").trim().equals(big.toString().replaceAll("\\s+", " ").trim());
        System.out.println((chunkOk ? "PASS  " : "FAIL  ") + "chunker: " + chunks.size() + " chunks, lossless");
        if (chunkOk) pass++; else fail++;
        System.out.println("\n" + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
