package com.zabletmist.musicbridge.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Utilidades de prueba. */
final class TestStreams {
    private TestStreams() {}

    /** Entrega como máximo 1 byte por lectura, como haría un socket fragmentado. */
    static final class OneByteInputStream extends InputStream {
        private final ByteArrayInputStream in;
        OneByteInputStream(byte[] data) { in = new ByteArrayInputStream(data); }
        @Override public int read() { return in.read(); }
        @Override public int read(byte[] b, int off, int len) {
            if (len == 0) return 0;
            return in.read(b, off, 1);
        }
    }

    static byte[] frame(Message m) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MessageStreams.write(out, m);
        return out.toByteArray();
    }

    static byte[] header(int length) {
        return new byte[] {
                (byte) (length >>> 24), (byte) (length >>> 16), (byte) (length >>> 8), (byte) length };
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    static byte[] prefix(byte[] a, int n) {
        byte[] r = new byte[n];
        System.arraycopy(a, 0, r, 0, n);
        return r;
    }
}
