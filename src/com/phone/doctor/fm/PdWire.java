package com.phone.doctor.fm;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLException;

/** Wire format v2 of the relay (plain). Internet relay originally written by שלמה רביב. */
final class PdWire {
    static final int MAGIC = 1346656050;
    private static final int MAX_HEADERS = 4000;
    private static final int MAX_STR = 4194304;
    static final int OP_PING = 2;
    static final int OP_REQ = 1;

    private PdWire() {
    }

    static PdUpstream.Req readRequestBody(DataInputStream dataInputStream) throws IOException {
        PdUpstream.Req req = new PdUpstream.Req();
        req.method = readStr(dataInputStream);
        req.url = readStr(dataInputStream);
        int i = dataInputStream.readInt();
        if (i < 0 || i > MAX_HEADERS) {
            throw new IOException("bad header count");
        }
        for (int i2 = 0; i2 < i; i2 += OP_REQ) {
            req.headers.put(readStr(dataInputStream), readStr(dataInputStream));
        }
        req.connectTimeout = dataInputStream.readInt();
        req.readTimeout = dataInputStream.readInt();
        req.followRedirects = dataInputStream.readUnsignedByte() != 0;
        int i3 = dataInputStream.readInt();
        if (i3 < 0 || i3 > 50331648) {
            throw new IOException("bad body length");
        }
        req.body = new byte[i3];
        dataInputStream.readFully(req.body);
        return req;
    }

    static PdUpstream.Res readResponse(DataInputStream dataInputStream) throws IOException {
        if (dataInputStream.readInt() != MAGIC) {
            throw new IOException("תשובה לא תקינה מהטלפון");
        }
        PdUpstream.Res res = new PdUpstream.Res();
        res.code = dataInputStream.readInt();
        if (res.code < 0) {
            res.failClass = readStr(dataInputStream);
            res.failMessage = readStr(dataInputStream);
            return res;
        }
        res.message = readStr(dataInputStream);
        int i = dataInputStream.readInt();
        if (i < 0 || i > MAX_HEADERS) {
            throw new IOException("bad header count");
        }
        for (int i2 = 0; i2 < i; i2 += OP_REQ) {
            String str = readStr(dataInputStream);
            String str2 = readStr(dataInputStream);
            List<String> arrayList = res.headers.get(str);
            if (arrayList == null) {
                arrayList = new ArrayList<>();
                res.headers.put(str, arrayList);
            }
            arrayList.add(str2);
        }
        int i3 = dataInputStream.readInt();
        if (i3 < 0 || i3 > 50331648) {
            throw new IOException("bad body length");
        }
        res.body = new byte[i3];
        dataInputStream.readFully(res.body);
        return res;
    }

    static String readStr(DataInputStream dataInputStream) throws IOException {
        int i = dataInputStream.readInt();
        if (i < 0 || i > MAX_STR) {
            throw new IOException("bad length " + i);
        }
        byte[] bArr = new byte[i];
        dataInputStream.readFully(bArr);
        return new String(bArr, "UTF-8");
    }

    static IOException toException(String str, String str2) {
        if (str == null) {
            str = "";
        }
        if (str2 == null) {
            str2 = "";
        }
        if (str.endsWith("SocketTimeoutException")) {
            return new SocketTimeoutException(str2);
        }
        if (str.endsWith("UnknownHostException")) {
            return new UnknownHostException(str2);
        }
        if (str.endsWith("ConnectException")) {
            return new ConnectException(str2);
        }
        return str.indexOf("SSL") >= 0 ? new SSLException(str2) : new IOException(str2);
    }

    static void writePing(DataOutputStream dataOutputStream) throws IOException {
        dataOutputStream.writeInt(MAGIC);
        dataOutputStream.writeByte(OP_PING);
        dataOutputStream.flush();
    }

    static void writeRequest(DataOutputStream dataOutputStream, PdUpstream.Req req) throws IOException {
        dataOutputStream.writeInt(MAGIC);
        dataOutputStream.writeByte(OP_REQ);
        writeStr(dataOutputStream, req.method);
        writeStr(dataOutputStream, req.url);
        dataOutputStream.writeInt(req.headers.size());
        for (Map.Entry<String, String> entry : req.headers.entrySet()) {
            writeStr(dataOutputStream, entry.getKey());
            writeStr(dataOutputStream, entry.getValue());
        }
        dataOutputStream.writeInt(req.connectTimeout);
        dataOutputStream.writeInt(req.readTimeout);
        dataOutputStream.writeByte(req.followRedirects ? 1 : 0);
        byte[] bArr = req.body == null ? new byte[0] : req.body;
        dataOutputStream.writeInt(bArr.length);
        dataOutputStream.write(bArr);
        dataOutputStream.flush();
    }

    static void writeResponse(DataOutputStream dataOutputStream, PdUpstream.Res res) throws IOException {
        dataOutputStream.writeInt(MAGIC);
        dataOutputStream.writeInt(res.code);
        if (res.code < 0) {
            writeStr(dataOutputStream, res.failClass);
            writeStr(dataOutputStream, res.failMessage);
            dataOutputStream.flush();
            return;
        }
        writeStr(dataOutputStream, res.message);
        Iterator<List<String>> it = res.headers.values().iterator();
        int size = 0;
        while (it.hasNext()) {
            size += it.next().size();
        }
        dataOutputStream.writeInt(size);
        for (Map.Entry<String, List<String>> entry : res.headers.entrySet()) {
            for (String str : entry.getValue()) {
                writeStr(dataOutputStream, entry.getKey());
                writeStr(dataOutputStream, str);
            }
        }
        dataOutputStream.writeInt(res.body.length);
        dataOutputStream.write(res.body);
        dataOutputStream.flush();
    }

    static void writeStr(DataOutputStream dataOutputStream, String str) throws IOException {
        if (str == null) {
            str = "";
        }
        byte[] bytes = str.getBytes("UTF-8");
        dataOutputStream.writeInt(bytes.length);
        dataOutputStream.write(bytes);
    }
}
