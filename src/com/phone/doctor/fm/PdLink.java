package com.phone.doctor.fm;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** Client side of the relay: keeps one link open, reconnects, watches for a dead link. Internet relay originally written by שלמה רביב. */
final class PdLink implements PdTransport {
    static volatile int helloMs = 6000;
    static volatile int idleCloseMs = 600000;
    static volatile int liveMs = 15000;
    static volatile int pingAfterMs = 12000;
    static volatile int pingMs = 4000;
    static volatile int slackMs = 30000;
    private static Timer timer = null;
    static volatile int watchEveryMs = 500;
    static volatile int writeStallMs = 30000;
    private int caps;
    private Channel ch;
    private PdIo.In cin;
    private final Connector connector;
    private PdIo.Out cout;
    private DataInputStream din;
    private DataOutputStream dout;
    private boolean idleScheduled;
    private long lastUsed;
    private long legacyUntil;
    private volatile Channel liveCh;
    private volatile PdUpstream.Call owner;
    private volatile boolean stale;
    private volatile int stateCode;
    private boolean v3;
    private volatile long warmFailedAt;
    private volatile boolean warming;
    private final ReentrantLock lock = new ReentrantLock();
    private final ArrayList<byte[]> bases = new ArrayList<>();

    interface Channel {
        void close();

        InputStream in() throws IOException;

        OutputStream out() throws IOException;
    }

    interface Connector {
        void cancel();

        Channel open() throws IOException;

        String label();
    }

    static final class Fatal extends IOException {
        Fatal(String str) {
            super(str);
        }
    }

    private static final class Guard extends TimerTask {
        private final Channel c;
        volatile boolean fired;

        Guard(Channel channel, long j) {
            this.c = channel;
            PdLink.timer().schedule(this, j);
        }

        void done() {
            cancel();
        }

        @Override
        public void run() {
            this.fired = true;
            PdLink.closeAsync(this.c);
        }
    }

    static final class LinkLost extends IOException {
        LinkLost(String str) {
            super(str);
        }
    }

    static final class Speed {
        long connectMs;
        String error;
        boolean fresh;
        boolean v3;
        long rttMs = -1;
        double upKBs = -1.0d;
        double downKBs = -1.0d;

        Speed() {
        }
    }

    private static final class Watch extends TimerTask {
        static final int R_DEAD = 2;
        static final int R_TIMEOUT = 1;
        static final int R_WRITE = 3;
        static final int WAITING = 1;
        static final int WRITING = 0;
        private final boolean beats;
        private final Channel c;
        private final long deadline;
        private final PdIo.In in;
        private final PdIo.Out out;
        volatile int phase = 0;
        volatile int reason;

        Watch(Channel channel, PdIo.In in, PdIo.Out out, boolean z, long j) {
            this.c = channel;
            this.in = in;
            this.out = out;
            this.beats = z;
            this.deadline = j;
        }

        private void fire(int i) {
            this.reason = i;
            PdLink.closeAsync(this.c);
        }

        @Override
        public void run() {
            try {
                if (this.reason != 0) {
                    return;
                }
                long jCurrentTimeMillis = System.currentTimeMillis();
                if (jCurrentTimeMillis > this.deadline) {
                    fire(1);
                } else if (this.phase == 0) {
                    if (jCurrentTimeMillis - this.out.last > PdLink.writeStallMs) {
                        fire(R_WRITE);
                    }
                } else if (this.beats && jCurrentTimeMillis - this.in.last > PdLink.liveMs) {
                    fire(R_DEAD);
                }
            } catch (Throwable unused) {
            }
        }
    }

    PdLink(Connector connector) {
        this.connector = connector;
    }

    public static void closeAsync(final Channel channel) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    channel.close();
                } catch (Throwable unused) {
                }
            }
        }, "pd-link-close");
        thread.setDaemon(true);
        thread.start();
    }

    public void connectNew(PdUpstream.Call call, long j) throws IOException {
        int iNegotiate;
        boolean z = System.currentTimeMillis() >= this.legacyUntil;
        openChannel(call, j);
        if (z && (iNegotiate = negotiate()) != 1) {
            drop();
            if (call != null && call.cancelled) {
                throw new IOException("cancelled");
            }
            if (iNegotiate < 0) {
                throw new IOException("המכשיר השני לא ענה לחיבור. ודא שהשער פועל בו ושהוא קרוב");
            }
            this.legacyUntil = System.currentTimeMillis() + 300000;
            openChannel(call, j);
        }
    }

    public void drop() {
        Channel channel = this.ch;
        this.ch = null;
        this.liveCh = null;
        this.cin = null;
        this.cout = null;
        this.din = null;
        this.dout = null;
        this.v3 = false;
        this.caps = 0;
        this.bases.clear();
        this.stateCode = 0;
        if (channel != null) {
            try {
                channel.close();
            } catch (Throwable unused) {
            }
        }
    }

    private void ensureLink(PdUpstream.Call call, long j) throws IOException {
        if (this.ch != null && this.stale) {
            drop();
        }
        if (this.ch != null && System.currentTimeMillis() - this.lastUsed > pingAfterMs && !probe()) {
            drop();
        }
        if (this.ch == null) {
            connectNew(call, j);
        }
    }

    private static double kbs(int i, long j) {
        double d = i;
        Double.isNaN(d);
        double dMax = Math.max(1L, j);
        Double.isNaN(dMax);
        return (d / 1024.0d) / (dMax / 1000.0d);
    }

    static String label(PdUpstream.Req req) {
        String strSubstring = req.url == null ? "" : req.url;
        int iIndexOf = strSubstring.indexOf(63);
        if (iIndexOf >= 0) {
            strSubstring = strSubstring.substring(0, iIndexOf);
        }
        int iIndexOf2 = strSubstring.indexOf("/models/");
        if (iIndexOf2 >= 0) {
            return strSubstring.substring(iIndexOf2 + 8);
        }
        int iIndexOf3 = strSubstring.indexOf("://");
        if (iIndexOf3 >= 0) {
            strSubstring = strSubstring.substring(iIndexOf3 + 3);
        }
        return strSubstring.length() > 48 ? strSubstring.substring(0, 48) : strSubstring;
    }

    private void lockOrCancel(PdUpstream.Call call, long deadline) throws IOException {
        try {
            while (!lock.tryLock(200, TimeUnit.MILLISECONDS)) {
                if (call.cancelled) throw new IOException("cancelled");
                if (System.currentTimeMillis() > deadline) throw new SocketTimeoutException("הקישור עסוק בבקשה אחרת");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("cancelled");
        }
    }

    private int negotiate() {
        Guard guard = new Guard(this.ch, helloMs);
        try {
            PdWire3.writeHello(this.dout);
            PdWire3.Frame frame = PdWire3.readFrame(this.din);
            if (frame.type == 4 && frame.ver >= 3) {
                this.v3 = true;
                this.caps = frame.caps & 15;
                this.stateCode = 2;
                guard.done();
                return 1;
            }
        } catch (IOException unused) {
        } catch (Throwable th) {
            guard.done();
            throw th;
        }
        guard.done();
        return guard.fired ? -1 : 0;
    }

    private void openChannel(PdUpstream.Call call, long j) throws IOException {
        IOException e = null;
        for (int i = 0; i < 3; i++) {
            if (call != null && call.cancelled) {
                throw new IOException("cancelled");
            }
            if (System.currentTimeMillis() > j) {
                throw new SocketTimeoutException("המכשיר השני לא ענה בזמן");
            }
            long jCurrentTimeMillis = System.currentTimeMillis();
            try {
                setLink(this.connector.open());
                return;
            } catch (Fatal e2) {
                throw e2;
            } catch (IOException e3) {
                e = e3;
                if (System.currentTimeMillis() - jCurrentTimeMillis > 6000 || i == 2) {
                    break;
                }
                pause((((long) i) * 500) + 300);
            }
        }
        throw e;
    }

    private static void pause(long j) throws IOException {
        try {
            Thread.sleep(j);
        } catch (InterruptedException unused) {
            Thread.currentThread().interrupt();
            throw new IOException("cancelled");
        }
    }

    private boolean probe() {
        Channel channel = this.ch;
        if (channel == null) {
            return false;
        }
        Guard guard = new Guard(channel, pingMs);
        try {
            PdWire.writePing(this.dout);
            if (this.v3) {
                return PdWire3.readFrame(this.din).type == 2;
            }
            return PdWire.readResponse(this.din).code == 200;
        } catch (IOException unused) {
            return false;
        } finally {
            guard.done();
        }
    }

    private PdWire3.Frame readNonBeat() throws IOException {
        PdWire3.Frame frame;
        do {
            frame = PdWire3.readFrame(this.din);
        } while (frame.type == 2);
        return frame;
    }

    private PdUpstream.Res roundTrip(PdUpstream.Req req, PdUpstream.Call call, long deadline, PdStats.Rec rec) throws IOException {
        PdIo.In in = cin;
        PdIo.Out out = cout;
        byte[] body = req.body == null ? new byte[0] : req.body;
        long up0 = out.bytes, down0 = in.bytes;
        in.last = out.last = System.currentTimeMillis();
        Watch w = new Watch(ch, in, out, v3 && (caps & PdWire3.CAP_BEAT) != 0, deadline);
        timer().schedule(w, watchEveryMs, watchEveryMs);
        try {
            PdUpstream.Res res;
            if (!v3) {
                PdWire.writeRequest(dout, req);
                rec.rawUp = body.length;
                in.last = System.currentTimeMillis();
                w.phase = Watch.WAITING;
                res = PdWire.readResponse(din);
                rec.rawDown = res.body == null ? 0 : res.body.length;
            } else {
                PdDelta.Plan plan = (caps & PdWire3.CAP_DELTA) != 0 ? PdDelta.plan(bases, body) : null;
                rec.rawUp = PdWire3.writeRequest(dout, req, body, plan).raw;
                in.last = System.currentTimeMillis();
                w.phase = Watch.WAITING;
                boolean full = plan == null;
                PdWire3.Frame f;
                while (true) {
                    f = readNonBeat();
                    if (f.type != PdWire3.F_NEED_FULL) break;
                    if (full) throw new LinkLost("המכשיר השני ביקש את הבקשה המלאה פעמיים");
                    full = true;
                    bases.clear();
                    out.last = System.currentTimeMillis();
                    w.phase = Watch.WRITING;
                    rec.rawUp = PdWire3.writeRequest(dout, req, body, null).raw;
                    in.last = System.currentTimeMillis();
                    w.phase = Watch.WAITING;
                    rec.note = "המכשיר השני ביקש בקשה מלאה";
                }
                if (f.type != PdWire3.F_RESP) throw new LinkLost("מסגרת לא צפויה");
                PdDelta.remember(bases, body);
                res = f.res;
                rec.rawDown = f.rawBody;
            }
            rec.wireUp = out.bytes - up0;
            rec.wireDown = in.bytes - down0;
            if (w.reason != 0) drop();
            return res;
        } catch (IOException e) {
            if (call.cancelled) throw new IOException("cancelled");
            if (w.reason == Watch.R_TIMEOUT) throw new SocketTimeoutException("המכשיר השני לא ענה בזמן");
            if (w.reason == Watch.R_DEAD) throw new LinkLost("אין סימן חיים כבר " + (liveMs / 1000) + " שניות");
            if (w.reason == Watch.R_WRITE) throw new LinkLost("השליחה נתקעה");
            if (e instanceof LinkLost || e instanceof SocketTimeoutException) throw e;
            throw new LinkLost(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            w.cancel();
        }
    }

    private void scheduleIdle() {
        if (this.idleScheduled) {
            return;
        }
        this.idleScheduled = true;
        timer().schedule(new TimerTask() {
            @Override
            public void run() {
                try {
                    if (PdLink.this.lock.tryLock()) {
                        try {
                            if (PdLink.this.ch != null && System.currentTimeMillis() - PdLink.this.lastUsed > PdLink.idleCloseMs) {
                                PdLink.this.drop();
                            }
                        } finally {
                            PdLink.this.lock.unlock();
                        }
                    }
                } catch (Throwable unused) {
                }
            }
        }, 30000L, 30000L);
    }

    private void setLink(Channel channel) throws IOException {
        this.cin = new PdIo.In(channel.in());
        this.cout = new PdIo.Out(channel.out());
        this.din = new DataInputStream(new BufferedInputStream(this.cin, 16384));
        this.dout = new DataOutputStream(new BufferedOutputStream(this.cout, 16384));
        this.ch = channel;
        this.liveCh = channel;
        this.v3 = false;
        this.caps = 0;
        this.bases.clear();
        this.stale = false;
        this.stateCode = 1;
        this.lastUsed = System.currentTimeMillis();
        scheduleIdle();
    }

    public static synchronized Timer timer() {
        if (timer == null) {
            timer = new Timer("pd-link-watch", true);
        }
        return timer;
    }

    @Override
    public void abort(PdUpstream.Call call) {
        if (this.owner == call) {
            Channel channel = this.liveCh;
            if (channel != null) {
                try {
                    channel.close();
                } catch (Throwable unused) {
                }
            }
            try {
                this.connector.cancel();
            } catch (Throwable unused2) {
            }
        }
    }

    @Override
    public PdUpstream.Res exchange(PdUpstream.Req req, PdUpstream.Call call) throws IOException {
        long t0 = System.currentTimeMillis();
        long deadline = t0 + Math.max(req.connectTimeout, 0) + (req.readTimeout > 0 ? req.readTimeout : 180000) + slackMs;
        PdStats.Rec rec = new PdStats.Rec();
        rec.at = t0;
        rec.relay = true;
        rec.mode = connector.label();
        rec.what = label(req);
        lockOrCancel(call, deadline);
        try {
            owner = call;
            LinkLost last = null;
            for (int i = 0; i < 3; i++) {
                if (call.cancelled) throw new IOException("cancelled");
                if (System.currentTimeMillis() > deadline) throw new SocketTimeoutException("המכשיר השני לא ענה בזמן");
                try {
                    long c0 = System.currentTimeMillis();
                    ensureLink(call, deadline);
                    rec.connectMs += System.currentTimeMillis() - c0;
                    PdUpstream.Res res = roundTrip(req, call, deadline, rec);
                    lastUsed = System.currentTimeMillis();
                    warmFailedAt = 0;
                    rec.code = res.code;
                    rec.ok = res.code >= 0 && res.code < 400;
                    return res;
                } catch (LinkLost e) {   // the link broke in the middle: reconnect and send again
                    drop();
                    last = e;
                    if (call.cancelled) throw new IOException("cancelled");
                    note(rec, "הקישור נותק (" + e.getMessage() + "), מתחבר מחדש");
                }
            }
            throw last;
        } catch (IOException e) {
            drop();
            note(rec, String.valueOf(e.getMessage()));
            throw e;
        } catch (RuntimeException e) {
            drop();
            note(rec, String.valueOf(e));
            throw new IOException(String.valueOf(e));
        } finally {
            rec.totalMs = System.currentTimeMillis() - t0;
            PdStats.add(rec);
            owner = null;
            lock.unlock();
        }
    }

    private static void note(PdStats.Rec r, String s) { r.note = r.note.length() > 0 ? r.note + " · " + s : s; }

    void reset() {
        this.legacyUntil = 0L;
        this.stale = true;
        try {
            this.connector.cancel();
        } catch (Throwable unused) {
        }
    }

    Speed speedTest() {
        Speed speed = new Speed();
        PdUpstream.Call call = new PdUpstream.Call();
        long jCurrentTimeMillis = System.currentTimeMillis() + 120000;
        try {
            lockOrCancel(call, jCurrentTimeMillis);
            try {
                try {
                    this.owner = call;
                    if (this.ch != null && this.stale) {
                        drop();
                    }
                    long jCurrentTimeMillis2 = System.currentTimeMillis();
                    if (this.ch == null) {
                        connectNew(call, jCurrentTimeMillis);
                        speed.fresh = true;
                        speed.connectMs = System.currentTimeMillis() - jCurrentTimeMillis2;
                    }
                    speed.v3 = this.v3;
                    long[] jArr = new long[3];
                    for (int i = 0; i < 3; i++) {
                        long jCurrentTimeMillis3 = System.currentTimeMillis();
                        if (!probe()) {
                            throw new LinkLost("המכשיר השני לא ענה לבדיקה");
                        }
                        jArr[i] = System.currentTimeMillis() - jCurrentTimeMillis3;
                    }
                    Arrays.sort(jArr);
                    speed.rttMs = jArr[1];
                    if (this.v3 && (this.caps & 8) != 0) {
                        byte[] bArr = new byte[65536];
                        new Random().nextBytes(bArr);
                        Guard guard = new Guard(this.ch, 30000L);
                        try {
                            try {
                                long jCurrentTimeMillis4 = System.currentTimeMillis();
                                PdWire3.writeEcho(this.dout, bArr, 0);
                                if (readNonBeat().type != 5) {
                                    throw new LinkLost("תשובה לא צפויה");
                                }
                                speed.upKBs = kbs(65536, (System.currentTimeMillis() - jCurrentTimeMillis4) - speed.rttMs);
                                long jCurrentTimeMillis5 = System.currentTimeMillis();
                                PdWire3.writeEcho(this.dout, new byte[1], 65536);
                                PdWire3.Frame nonBeat = readNonBeat();
                                if (nonBeat.type != 5 || nonBeat.echo == null || nonBeat.echo.length != 65536) {
                                    throw new LinkLost("תשובה לא צפויה");
                                }
                                speed.downKBs = kbs(65536, (System.currentTimeMillis() - jCurrentTimeMillis5) - speed.rttMs);
                                guard.done();
                            } catch (Throwable th) {
                                guard.done();
                                throw th;
                            }
                        } catch (IOException e) {
                            if (!guard.fired) {
                                throw e;
                            }
                            drop();
                            speed.error = "הבלוטוס איטי מאוד: פחות מ-2KB לשנייה";
                            guard.done();
                            this.owner = null;
                            this.lock.unlock();
                            return speed;
                        }
                    }
                    this.lastUsed = System.currentTimeMillis();
                } catch (IOException e2) {
                    drop();
                    speed.error = e2.getMessage() == null ? e2.getClass().getSimpleName() : e2.getMessage();
                }
                this.owner = null;
                this.lock.unlock();
                return speed;
            } catch (Throwable th2) {
                this.owner = null;
                this.lock.unlock();
                throw th2;
            }
        } catch (IOException e3) {
            speed.error = e3.getMessage();
            return speed;
        }
    }

    int state() {
        return this.stateCode;
    }

    boolean warmFailedRecently() {
        long j = this.warmFailedAt;
        return j != 0 && System.currentTimeMillis() - j < 120000;
    }

    void warmUp() {
        if (this.warming || this.lock.isLocked()) {
            return;
        }
        this.warming = true;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                PdLink pdLink;
                try {
                    if (!PdLink.this.lock.tryLock(100L, TimeUnit.MILLISECONDS)) {
                        PdLink.this.warming = false;
                        return;
                    }
                    try {
                        if (PdLink.this.ch != null && PdLink.this.stale) {
                            PdLink.this.drop();
                        }
                        if (PdLink.this.ch == null) {
                            PdUpstream.Call call = new PdUpstream.Call();
                            PdLink.this.owner = call;
                            try {
                                try {
                                    PdLink.this.connectNew(call, System.currentTimeMillis() + 45000);
                                    PdLink.this.warmFailedAt = 0L;
                                    pdLink = PdLink.this;
                                } catch (Throwable th) {
                                    PdLink.this.owner = null;
                                    throw th;
                                }
                            } catch (IOException unused) {
                                PdLink.this.warmFailedAt = System.currentTimeMillis();
                                PdLink.this.drop();
                                pdLink = PdLink.this;
                            }
                            pdLink.owner = null;
                        }
                        PdLink.this.lock.unlock();
                    } catch (Throwable th2) {
                        PdLink.this.lock.unlock();
                        throw th2;
                    }
                } catch (Throwable unused2) {
                }
                PdLink.this.warming = false;
            }
        }, "pd-bt-warm");
        thread.setDaemon(true);
        thread.start();
    }
}
