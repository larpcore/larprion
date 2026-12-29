package com.orion.emu.widget;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;

/**
 * Captures DirectAudio (and any in-process AAudio) game sound over an AF_UNIX socket fed by libaudiotap.so (LD_PRELOAD).
 * Supplies raw 48 kHz 16-bit stereo PCM to GameRecorder.
 */
public class DirectAudioTap implements GameRecorder.AudioTap {
    private static final String TAG = "DirectAudioTap";
    private static boolean nativeAvailable;

    static {
        try {
            System.loadLibrary("orion");
            nativeAvailable = true;
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "native library not loaded: " + e);
        }
    }

    private static native long nativeOpenSocketTap(String socketPath);
    private static native int nativeReadSocketTap(long handle, byte[] buffer, int length);
    private static native void nativeCloseSocketTap(long handle);
    private static native String nativeLastError();

    private final File socketFile;
    private volatile String lastError = "";
    private Session session;

    public DirectAudioTap(File socketFile) {
        this.socketFile = socketFile;
    }

    @Override
    public String getLastTapError() {
        return lastError;
    }

    private static final class Session {
        final long handle;
        final RingInput ring = new RingInput();
        volatile boolean stopped;
        Thread thread;

        Session(long handle) {
            this.handle = handle;
        }
    }

    /** The newest 64 KB of sound; when the reader falls behind, the oldest is dropped (always in whole 4-byte frames). */
    private static final class RingInput extends InputStream {
        private final byte[] buf = new byte[1 << 16];
        private int head, size;
        private boolean closed;

        synchronized void push(byte[] data, int length) {
            if (closed) return;
            int over = size + length - buf.length;
            if (over > 0) {
                over = (over + 3) & ~3;
                head = (head + over) % buf.length;
                size -= over;
            }
            int tail = (head + size) % buf.length;
            int first = Math.min(length, buf.length - tail);
            System.arraycopy(data, 0, buf, tail, first);
            System.arraycopy(data, first, buf, 0, length - first);
            size += length;
            notifyAll();
        }

        @Override
        public synchronized int available() {
            return size;
        }

        @Override
        public synchronized int read(byte[] out, int off, int len) throws IOException {
            while (size == 0 && !closed) {
                try {
                    wait(100);
                } catch (InterruptedException e) {
                    throw new InterruptedIOException();
                }
            }
            if (size == 0) return -1;
            int n = Math.min(len, size);
            int first = Math.min(n, buf.length - head);
            System.arraycopy(buf, head, out, off, first);
            System.arraycopy(buf, 0, out, off + first, n - first);
            head = (head + n) % buf.length;
            size -= n;
            return n;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public synchronized void close() {
            closed = true;
            notifyAll();
        }
    }

    @Override
    public synchronized InputStream openRecordingTap() {
        stopRecordingTap();
        lastError = "";
        if (!nativeAvailable) {
            lastError = "the native sound tap is not loaded";
            return null;
        }
        File parent = socketFile.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        long handle = nativeOpenSocketTap(socketFile.getAbsolutePath());
        if (handle == 0) {
            lastError = nativeLastError();
            return null;
        }
        final Session s = new Session(handle);
        s.thread = new Thread(() -> {
            byte[] chunk = new byte[4096];
            int carry = 0;
            boolean logged = false;
            while (!s.stopped) {
                int n = nativeReadSocketTap(s.handle, chunk, chunk.length - carry);
                if (n <= 0) {
                    if (!s.stopped) Log.w(TAG, "DirectAudio tap ended");
                    break;
                }
                if (!logged) {
                    logged = true;
                    Log.i(TAG, "first tap chunk: " + n + " bytes");
                }
                int total = carry + n;
                int aligned = total & ~3;
                if (aligned > 0) {
                    s.ring.push(chunk, aligned);
                }
                carry = total - aligned;
                if (carry > 0) {
                    System.arraycopy(chunk, aligned, chunk, 0, carry);
                }
            }
        }, "DirectAudioTap");
        s.thread.setDaemon(true);
        s.thread.start();
        session = s;
        return s.ring;
    }

    @Override
    public synchronized void stopRecordingTap() {
        Session s = session;
        session = null;
        if (s == null) return;
        s.stopped = true;
        nativeCloseSocketTap(s.handle);
        try {
            s.thread.join(400);
        } catch (InterruptedException ignored) {
        }
        s.ring.close();
    }
}
