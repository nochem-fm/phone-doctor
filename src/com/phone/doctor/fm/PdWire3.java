package com.phone.doctor.fm;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/** Wire format v3 of the relay: compressed, delta requests, heartbeats, echo test. Internet relay originally written by שלמה רביב. */
final class PdWire3 {
    static final int CAPS = 15;
    static final int CAP_BEAT = 4;
    static final int CAP_DEFLATE = 1;
    static final int CAP_DELTA = 2;
    static final int CAP_ECHO = 8;
    private static final int CHUNK = 8192;
    static final int ECHO_MAX = 1048576;
    static final int F_BEAT = 2;
    static final int F_ECHO = 5;
    static final int F_HELLO = 4;
    static final int F_NEED_FULL = 3;
    static final int F_RESP = 1;
    static final int MAGIC_Z = 1346656819;
    static final int OP_ECHO = 5;
    static final int OP_HELLO = 3;
    static final int OP_REQZ = 4;
    static final int VERSION = 3;

    static final class Frame {
        int caps;
        byte[] echo;
        int rawBody;
        PdUpstream.Res res;
        int type;
        int ver;
        int wire;

        Frame() {
        }
    }

    static final class NeedFull extends IOException {
        NeedFull() {
            super("need full");
        }
    }

    static final class Sent {
        boolean delta;
        int raw;
        int wire;

        Sent() {
        }
    }

    private PdWire3() {
    }

    private static byte[] meta(PdUpstream.Req req) throws IOException {
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream(512);
        DataOutputStream dataOutputStream = new DataOutputStream(byteArrayOutputStream);
        PdWire.writeStr(dataOutputStream, req.method);
        PdWire.writeStr(dataOutputStream, req.url);
        dataOutputStream.writeInt(req.headers.size());
        for (Map.Entry<String, String> entry : req.headers.entrySet()) {
            PdWire.writeStr(dataOutputStream, entry.getKey());
            PdWire.writeStr(dataOutputStream, entry.getValue());
        }
        dataOutputStream.writeInt(req.connectTimeout);
        dataOutputStream.writeInt(req.readTimeout);
        dataOutputStream.writeByte(req.followRedirects ? 1 : 0);
        dataOutputStream.flush();
        return byteArrayOutputStream.toByteArray();
    }

    private static byte[] readBlob(DataInputStream dataInputStream) throws IOException {
        int i = dataInputStream.readInt();
        if (i < 0 || i > 51380224) {
            throw new IOException("bad length " + i);
        }
        byte[] bArr = new byte[i];
        dataInputStream.readFully(bArr);
        return bArr;
    }

    static int readEcho(DataInputStream dataInputStream) throws IOException {
        int i = dataInputStream.readInt();
        if (i < 0 || i > ECHO_MAX) {
            throw new IOException("bad echo length");
        }
        int iMin = Math.min(i, CHUNK);
        byte[] bArr = new byte[iMin];
        while (i > 0) {
            int iMin2 = Math.min(i, iMin);
            dataInputStream.readFully(bArr, 0, iMin2);
            i -= iMin2;
        }
        int i2 = dataInputStream.readInt();
        if (i2 < 0 || i2 > ECHO_MAX) {
            throw new IOException("bad echo length");
        }
        return i2;
    }

    static Frame readFrame(DataInputStream dataInputStream) throws IOException {
        if (dataInputStream.readInt() != MAGIC_Z) {
            throw new IOException("תשובה לא תקינה מהטלפון");
        }
        Frame frame = new Frame();
        frame.type = dataInputStream.readUnsignedByte();
        int i = frame.type;
        if (i != 1) {
            if (i != 2 && i != 3) {
                if (i != 4) {
                    if (i != 5) {
                        throw new IOException("bad frame " + frame.type);
                    }
                    int i2 = dataInputStream.readInt();
                    if (i2 < 0 || i2 > ECHO_MAX) {
                        throw new IOException("bad echo length");
                    }
                    frame.echo = new byte[i2];
                    dataInputStream.readFully(frame.echo);
                    return frame;
                }
                frame.ver = dataInputStream.readUnsignedByte();
                frame.caps = dataInputStream.readInt();
            }
            return frame;
        }
        PdUpstream.Res res = new PdUpstream.Res();
        res.code = dataInputStream.readInt();
        frame.res = res;
        if (res.code < 0) {
            res.failClass = PdWire.readStr(dataInputStream);
            res.failMessage = PdWire.readStr(dataInputStream);
            return frame;
        }
        int i3 = dataInputStream.readInt();
        int i4 = dataInputStream.readInt();
        if (i4 < 0 || i4 > 51380224) {
            throw new IOException("bad length " + i4);
        }
        byte[] bArr = new byte[i4];
        dataInputStream.readFully(bArr);
        byte[] bArrInflate = PdZip.inflate(bArr, i3);
        frame.wire = i4 + 17;
        frame.rawBody = i3;
        DataInputStream dataInputStream2 = new DataInputStream(new ByteArrayInputStream(bArrInflate));
        res.message = PdWire.readStr(dataInputStream2);
        int i5 = dataInputStream2.readInt();
        if (i5 < 0 || i5 > 4000) {
            throw new IOException("bad header count");
        }
        for (int i6 = 0; i6 < i5; i6++) {
            String str = PdWire.readStr(dataInputStream2);
            String str2 = PdWire.readStr(dataInputStream2);
            List<String> arrayList = res.headers.get(str);
            if (arrayList == null) {
                arrayList = new ArrayList<>();
                res.headers.put(str, arrayList);
            }
            arrayList.add(str2);
        }
        int i7 = dataInputStream2.readInt();
        if (i7 < 0 || i7 > 50331648) {
            throw new IOException("bad body length");
        }
        res.body = new byte[i7];
        dataInputStream2.readFully(res.body);
        return frame;
    }

    static PdUpstream.Req readRequest(DataInputStream dataInputStream, List<byte[]> list) throws IOException {
        int unsignedByte = dataInputStream.readUnsignedByte();
        int unsignedByte2 = dataInputStream.readUnsignedByte();
        int i = dataInputStream.readInt();
        int i2 = dataInputStream.readInt();
        int i3 = dataInputStream.readInt();
        int i4 = dataInputStream.readInt();
        int i5 = dataInputStream.readInt();
        byte[] blob = readBlob(dataInputStream);
        int i6 = dataInputStream.readInt();
        byte[] blob2 = readBlob(dataInputStream);
        if (i < 0 || i > 50331648) {
            throw new IOException("bad body length");
        }
        if (i5 < 0 || i5 > ECHO_MAX) {
            throw new IOException("bad meta length");
        }
        byte[] bArrInflate = PdZip.inflate(blob, i5);
        byte[] bArrInflate2 = PdZip.inflate(blob2, i6);
        boolean z = (unsignedByte & 1) != 0;
        if (z) {
            if (unsignedByte2 >= list.size()) {
                throw new NeedFull();
            }
            try {
                bArrInflate2 = PdDelta.apply(list.get(unsignedByte2), i3, i4, bArrInflate2, i);
            } catch (IOException unused) {
                throw new NeedFull();
            }
        } else if (bArrInflate2.length != i) {
            throw new IOException("bad body length");
        }
        CRC32 crc32 = new CRC32();
        crc32.update(bArrInflate2, 0, bArrInflate2.length);
        if (((int) crc32.getValue()) != i2) {
            if (z) {
                throw new NeedFull();
            }
            throw new IOException("bad checksum");
        }
        PdUpstream.Req req = new PdUpstream.Req();
        DataInputStream dataInputStream2 = new DataInputStream(new ByteArrayInputStream(bArrInflate));
        req.method = PdWire.readStr(dataInputStream2);
        req.url = PdWire.readStr(dataInputStream2);
        int i7 = dataInputStream2.readInt();
        if (i7 < 0 || i7 > 4000) {
            throw new IOException("bad header count");
        }
        for (int i8 = 0; i8 < i7; i8++) {
            req.headers.put(PdWire.readStr(dataInputStream2), PdWire.readStr(dataInputStream2));
        }
        req.connectTimeout = dataInputStream2.readInt();
        req.readTimeout = dataInputStream2.readInt();
        req.followRedirects = dataInputStream2.readUnsignedByte() != 0;
        req.body = bArrInflate2;
        PdDelta.remember(list, bArrInflate2);
        return req;
    }

    static void writeBeat(DataOutputStream dataOutputStream) throws IOException {
        dataOutputStream.writeInt(MAGIC_Z);
        dataOutputStream.writeByte(2);
        dataOutputStream.flush();
    }

    private static void writeChunked(DataOutputStream dataOutputStream, byte[] bArr) throws IOException {
        int i = 0;
        while (i < bArr.length) {
            int iMin = Math.min(CHUNK, bArr.length - i);
            dataOutputStream.write(bArr, i, iMin);
            i += iMin;
        }
    }

    static void writeEcho(DataOutputStream dataOutputStream, byte[] bArr, int i) throws IOException {
        dataOutputStream.writeInt(1346656050);
        dataOutputStream.writeByte(5);
        dataOutputStream.writeInt(bArr.length);
        writeChunked(dataOutputStream, bArr);
        dataOutputStream.writeInt(i);
        dataOutputStream.flush();
    }

    static void writeEchoReply(DataOutputStream dataOutputStream, byte[] bArr) throws IOException {
        dataOutputStream.writeInt(MAGIC_Z);
        dataOutputStream.writeByte(5);
        dataOutputStream.writeInt(bArr.length);
        writeChunked(dataOutputStream, bArr);
        dataOutputStream.flush();
    }

    static void writeHello(DataOutputStream dataOutputStream) throws IOException {
        dataOutputStream.writeInt(1346656050);
        dataOutputStream.writeByte(3);
        dataOutputStream.writeByte(3);
        dataOutputStream.writeInt(CAPS);
        dataOutputStream.flush();
    }

    static void writeHelloOk(DataOutputStream dataOutputStream, int i) throws IOException {
        dataOutputStream.writeInt(MAGIC_Z);
        dataOutputStream.writeByte(4);
        dataOutputStream.writeByte(3);
        dataOutputStream.writeInt(i);
        dataOutputStream.flush();
    }

    static void writeNeedFull(DataOutputStream dataOutputStream) throws IOException {
        dataOutputStream.writeInt(MAGIC_Z);
        dataOutputStream.writeByte(3);
        dataOutputStream.flush();
    }

    static Sent writeRequest(DataOutputStream dataOutputStream, PdUpstream.Req req, byte[] bArr, PdDelta.Plan plan) throws IOException {
        byte[] bArrMeta = meta(req);
        byte[] bArrDeflate = PdZip.deflate(bArrMeta, 0, bArrMeta.length);
        boolean r2 = plan != null;
        int i = r2 ? plan.pre : 0;
        int i2 = r2 ? plan.suf : 0;
        int length = (bArr.length - i) - i2;
        byte[] bArrDeflate2 = PdZip.deflate(bArr, i, length);
        CRC32 crc32 = new CRC32();
        crc32.update(bArr, 0, bArr.length);
        dataOutputStream.writeInt(1346656050);
        dataOutputStream.writeByte(4);
        dataOutputStream.writeByte(r2 ? 1 : 0);
        dataOutputStream.writeByte(r2 ? plan.baseIdx : 0);
        dataOutputStream.writeInt(bArr.length);
        dataOutputStream.writeInt((int) crc32.getValue());
        dataOutputStream.writeInt(i);
        dataOutputStream.writeInt(i2);
        dataOutputStream.writeInt(bArrMeta.length);
        dataOutputStream.writeInt(bArrDeflate.length);
        writeChunked(dataOutputStream, bArrDeflate);
        dataOutputStream.writeInt(length);
        dataOutputStream.writeInt(bArrDeflate2.length);
        writeChunked(dataOutputStream, bArrDeflate2);
        dataOutputStream.flush();
        Sent sent = new Sent();
        sent.delta = r2;
        sent.raw = bArrMeta.length + bArr.length;
        sent.wire = bArrDeflate.length + 35 + bArrDeflate2.length;
        return sent;
    }

    static int[] writeResponse(DataOutputStream dataOutputStream, PdUpstream.Res res) throws IOException {
        dataOutputStream.writeInt(MAGIC_Z);
        dataOutputStream.writeByte(1);
        dataOutputStream.writeInt(res.code);
        if (res.code < 0) {
            PdWire.writeStr(dataOutputStream, res.failClass);
            PdWire.writeStr(dataOutputStream, res.failMessage);
            dataOutputStream.flush();
            return new int[]{0, 0};
        }
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream(res.body.length + 512);
        DataOutputStream dataOutputStream2 = new DataOutputStream(byteArrayOutputStream);
        PdWire.writeStr(dataOutputStream2, res.message);
        Iterator<List<String>> it = res.headers.values().iterator();
        int size = 0;
        while (it.hasNext()) {
            size += it.next().size();
        }
        dataOutputStream2.writeInt(size);
        for (Map.Entry<String, List<String>> entry : res.headers.entrySet()) {
            for (String str : entry.getValue()) {
                PdWire.writeStr(dataOutputStream2, entry.getKey());
                PdWire.writeStr(dataOutputStream2, str);
            }
        }
        dataOutputStream2.writeInt(res.body.length);
        dataOutputStream2.write(res.body);
        dataOutputStream2.flush();
        byte[] byteArray = byteArrayOutputStream.toByteArray();
        byte[] bArrDeflate = PdZip.deflate(byteArray, 0, byteArray.length);
        dataOutputStream.writeInt(byteArray.length);
        dataOutputStream.writeInt(bArrDeflate.length);
        writeChunked(dataOutputStream, bArrDeflate);
        dataOutputStream.flush();
        return new int[]{byteArray.length, bArrDeflate.length + 17};
    }
}
