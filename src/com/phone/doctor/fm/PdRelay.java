package com.phone.doctor.fm;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Random;

/** Gateway side: serves requests arriving from a paired device. Internet relay originally written by שלמה רביב. */
final class PdRelay {
    private static final Random RND = new Random();
    static volatile int beatMs = 3000;

    private static final class Beater implements Runnable {
        private final PdUpstream.Call call;
        private volatile boolean on = true;
        private final DataOutputStream out;
        private final Thread th;
        private final Object wlock;

        Beater(DataOutputStream dataOutputStream, Object obj, PdUpstream.Call call) {
            this.out = dataOutputStream;
            this.wlock = obj;
            this.call = call;
            Thread thread = new Thread(this, "pd-gw-beat");
            this.th = thread;
            thread.setDaemon(true);
        }

        @Override
        public void run() {
            while (this.on) {
                try {
                    Thread.sleep(PdRelay.beatMs);
                    synchronized (this.wlock) {
                        if (!this.on) {
                            return;
                        }
                        try {
                            PdWire3.writeBeat(this.out);
                        } catch (IOException unused) {
                            this.call.cancel();
                            return;
                        }
                    }
                } catch (InterruptedException unused2) {
                    return;
                }
            }
        }

        void start() {
            this.th.start();
        }

        void stop() {
            this.on = false;
            this.th.interrupt();
        }
    }

    interface Listener {
        void onBegin();

        void onEnd();
    }

    private PdRelay() {
    }

    /** Serves one connected client until it disconnects. guard = refuse addresses inside this device or its network. */
    static void serve(InputStream rawIn, OutputStream rawOut, boolean guard, Listener listener) throws IOException {
        PdIo.In cin = new PdIo.In(rawIn);
        PdIo.Out cout = new PdIo.Out(rawOut);
        DataInputStream in = new DataInputStream(new BufferedInputStream(cin, 16384));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(cout, 16384));
        Object wlock = new Object();
        ArrayList<byte[]> bases = new ArrayList<byte[]>();
        boolean v3 = false;
        while (true) {
            long in0 = cin.bytes, out0 = cout.bytes;
            int magic;
            try { magic = in.readInt(); } catch (EOFException e) { return; }
            if (magic != PdWire.MAGIC) throw new IOException("bad magic");
            int op = in.readUnsignedByte();
            if (op == PdWire.OP_PING) {
                synchronized (wlock) {
                    if (v3) PdWire3.writeBeat(out);
                    else {
                        PdUpstream.Res pong = new PdUpstream.Res();
                        pong.code = 200;
                        pong.message = "pong";
                        pong.body = new byte[]{'p', 'o', 'n', 'g'};
                        PdWire.writeResponse(out, pong);
                    }
                }
                continue;
            }
            if (op == PdWire3.OP_HELLO) {
                v3 = in.readUnsignedByte() >= PdWire3.VERSION;
                int caps = in.readInt();
                synchronized (wlock) { PdWire3.writeHelloOk(out, caps & PdWire3.CAPS); }
                continue;
            }
            if (op == PdWire3.OP_ECHO) {
                byte[] b = new byte[PdWire3.readEcho(in)];
                RND.nextBytes(b);
                synchronized (wlock) { PdWire3.writeEchoReply(out, b); }
                continue;
            }
            boolean z = op == PdWire3.OP_REQZ;
            PdUpstream.Req req;
            if (op == PdWire.OP_REQ) req = PdWire.readRequestBody(in);
            else if (z) {
                try {
                    req = PdWire3.readRequest(in, bases);
                } catch (PdWire3.NeedFull e) {
                    bases.clear();
                    synchronized (wlock) { PdWire3.writeNeedFull(out); }
                    continue;
                }
            } else throw new IOException("bad op");
            req.connectTimeout = Math.max(1000, Math.min(60000, req.connectTimeout));
            req.readTimeout = req.readTimeout <= 0 ? 180000 : Math.max(1000, Math.min(300000, req.readTimeout));
            if (listener != null) listener.onBegin();
            try {
                PdUpstream.Call call = new PdUpstream.Call();
                Beater beat = z ? new Beater(out, wlock, call) : null;
                if (beat != null) beat.start();
                PdUpstream.Res res;
                try {
                    String why = guard ? PdUpstream.guard(req.url) : null;
                    if (why != null) res = PdUpstream.fail("java.io.IOException", why);
                    else res = PdUpstream.execute(req, call);
                } catch (IOException e) {
                    res = PdUpstream.fail(e.getClass().getName(), e.getMessage());
                } catch (RuntimeException e) {
                    res = PdUpstream.fail("java.io.IOException", String.valueOf(e));
                } finally {
                    if (beat != null) beat.stop();
                }
                synchronized (wlock) {
                    if (z) PdWire3.writeResponse(out, res); else PdWire.writeResponse(out, res);
                }
                PdStats.gateway((req.body == null ? 0 : req.body.length) + (res.body == null ? 0 : res.body.length),
                    (cin.bytes - in0) + (cout.bytes - out0));
            } finally {
                if (listener != null) listener.onEnd();
            }
        }
    }
}
