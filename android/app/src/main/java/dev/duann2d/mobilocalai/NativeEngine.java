package dev.duann2d.mobilocalai;

import java.nio.charset.StandardCharsets;

/** The Activity serializes load/generation/unload on one worker; cancellation is thread-safe. */
final class NativeEngine implements AutoCloseable {
    static { System.loadLibrary("mobi_native"); }
    private volatile long handle = create();
    private static native long create();
    private static native void setCancelled(long handle, boolean cancel);
    private static native void destroy(long handle);
    private static native void unloadNative(long handle);
    private static native void loadNative(long handle, byte[] path, int context);
    private static native int countTokensNative(long handle, byte[] prompt);
    private static native byte[] generateNative(long handle, byte[] prompt, int maxTokens, int threads);

    synchronized void cancel() { if (handle != 0) setCancelled(handle, true); }
    synchronized void resetCancel() { if (handle != 0) setCancelled(handle, false); }
    void load(String path, int context) {
        loadNative(handle, path.getBytes(StandardCharsets.UTF_8), context);
    }
    int countTokens(String prompt) {
        return countTokensNative(handle, prompt.getBytes(StandardCharsets.UTF_8));
    }
    String generate(String prompt, int maxTokens, int threads) {
        byte[] result = generateNative(handle, prompt.getBytes(StandardCharsets.UTF_8), maxTokens, threads);
        return new String(result, StandardCharsets.UTF_8).trim();
    }
    void unload() { unloadNative(handle); }
    @Override public synchronized void close() {
        if (handle != 0) {
            destroy(handle);
            handle = 0;
        }
    }
}
