package com.amazoflow.sdk.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@link HttpTransport} over {@link HttpURLConnection}. Blocking; the caller runs it on the sync thread.
 *
 * <p>Connect and read timeouts are both {@link HttpRequest#timeoutMs}. Any status is returned, including
 * 4xx and 5xx (the body is read from the error stream). Response header names are lower-cased and only
 * the first value of each header is kept. The connection is always disconnected. Redirects follow the
 * {@link HttpURLConnection} defaults.
 */
public final class UrlConnectionTransport implements HttpTransport {

    @Override
    public HttpResult send(HttpRequest request) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(request.url).openConnection();
        try {
            conn.setRequestMethod(request.method);
            conn.setConnectTimeout(request.timeoutMs);
            conn.setReadTimeout(request.timeoutMs);
            conn.setUseCaches(false);
            if (request.headers != null) {
                for (Map.Entry<String, String> h : request.headers.entrySet()) {
                    conn.setRequestProperty(h.getKey(), h.getValue());
                }
            }
            if (request.body != null) {
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(request.body.length);
                OutputStream out = conn.getOutputStream();
                try {
                    out.write(request.body);
                } finally {
                    out.close();
                }
            }
            int status = conn.getResponseCode();
            InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] body = in == null ? new byte[0] : readAll(in);

            Map<String, String> headers = new HashMap<String, String>();
            Map<String, List<String>> fields = conn.getHeaderFields();
            if (fields != null) {
                for (Map.Entry<String, List<String>> e : fields.entrySet()) {
                    // The null key holds the status line.
                    if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) {
                        continue;
                    }
                    String name = e.getKey().toLowerCase(Locale.US);
                    if (!headers.containsKey(name)) {
                        headers.put(name, e.getValue().get(0));
                    }
                }
            }
            return new HttpResult(status, headers, body);
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }
}
