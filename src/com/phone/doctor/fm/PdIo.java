package com.phone.doctor.fm;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Streams that count bytes and remember when data last moved. Internet relay originally written by שלמה רביב. */
final class PdIo {

    static final class In extends FilterInputStream {
        volatile long bytes;
        volatile long last;

        In(InputStream inputStream) {
            super(inputStream);
            this.last = System.currentTimeMillis();
        }

        @Override
        public int read() throws IOException {
            int i = this.in.read();
            if (i >= 0) {
                this.bytes++;
                this.last = System.currentTimeMillis();
            }
            return i;
        }

        @Override
        public int read(byte[] bArr, int i, int i2) throws IOException {
            int i3 = this.in.read(bArr, i, i2);
            if (i3 > 0) {
                this.bytes += (long) i3;
                this.last = System.currentTimeMillis();
            }
            return i3;
        }
    }

    static final class Out extends FilterOutputStream {
        volatile long bytes;
        volatile long last;

        Out(OutputStream outputStream) {
            super(outputStream);
            this.last = System.currentTimeMillis();
        }

        @Override
        public void flush() throws IOException {
            this.out.flush();
        }

        @Override
        public void write(int i) throws IOException {
            this.out.write(i);
            this.bytes++;
            this.last = System.currentTimeMillis();
        }

        @Override
        public void write(byte[] bArr, int i, int i2) throws IOException {
            this.out.write(bArr, i, i2);
            this.bytes += (long) i2;
            this.last = System.currentTimeMillis();
        }
    }

    private PdIo() {
    }
}
