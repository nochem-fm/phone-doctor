package com.phone.doctor.fm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Performs one HTTP request with the device's own internet. Internet relay originally written by שלמה רביב. */
final class PdUpstream {
    static final int MAX = 50331648;
    static final String GEMINI = "generativelanguage.googleapis.com";

    static final class Call {
        volatile boolean cancelled;
        volatile HttpURLConnection conn;

        Call() {
        }

        void cancel() {
            this.cancelled = true;
            HttpURLConnection httpURLConnection = this.conn;
            if (httpURLConnection != null) {
                try {
                    httpURLConnection.disconnect();
                } catch (Throwable unused) {
                }
            }
        }
    }

    static final class Req {
        byte[] body;
        String method = "GET";
        String url = "";
        final LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        int connectTimeout = 20000;
        int readTimeout = 60000;
        boolean followRedirects = true;

        Req() {
        }
    }

    static final class Res {
        int code;
        String failClass;
        String failMessage;
        String message = "";
        byte[] body = new byte[0];
        final LinkedHashMap<String, List<String>> headers = new LinkedHashMap<>();

        Res() {
        }
    }

    private PdUpstream() {
    }

    static Res execute(Req req, Call call) throws IOException {
        if (call.cancelled) throw new IOException("cancelled");
        return once(req, call);
    }

    static Res fail(String str, String str2) {
        Res res = new Res();
        res.code = -1;
        if (str == null) {
            str = "java.io.IOException";
        }
        res.failClass = str;
        if (str2 == null) {
            str2 = "";
        }
        res.failMessage = str2;
        return res;
    }

    /** Why a client may not reach this address through the gateway, or null when it may (only the public internet is open). */
    static String guard(String address) {
        try {
            URL u = new URL(address);
            if (!"https".equalsIgnoreCase(u.getProtocol()) && !"http".equalsIgnoreCase(u.getProtocol())) return "פרוטוקול לא נתמך";
            for (InetAddress a : InetAddress.getAllByName(u.getHost())) if (internal(a)) return "כתובת פנימית חסומה בשער";
            return null;
        } catch (UnknownHostException e) {
            return null;   // the request itself reports the DNS failure
        } catch (Exception e) {
            return "כתובת לא תקינה";
        }
    }

    private static boolean internal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return true;
        byte[] b = a.getAddress();
        return (b.length == 16 && (b[0] & 0xFE) == 0xFC) || (b.length == 4 && (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64);
    }

    static boolean isGeminiHost(String str) {
        return str != null && str.equalsIgnoreCase(GEMINI);
    }

    private static Res once(Req req, Call call) throws IOException {
        try {
            HttpURLConnection httpURLConnectionOpenRaw = Net.openRaw(req.url);
            call.conn = httpURLConnectionOpenRaw;
            try {
                httpURLConnectionOpenRaw.setRequestMethod(req.method);
                httpURLConnectionOpenRaw.setConnectTimeout(req.connectTimeout);
                httpURLConnectionOpenRaw.setReadTimeout(req.readTimeout);
                httpURLConnectionOpenRaw.setInstanceFollowRedirects(req.followRedirects);
                for (Map.Entry<String, String> entry : req.headers.entrySet()) {
                    String key = entry.getKey();
                    if (key != null) {
                        String lowerCase = key.toLowerCase(Locale.US);
                        if (!lowerCase.equals("host") && !lowerCase.equals("content-length") && !lowerCase.equals("accept-encoding") && !lowerCase.equals("connection") && !lowerCase.equals("transfer-encoding")) {
                            httpURLConnectionOpenRaw.setRequestProperty(key, entry.getValue());
                        }
                    }
                }
                byte[] bArr = req.body;
                boolean z = bArr != null && bArr.length > 0;
                if (z || "POST".equals(req.method) || "PUT".equals(req.method)) {
                    httpURLConnectionOpenRaw.setDoOutput(true);
                    OutputStream outputStream = httpURLConnectionOpenRaw.getOutputStream();
                    if (z) {
                        outputStream.write(bArr);
                    }
                    outputStream.close();
                }
                int responseCode = httpURLConnectionOpenRaw.getResponseCode();
                Res res = new Res();
                res.code = responseCode;
                String responseMessage = httpURLConnectionOpenRaw.getResponseMessage();
                if (responseMessage == null) {
                    responseMessage = "";
                }
                res.message = responseMessage;
                InputStream errorStream = responseCode >= 400 ? httpURLConnectionOpenRaw.getErrorStream() : httpURLConnectionOpenRaw.getInputStream();
                res.body = errorStream == null ? new byte[0] : readAll(errorStream);
                Map<String, List<String>> headerFields = httpURLConnectionOpenRaw.getHeaderFields();
                if (headerFields != null) {
                    for (Map.Entry<String, List<String>> entry2 : headerFields.entrySet()) {
                        String key2 = entry2.getKey();
                        if (key2 != null && entry2.getValue() != null) {
                            String lowerCase2 = key2.toLowerCase(Locale.US);
                            if (!lowerCase2.equals("content-encoding") && !lowerCase2.equals("content-length") && !lowerCase2.equals("transfer-encoding")) {
                                res.headers.put(key2, new ArrayList(entry2.getValue()));
                            }
                        }
                    }
                }
                if (!"HEAD".equals(req.method)) {
                    ArrayList arrayList = new ArrayList();
                    arrayList.add(String.valueOf(res.body.length));
                    res.headers.put("Content-Length", arrayList);
                }
                call.conn = null;
                return res;
            } catch (Throwable th) {
                call.conn = null;
                try {
                    httpURLConnectionOpenRaw.disconnect();
                } catch (Throwable unused) {
                }
                throw th;
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e2) {
            throw new IOException(String.valueOf(e2));
        }
    }

    static byte[] readAll(InputStream inputStream) throws IOException {
        try {
            ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
            byte[] bArr = new byte[16384];
            do {
                int i = inputStream.read(bArr);
                if (i <= 0) {
                    byte[] byteArray = byteArrayOutputStream.toByteArray();
                    try {
                        inputStream.close();
                    } catch (Throwable unused) {
                    }
                    return byteArray;
                }
                byteArrayOutputStream.write(bArr, 0, i);
            } while (byteArrayOutputStream.size() <= MAX);
            throw new IOException("התשובה גדולה מדי");
        } catch (Throwable th) {
            try {
                inputStream.close();
            } catch (Throwable unused2) {
            }
            throw th;
        }
    }
}
