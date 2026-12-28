package com.idola.offline;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lightweight HTTP/1.1 keep-alive server for Idola offline BYOA preservation.
 * - Binds strictly to 127.0.0.1:<port>.
 * - Handles MessagePack /api/* endpoints, /web/* control panel, and local BYOA AssetBundle files.
 */
public final class IdolaHttpServer {
    private final StorageBackend storage;
    private final IdolaApiEngine engine;
    private final String bindHost;
    private final int port;

    private ServerSocket serverSocket;
    private volatile boolean running;
    private final CountDownLatch readyLatch = new CountDownLatch(1);
    private volatile Throwable initError;

    private byte[] bundledAndroidManifest;
    private byte[] bundledAssetIndex;
    private byte[] bundledEmptyStub;

    private final AtomicInteger apiCalls = new AtomicInteger(0);
    private final AtomicInteger resHits = new AtomicInteger(0);
    private final AtomicInteger resMisses = new AtomicInteger(0);

    public IdolaHttpServer(StorageBackend storage, String bindHost, int port) {
        this.storage = storage;
        this.engine = new IdolaApiEngine(storage);
        this.bindHost = bindHost;
        this.port = port;
    }

    public void start() throws IOException {
        if (running) return;
        serverSocket = new ServerSocket(port, 128, InetAddress.getByName(bindHost));
        serverSocket.setReuseAddress(true);
        running = true;

        Thread initThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    engine.initialize();
                    bundledAndroidManifest = StorageBackend.IO.readBundledBytes(storage, "Android");
                    bundledAssetIndex = StorageBackend.IO.readBundledBytes(storage, "assetbundle.index");
                    bundledEmptyStub = StorageBackend.IO.readBundledBytes(storage, "empty_stub.ab");
                } catch (Throwable t) {
                    initError = t;
                    storage.logWarn("Server init blocked: " + t.getClass().getSimpleName());
                } finally {
                    readyLatch.countDown();
                }
            }
        }, "IdolaServerInit");
        initThread.setDaemon(true);
        initThread.start();

        final ExecutorService pool = Executors.newFixedThreadPool(16, new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger(1);
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "IdolaHttpWorker-" + seq.getAndIncrement());
                t.setDaemon(true);
                return t;
            }
        });

        Thread acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                storage.logInfo("Embedded server listening on " + bindHost + ":" + port);
                while (running) {
                    try {
                        final Socket sock = serverSocket.accept();
                        sock.setTcpNoDelay(true);
                        sock.setSoTimeout(30000);
                        pool.execute(new Runnable() {
                            @Override
                            public void run() {
                                handleConnection(sock);
                            }
                        });
                    } catch (IOException e) {
                        if (running) storage.logWarn("Accept error: " + e.getMessage());
                    }
                }
            }
        }, "IdolaHttpAccept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public void stop() {
        running = false;
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (IOException ignored) {}
        }
    }

    public void awaitReady() throws InterruptedException {
        readyLatch.await();
    }

    public Throwable getInitError() {
        return initError;
    }

    private void handleConnection(Socket sock) {
        try {
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream(), 16384);
            OutputStream out = sock.getOutputStream();

            while (running) {
                String reqLine = readLine(in);
                if (reqLine == null) break;
                if (reqLine.length() == 0) continue;

                String[] parts = reqLine.split(" ");
                if (parts.length < 2) break;
                String method = parts[0].toUpperCase(Locale.US);
                String rawTarget = parts[1];
                int qIdx = rawTarget.indexOf('?');
                String path = qIdx >= 0 ? rawTarget.substring(0, qIdx) : rawTarget;

                Map<String, String> headers = new HashMap<String, String>();
                String hLine;
                while ((hLine = readLine(in)) != null && hLine.length() > 0) {
                    int colon = hLine.indexOf(':');
                    if (colon > 0) {
                        headers.put(hLine.substring(0, colon).trim().toLowerCase(Locale.US),
                                hLine.substring(colon + 1).trim());
                    }
                }

                if ("100-continue".equalsIgnoreCase(headers.get("expect"))) {
                    out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }

                byte[] reqBody = readBody(in, headers);
                boolean keepAlive = !"close".equalsIgnoreCase(headers.get("connection"));
                String hostHeader = headers.get("host");
                if (hostHeader == null || hostHeader.length() == 0) hostHeader = "127.0.0.1:" + port;
                String baseUrl = "http://" + hostHeader;

                readyLatch.await();
                if (initError != null) {
                    sendBytes(out, 500, "application/json; charset=utf-8",
                            "{\"ok\":false}".getBytes(StandardCharsets.UTF_8), false);
                    break;
                }

                if ("GET".equals(method) || "HEAD".equals(method)) {
                    handleGet(path, "HEAD".equals(method), out, keepAlive);
                } else if ("POST".equals(method)) {
                    handlePost(path, headers, reqBody, baseUrl, out, keepAlive);
                } else {
                    sendBytes(out, 405, "text/plain; charset=utf-8", "Method Not Allowed".getBytes(StandardCharsets.UTF_8), keepAlive);
                }

                if (!keepAlive) break;
            }
        } catch (Exception ignored) {
        } finally {
            try { sock.close(); } catch (IOException ignored) {}
        }
    }

    private void handleGet(String path, boolean headOnly, OutputStream out, boolean keepAlive) throws IOException {
        if ("/".equals(path) || "/status".equals(path)) {
            String body = "{\"ok\":true,\"api\":" + apiCalls.get() + ",\"hits\":" + resHits.get() + "}";
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            sendBytes(out, 200, "application/json; charset=utf-8", headOnly ? new byte[0] : b, keepAlive, b.length);
            return;
        }

        if ("/web/api/state".equals(path)) {
            try {
                byte[] b = engine.getWebSettingsState().toString().getBytes(StandardCharsets.UTF_8);
                sendNoCache(out, 200, "application/json; charset=utf-8", headOnly ? new byte[0] : b, keepAlive, b.length);
            } catch (Exception e) {
                sendNoCache(out, 500, "application/json; charset=utf-8", "{\"ok\":false}".getBytes(StandardCharsets.UTF_8), keepAlive, 12);
            }
            return;
        }

        if (path.startsWith("/web/")) {
            byte[] b = InfoPanelHtml.render().getBytes(StandardCharsets.UTF_8);
            sendNoCache(out, 200, "text/html; charset=utf-8", headOnly ? new byte[0] : b, keepAlive, b.length);
            return;
        }

        String clean = URLDecoder.decode(path, "UTF-8");
        while (clean.startsWith("/")) clean = clean.substring(1);
        String[] prefixes = {"res/", "android/", "ios/", "assetbundle/", "assets/"};
        for (String pref : prefixes) {
            if (clean.startsWith(pref)) clean = clean.substring(pref.length());
        }
        if (clean.contains("..")) {
            sendBytes(out, 400, "text/plain; charset=utf-8", "Bad Request".getBytes(StandardCharsets.UTF_8), keepAlive);
            return;
        }
        int lastSlash = clean.lastIndexOf('/');
        String base = lastSlash >= 0 ? clean.substring(lastSlash + 1) : clean;

        if (("Android".equalsIgnoreCase(base) || "iOS".equalsIgnoreCase(base)) && bundledAndroidManifest != null) {
            resHits.incrementAndGet();
            sendBytes(out, 200, "application/octet-stream", headOnly ? new byte[0] : bundledAndroidManifest, keepAlive, bundledAndroidManifest.length);
            return;
        }
        if (("assetbundle.index".equals(base) || "assetbundlebuildin.index".equals(base)) && bundledAssetIndex != null) {
            resHits.incrementAndGet();
            sendBytes(out, 200, "application/octet-stream", headOnly ? new byte[0] : bundledAssetIndex, keepAlive, bundledAssetIndex.length);
            return;
        }

        // Local BYOA AssetBundle cache lookup
        {
            File found = resolveExternalAsset(clean, base);
            if (found != null) {
                resHits.incrementAndGet();
                long size = found.length();
                writeHeaders(out, 200, "application/octet-stream", size, keepAlive);
                if (!headOnly) {
                    FileInputStream fis = new FileInputStream(found);
                    try {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = fis.read(buf)) != -1) {
                            out.write(buf, 0, n);
                        }
                    } finally {
                        fis.close();
                    }
                }
                out.flush();
                return;
            }
        }

        resMisses.incrementAndGet();
        if (path.startsWith("/res/android/") && isHexHash(base) && bundledEmptyStub != null) {
            byte[] uniqueStub = patchStubCab(bundledEmptyStub, base);
            sendBytes(out, 200, "application/octet-stream", headOnly ? new byte[0] : uniqueStub, keepAlive, uniqueStub.length);
            return;
        }

        sendBytes(out, 404, "text/plain; charset=utf-8", "Not Found".getBytes(StandardCharsets.UTF_8), keepAlive);
    }

    private void handlePost(String path, Map<String, String> headers, byte[] rawBody, String baseUrl, OutputStream out, boolean keepAlive) throws IOException {
        if ("/web/api/settings".equals(path)) {
            try {
                JSONObject req = rawBody.length > 0 ? new JSONObject(new String(rawBody, StandardCharsets.UTF_8)) : new JSONObject();
                JSONObject res = engine.handleWebSettingsAction(req);
                byte[] b = res.toString().getBytes(StandardCharsets.UTF_8);
                sendNoCache(out, 200, "application/json; charset=utf-8", b, keepAlive, b.length);
            } catch (Exception e) {
                storage.logWarn("Web settings error: " + e.getMessage());
                byte[] err = "{\"ok\":false}".getBytes(StandardCharsets.UTF_8);
                sendNoCache(out, 500, "application/json; charset=utf-8", err, keepAlive, err.length);
            }
            return;
        }
        String ctype = headers.containsKey("content-type") ? headers.get("content-type").toLowerCase(Locale.US) : "";
        boolean useJson = ctype.contains("json") || (rawBody.length > 0 && (rawBody[0] == '{' || rawBody[0] == '['));
        JSONObject reqData = new JSONObject();
        if (rawBody.length > 0) {
            try {
                if (useJson) {
                    reqData = new JSONObject(new String(rawBody, StandardCharsets.UTF_8));
                } else {
                    Object unpacked = MsgPack.unpack(rawBody);
                    if (unpacked instanceof JSONObject) reqData = (JSONObject) unpacked;
                    else reqData.put("_raw", unpacked);
                }
            } catch (Exception e) {
                try {
                    reqData = new JSONObject(new String(rawBody, StandardCharsets.UTF_8));
                    useJson = true;
                } catch (Exception e2) {
                    try {
                        Object unpacked = MsgPack.unpack(rawBody);
                        if (unpacked instanceof JSONObject) reqData = (JSONObject) unpacked;
                        useJson = false;
                    } catch (Exception e3) {
                        storage.logWarn("POST body parse failed on " + path);
                    }
                }
            }
        }

        apiCalls.incrementAndGet();
        try {
            JSONObject respObj = engine.handleApi(path, reqData, baseUrl);
            if (useJson) {
                byte[] body = respObj.toString().getBytes(StandardCharsets.UTF_8);
                sendBytes(out, 200, "application/json; charset=utf-8", body, keepAlive);
            } else {
                byte[] body = MsgPack.pack(respObj);
                sendBytes(out, 200, "application/x-msgpack", body, keepAlive);
            }
        } catch (Exception e) {
            storage.logWarn("API error on " + path + ": " + e);
            byte[] err = "{\"result_code\":\"1\"}".getBytes(StandardCharsets.UTF_8);
            sendBytes(out, 500, "application/json; charset=utf-8", err, keepAlive);
        }
    }

    private File resolveExternalAsset(String rel, String base) {
        List<File> roots = storage.getAssetCacheRoots();
        String[] subPaths = {
            rel,
            base,
            "localFile/" + base,
            "localFile/streamingsound/" + base,
            "localFile/streamingmovie/" + base,
            "localFile/texture/" + base
        };
        for (File root : roots) {
            if (root == null || !root.isDirectory()) continue;
            for (String sp : subPaths) {
                File f = new File(root, sp);
                if (f.isFile()) return f;
            }
        }
        return null;
    }

    private static boolean isHexHash(String s) {
        if (s == null || s.length() < 32 || (s.length() % 32) != 0) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!ok) return false;
        }
        return true;
    }

    private static byte[] patchStubCab(byte[] stub, String baseName) {
        byte[] copy = new byte[stub.length];
        System.arraycopy(stub, 0, copy, 0, stub.length);
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] dig = md.digest(baseName.getBytes(StandardCharsets.US_ASCII));
            StringBuilder hex = new StringBuilder("CAB-");
            for (byte b : dig) {
                int v = b & 0xFF;
                if (v < 16) hex.append('0');
                hex.append(Integer.toHexString(v));
            }
            byte[] target = "CAB-00000000000000000000000000000000".getBytes(StandardCharsets.US_ASCII);
            byte[] repl = hex.toString().getBytes(StandardCharsets.US_ASCII);
            for (int i = 0; i <= copy.length - target.length; i++) {
                boolean match = true;
                for (int j = 0; j < target.length; j++) {
                    if (copy[i + j] != target[j]) { match = false; break; }
                }
                if (match) {
                    System.arraycopy(repl, 0, copy, i, repl.length);
                }
            }
        } catch (Exception ignored) {}
        return copy;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        boolean any = false;
        while ((b = in.read()) != -1) {
            any = true;
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
        }
        if (!any) return null;
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readBody(InputStream in, Map<String, String> headers) throws IOException {
        String te = headers.get("transfer-encoding");
        if (te != null && te.toLowerCase(Locale.US).contains("chunked")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            while (true) {
                String szLine = readLine(in);
                if (szLine == null) break;
                int semi = szLine.indexOf(';');
                if (semi >= 0) szLine = szLine.substring(0, semi);
                int chunkLen = Integer.parseInt(szLine.trim(), 16);
                if (chunkLen == 0) {
                    readLine(in);
                    break;
                }
                byte[] chunk = readExact(in, chunkLen);
                out.write(chunk);
                readLine(in);
            }
            return out.toByteArray();
        }
        String cl = headers.get("content-length");
        if (cl == null) return new byte[0];
        int len = Integer.parseInt(cl.trim());
        if (len <= 0) return new byte[0];
        return readExact(in, len);
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n == -1) throw new IOException("Truncated HTTP body");
            off += n;
        }
        return buf;
    }

    private static void writeHeaders(OutputStream out, int status, String contentType, long contentLength, boolean keepAlive) throws IOException {
        String reason = status == 200 ? "OK" : (status == 404 ? "Not Found" : (status == 400 ? "Bad Request" : "Error"));
        String hdr = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + contentLength + "\r\n"
                + "Connection: " + (keepAlive ? "keep-alive" : "close") + "\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
    }

    private static void sendBytes(OutputStream out, int status, String contentType, byte[] body, boolean keepAlive) throws IOException {
        sendBytes(out, status, contentType, body, keepAlive, body.length);
    }

    private static void sendNoCache(OutputStream out, int status, String contentType, byte[] body, boolean keepAlive, long advertisedLen) throws IOException {
        String reason = status == 200 ? "OK" : "Error";
        String hdr = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Cache-Control: no-store, no-cache, must-revalidate\r\n"
                + "Pragma: no-cache\r\n"
                + "Content-Length: " + advertisedLen + "\r\n"
                + "Connection: " + (keepAlive ? "keep-alive" : "close") + "\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        if (body.length > 0) out.write(body);
        out.flush();
    }

    private static void sendBytes(OutputStream out, int status, String contentType, byte[] body, boolean keepAlive, long advertisedLen) throws IOException {
        writeHeaders(out, status, contentType, advertisedLen, keepAlive);
        if (body.length > 0) out.write(body);
        out.flush();
    }
}
