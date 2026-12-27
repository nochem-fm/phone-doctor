package com.phone.doctor.fm;

import java.io.IOException;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Deflate helpers. Internet relay originally written by שלמה רביב. */
final class PdZip {
    static final int MAX_RAW = 51380224;

    private PdZip() {
    }

    static byte[] deflate(byte[] bArr, int i, int i2) {
        int iDeflate = 0;
        if (i2 <= 0) {
            i2 = 0;
        }
        Deflater deflater = new Deflater(6);
        try {
            deflater.setInput(bArr, i, i2);
            deflater.finish();
            byte[] bArrCopyOf = new byte[Math.max(64, (i2 / 3) + 64)];
            while (!deflater.finished()) {
                if (iDeflate == bArrCopyOf.length) {
                    bArrCopyOf = Arrays.copyOf(bArrCopyOf, bArrCopyOf.length * 2);
                }
                iDeflate += deflater.deflate(bArrCopyOf, iDeflate, bArrCopyOf.length - iDeflate);
            }
            if (iDeflate != bArrCopyOf.length) {
                bArrCopyOf = Arrays.copyOf(bArrCopyOf, iDeflate);
            }
            return bArrCopyOf;
        } finally {
            deflater.end();
        }
    }

    static byte[] inflate(byte[] bArr, int i) throws IOException {
        if (i < 0 || i > MAX_RAW) {
            throw new IOException("bad length " + i);
        }
        if (i > (((long) bArr.length) * 1100) + 1024) {
            throw new IOException("bad compressed length");
        }
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(bArr);
            byte[] out = new byte[i];
            int n = 0;
            while (n < i) {
                int r = inflater.inflate(out, n, i - n);
                if (r == 0 && (inflater.finished() || inflater.needsInput() || inflater.needsDictionary())) break;
                n += r;
            }
            if (n != i) throw new IOException("bad compressed data");
            return out;
        } catch (DataFormatException e) {
            throw new IOException("bad compressed data");
        } finally {
            inflater.end();
        }
    }
}
