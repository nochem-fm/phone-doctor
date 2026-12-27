package com.phone.doctor.fm;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.NoRouteToHostException;
import java.net.ProtocolException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** An HttpURLConnection whose request travels over a relay link, so the rest of the app needs no changes. Internet relay originally written by שלמה רביב. */
final class PdConn extends HttpURLConnection {
    private final PdUpstream.Call call;
    private boolean done;
    private IOException failure;
    private final PdTransport fallback;
    private ByteArrayOutputStream out;
    private final TreeMap<String, String> reqHeaders;
    private PdUpstream.Res res;
    private final PdTransport transport;

    PdConn(URL url, PdTransport pdTransport) {
        this(url, pdTransport, null);
    }

    PdConn(URL url, PdTransport pdTransport, PdTransport pdTransport2) {
        super(url);
        this.reqHeaders = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        this.call = new PdUpstream.Call();
        this.transport = pdTransport;
        this.fallback = pdTransport2;
    }

    private List<String[]> flat() {
        ArrayList arrayList = new ArrayList();
        arrayList.add(new String[]{null, statusLine()});
        for (Map.Entry<String, List<String>> entry : this.res.headers.entrySet()) {
            Iterator<String> it = entry.getValue().iterator();
            while (it.hasNext()) {
                arrayList.add(new String[]{entry.getKey(), it.next()});
            }
        }
        return arrayList;
    }

    private static boolean noRoute(IOException iOException) {
        String message;
        if ((iOException instanceof UnknownHostException) || (iOException instanceof ConnectException) || (iOException instanceof NoRouteToHostException)) {
            return true;
        }
        return (iOException instanceof SocketTimeoutException) && (message = iOException.getMessage()) != null && message.toLowerCase(Locale.US).indexOf("connect") >= 0;
    }

    private synchronized void run() throws IOException {
        if (this.done) {
            IOException iOException = this.failure;
            if (iOException != null) {
                throw iOException;
            }
            return;
        }
        this.done = true;
        try {
            if (this.call.cancelled) {
                throw new IOException("cancelled");
            }
            PdUpstream.Req req = new PdUpstream.Req();
            req.method = getRequestMethod();
            req.url = getURL().toString();
            req.headers.putAll(this.reqHeaders);
            ByteArrayOutputStream byteArrayOutputStream = this.out;
            byte[] byteArray = byteArrayOutputStream == null ? null : byteArrayOutputStream.toByteArray();
            req.connectTimeout = getConnectTimeout();
            req.readTimeout = getReadTimeout();
            req.followRedirects = getInstanceFollowRedirects();
            req.body = byteArray;
            PdUpstream.Res resSend = send(req);
            if (resSend.code < 0) {
                throw PdWire.toException(resSend.failClass, resSend.failMessage);
            }
            this.res = resSend;
        } catch (IOException e) {
            this.failure = e;
            throw e;
        } catch (RuntimeException e2) {
            IOException iOException2 = new IOException(String.valueOf(e2));
            this.failure = iOException2;
            throw iOException2;
        }
    }

    private PdUpstream.Res send(PdUpstream.Req req) throws IOException {
        if (transport != null) return transport.exchange(req, call);
        // direct, with the relay as a backup when this network has no internet
        PdStats.Rec rec = new PdStats.Rec();
        rec.at = System.currentTimeMillis();
        rec.mode = "ישיר";
        rec.what = PdLink.label(req);
        rec.rawUp = rec.wireUp = req.body == null ? 0 : req.body.length;
        try {
            PdUpstream.Res r = PdUpstream.execute(req, call);
            rec.code = r.code;
            rec.ok = r.code >= 0 && r.code < 400;
            rec.rawDown = rec.wireDown = r.body == null ? 0 : r.body.length;
            return r;
        } catch (IOException e) {
            rec.note = String.valueOf(e.getMessage());
            if (fallback == null || call.cancelled || !noRoute(e)) throw e;
            rec.note = "אין אינטרנט ברשת הזו, עובר למכשיר המקושר (" + rec.note + ")";
            BtClient.directFailed();
        } finally {
            rec.totalMs = System.currentTimeMillis() - rec.at;
            PdStats.add(rec);
        }
        return fallback.exchange(req, call);
    }

    private String statusLine() {
        String str;
        StringBuilder sb = new StringBuilder("HTTP/1.1 ");
        sb.append(this.res.code);
        if (this.res.message == null || this.res.message.length() == 0) {
            str = "";
        } else {
            str = " " + this.res.message;
        }
        sb.append(str);
        return sb.toString();
    }

    @Override
    public void addRequestProperty(String str, String str2) {
        if (str == null) {
            throw new NullPointerException("key == null");
        }
        String str3 = this.reqHeaders.get(str);
        TreeMap<String, String> treeMap = this.reqHeaders;
        if (str3 != null) {
            str2 = str3 + ", " + str2;
        } else if (str2 == null) {
            str2 = "";
        }
        treeMap.put(str, str2);
    }

    @Override
    public void connect() throws IOException {
    }

    @Override
    public void disconnect() {
        this.call.cancel();
        PdTransport pdTransport = this.transport;
        if (pdTransport != null) {
            try {
                pdTransport.abort(this.call);
            } catch (Throwable unused) {
            }
        }
        PdTransport pdTransport2 = this.fallback;
        if (pdTransport2 != null) {
            try {
                pdTransport2.abort(this.call);
            } catch (Throwable unused2) {
            }
        }
    }

    @Override
    public int getContentLength() {
        String headerField = getHeaderField("content-length");
        if (headerField == null) {
            return -1;
        }
        try {
            return Integer.parseInt(headerField.trim());
        } catch (NumberFormatException unused) {
            return -1;
        }
    }

    @Override
    public String getContentType() {
        return getHeaderField("content-type");
    }

    @Override
    public InputStream getErrorStream() {
        try {
            run();
            if (this.res.code >= 400) {
                return new ByteArrayInputStream(this.res.body);
            }
            return null;
        } catch (IOException unused) {
            return null;
        }
    }

    @Override
    public String getHeaderField(int i) {
        try {
            run();
            List<String[]> listFlat = flat();
            if (i < 0 || i >= listFlat.size()) {
                return null;
            }
            return listFlat.get(i)[1];
        } catch (IOException unused) {
            return null;
        }
    }

    @Override
    public String getHeaderField(String name) {
        try {
            run();
        } catch (IOException e) {
            return null;
        }
        if (name == null) return statusLine();
        String v = null;
        for (Map.Entry<String, List<String>> e : res.headers.entrySet())
            if (e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) v = e.getValue().get(e.getValue().size() - 1);
        return v;
    }

    @Override
    public String getHeaderFieldKey(int i) {
        try {
            run();
            List<String[]> listFlat = flat();
            if (i < 0 || i >= listFlat.size()) {
                return null;
            }
            return listFlat.get(i)[0];
        } catch (IOException unused) {
            return null;
        }
    }

    @Override
    public Map<String, List<String>> getHeaderFields() {
        try {
            run();
            LinkedHashMap linkedHashMap = new LinkedHashMap();
            ArrayList arrayList = new ArrayList();
            arrayList.add(statusLine());
            linkedHashMap.put(null, arrayList);
            for (Map.Entry<String, List<String>> entry : this.res.headers.entrySet()) {
                linkedHashMap.put(entry.getKey(), Collections.unmodifiableList(new ArrayList(entry.getValue())));
            }
            return Collections.unmodifiableMap(linkedHashMap);
        } catch (IOException unused) {
            return Collections.emptyMap();
        }
    }

    @Override
    public InputStream getInputStream() throws IOException {
        run();
        if (this.res.code < 400) {
            return new ByteArrayInputStream(this.res.body);
        }
        if (this.res.code == 404 || this.res.code == 410) {
            throw new FileNotFoundException(getURL().toString());
        }
        throw new IOException("Server returned HTTP response code: " + this.res.code + " for URL: " + getURL());
    }

    @Override
    public OutputStream getOutputStream() throws IOException {
        if (!getDoOutput()) {
            throw new ProtocolException("cannot write to a URLConnection if doOutput=false - call setDoOutput(true)");
        }
        if (this.done) {
            throw new ProtocolException("cannot write after the request was sent");
        }
        if (this.out == null) {
            this.out = new ByteArrayOutputStream();
        }
        return this.out;
    }

    @Override
    public String getRequestProperty(String str) {
        if (str == null) {
            return null;
        }
        return this.reqHeaders.get(str);
    }

    @Override
    public int getResponseCode() throws IOException {
        run();
        return this.res.code;
    }

    @Override
    public String getResponseMessage() throws IOException {
        run();
        return this.res.message;
    }

    @Override
    public void setRequestProperty(String str, String str2) {
        if (str == null) {
            throw new NullPointerException("key == null");
        }
        TreeMap<String, String> treeMap = this.reqHeaders;
        if (str2 == null) {
            str2 = "";
        }
        treeMap.put(str, str2);
    }

    @Override
    public boolean usingProxy() {
        return false;
    }
}
