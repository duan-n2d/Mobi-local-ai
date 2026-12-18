package dev.duann2d.mobilocalai;

import android.content.Context;
import android.os.StatFs;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

final class ModelStore {
    static final class Profile {
        final String key, name, repo, filename, sha256;
        final double sizeGB;
        final int context, minMiB;
        Profile(String key, JSONObject o) throws Exception {
            this.key = key; name = o.getString("name"); repo = o.getString("repo");
            filename = o.getString("file"); sha256 = o.getString("sha256");
            sizeGB = o.getDouble("size_gb"); context = o.getInt("context");
            minMiB = o.getInt("min_available_mib");
        }
        @Override public String toString() { return name + "  ·  " + sizeGB + " GB"; }
        long estimate() { return (long)(sizeGB * 1_000_000_000L); }
        long limit() { return estimate() + 100_000_000L; }
    }
    interface Progress { void update(String message, int percent); }
    final File directory;
    final List<Profile> profiles = new ArrayList<>();

    ModelStore(Context context) throws Exception {
        directory = new File(context.getFilesDir(), "models");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create model directory");
        try (InputStream in = context.getAssets().open("models.json");
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096]; int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            JSONObject catalog = new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
            for (String key : new String[]{"fast", "balanced", "deep"})
                profiles.add(new Profile(key, catalog.getJSONObject(key)));
        }
    }
    File file(Profile p) { return new File(directory, p.filename); }
    boolean downloaded(Profile p) {
        File file = file(p);
        if (!file.isFile()) return false;
        try (InputStream in = new FileInputStream(file)) {
            return in.read() == 'G' && in.read() == 'G' && in.read() == 'U' && in.read() == 'F';
        } catch (IOException e) { return false; }
    }
    private void check(AtomicBoolean cancel) throws InterruptedIOException {
        if (cancel.get()) throw new InterruptedIOException("Cancelled");
    }
    void verify(File file, Profile p, AtomicBoolean cancel, Progress progress) throws Exception {
        if (!file.isFile()) throw new IOException("Model is not downloaded");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long total = 0, last = 0, len = file.length();
        try (InputStream in = new BufferedInputStream(new FileInputStream(file), 512 * 1024)) {
            byte[] buffer = new byte[512 * 1024]; int n;
            while ((n = in.read(buffer)) != -1) {
                check(cancel); digest.update(buffer, 0, n); total += n;
                if (System.currentTimeMillis() - last > 350) {
                    progress.update("Verifying SHA-256", (int)(total * 100 / Math.max(1, len)));
                    last = System.currentTimeMillis();
                }
            }
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
        if (!p.sha256.equals(hex.toString())) throw new SecurityException("Model SHA-256 mismatch. Remove the corrupt model and download again.");
        check(cancel);
    }

    void download(Profile p, AtomicBoolean cancel, Progress progress) throws Exception {
        File target = file(p);
        if (target.exists()) {
            verify(target, p, cancel, progress);
            return;
        }
        File partial = new File(directory, p.filename + ".part");
        long offset = partial.exists() ? partial.length() : 0;
        if (offset > p.limit()) throw new IOException("Partial download exceeds the expected size; remove it and retry.");
        if (new StatFs(directory.getAbsolutePath()).getAvailableBytes() < Math.max(0, p.limit() - offset) + 128L * 1024 * 1024)
            throw new IOException("Not enough free storage to download this model.");
        check(cancel);
        // If cancellation occurred after all bytes arrived, verify locally before attempting resume.
        if (offset >= p.estimate() - 10_000_000 && offset <= p.limit() && partial.exists()) {
            try {
                verify(partial, p, cancel, progress);
                if (!partial.renameTo(target)) throw new IOException("Could not finalize model file.");
                return;
            } catch (SecurityException incomplete) { /* resume or re-download below */ }
        }
        URL source = new URL("https://huggingface.co/" + p.repo + "/resolve/main/" + p.filename);
        HttpURLConnection connection = (HttpURLConnection) source.openConnection();
        try {
            connection.setConnectTimeout(30_000);
            connection.setReadTimeout(30_000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
            int code = connection.getResponseCode();
            if (!"https".equals(connection.getURL().getProtocol())) throw new SecurityException("HTTPS required");
            if (code == 416) throw new IOException("Partial download no longer matches source; remove partial and retry.");
            if (code != 200 && code != 206) throw new IOException("Download HTTP " + code);
            if (code == 200) offset = 0;  // server ignored Range: restart safely
            if (code == 206) {
                String range = connection.getHeaderField("Content-Range");
                if (range == null || !range.startsWith("bytes " + offset + "-"))
                    throw new IOException("Unexpected download range");
            }
            long total = offset, last = 0;
            try (InputStream in = new BufferedInputStream(connection.getInputStream(), 256 * 1024);
                 FileOutputStream out = new FileOutputStream(partial, offset > 0)) {
                byte[] chunk = new byte[256 * 1024]; int n;
                while ((n = in.read(chunk)) != -1) {
                    check(cancel);
                    total += n;
                    if (total > p.limit()) throw new IOException("Download exceeds catalog size");
                    out.write(chunk, 0, n);
                    if (System.currentTimeMillis() - last > 350) {
                        progress.update("Downloading  " + String.format(java.util.Locale.ROOT, "%.2f GB", total / 1e9),
                                (int)Math.min(99, total * 100 / p.estimate()));
                        last = System.currentTimeMillis();
                    }
                }
                out.getFD().sync();
            }
        } finally { connection.disconnect(); }
        try {
            verify(partial, p, cancel, progress);
        } catch (SecurityException bad) {
            partial.delete();
            throw bad;
        }
        if (!partial.renameTo(target)) throw new IOException("Could not finalize model file.");
        progress.update("Model verified and available offline", 100);
    }
    void remove(Profile p) throws IOException {
        File target = file(p), partial = new File(directory, p.filename + ".part");
        if ((target.exists() && !target.delete()) || (partial.exists() && !partial.delete()))
            throw new IOException("Could not delete selected model");
    }
}
