package cn.dogserver.skins;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import javax.imageio.ImageIO;

final class SkinUploadServer implements AutoCloseable {
    private static final char[] CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final byte[] PNG_SIGNATURE = new byte[]{-119, 80, 78, 71, 13, 10, 26, 10};
    private static final int MAX_SESSIONS = 512;
    private final Logger logger;
    private final HttpServer server;
    private final ExecutorService executor;
    private final UploadHandler handler;
    private final ConcurrentHashMap<String, UploadSession> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final String bindAddress;
    private final int port;
    private final String localUrl;
    private volatile String publicUrl;
    private final String html;
    private final long ticketLifetimeMillis;
    private final int maxUploadBytes;

    SkinUploadServer(Logger logger, String bindAddress, int port, String localUrl, String publicUrl, int ticketLifetimeMinutes, int maxUploadBytes, String html, UploadHandler handler) throws IOException {
        this.logger = logger;
        this.handler = handler;
        this.bindAddress = bindAddress;
        this.port = port;
        this.localUrl = normalizePublicUrl(localUrl, bindAddress, port);
        this.publicUrl = normalizePublicUrl(publicUrl == null || publicUrl.isBlank() ? this.localUrl : publicUrl, bindAddress, port);
        this.ticketLifetimeMillis = (long) Math.max(1, Math.min(30, ticketLifetimeMinutes)) * 60000L;
        this.maxUploadBytes = Math.max(16384, Math.min(0x100000, maxUploadBytes));
        this.html = html;
        this.server = HttpServer.create(new InetSocketAddress(bindAddress, port), 32);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), runnable -> {
            Thread thread = new Thread(runnable, "DogSkinUpload-Web");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        this.executor = pool;
        this.server.setExecutor(this.executor);
        this.server.createContext("/api/upload", this::handleUpload);
        this.server.createContext("/api/status", this::handleStatus);
        this.server.createContext("/", this::handlePage);
    }

    void start() {
        this.server.start();
    }

    String publicUrl() {
        return this.publicUrl;
    }

    void updatePlayerUrl(String url) {
        this.publicUrl = normalizePublicUrl(url == null || url.isBlank() ? this.localUrl : url, this.bindAddress, this.port);
    }

    String localUrl() {
        return this.localUrl;
    }

    UploadTicket createTicket(UUID playerId, String playerName) {
        this.cleanup();
        String code;
        do {
            StringBuilder builder = new StringBuilder(8);
            for (int i = 0; i < 8; ++i) {
                builder.append(CODE_ALPHABET[this.random.nextInt(CODE_ALPHABET.length)]);
            }
            code = builder.toString();
        } while (this.sessions.containsKey(code));
        long expiresAt = System.currentTimeMillis() + this.ticketLifetimeMillis;
        this.sessions.put(code, new UploadSession(playerId, playerName, code, expiresAt));
        this.trimSessions();
        return new UploadTicket(code, this.publicUrl + "/?code=" + code, expiresAt);
    }

    @Override
    public void close() {
        this.sessions.clear();
        this.server.stop(1);
        this.executor.shutdownNow();
    }

    private void handlePage(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "Method Not Allowed");
            return;
        }
        sendText(exchange, 200, "text/html; charset=utf-8", this.html);
    }

    private void handleStatus(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, false, "请求方式错误", null);
            return;
        }
        this.cleanup();
        UploadSession session = this.sessions.get(query(exchange).getOrDefault("code", "").toUpperCase());
        if (session == null) {
            sendJson(exchange, 404, false, "代码无效或已过期", null);
            return;
        }
        String body = "{\"ok\":true,\"state\":\"" + jsonEscape(session.state) + "\",\"message\":\"" + jsonEscape(session.message) + "\",\"player\":\"" + jsonEscape(session.playerName) + "\"}";
        sendText(exchange, 200, "application/json; charset=utf-8", body);
    }

    private void handleUpload(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, false, "请求方式错误", null);
            return;
        }
        this.cleanup();
        Map<String, String> query = query(exchange);
        String code = query.getOrDefault("code", "").trim().toUpperCase();
        UploadSession session = this.sessions.get(code);
        if (session == null || System.currentTimeMillis() >= session.expiresAt()) {
            sendJson(exchange, 404, false, "代码无效或已过期", null);
            return;
        }
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.toLowerCase().startsWith("image/png")) {
            sendJson(exchange, 415, false, "只允许上传 PNG 文件；代码仍可继续使用", "waiting");
            return;
        }
        long contentLength = parseLong(exchange.getRequestHeaders().getFirst("Content-Length"));
        if (contentLength > (long) this.maxUploadBytes) {
            sendJson(exchange, 413, false, "文件太大；代码仍可继续使用", "waiting");
            return;
        }
        byte[] bytes;
        try (InputStream inputStream = exchange.getRequestBody()) {
            bytes = inputStream.readNBytes(this.maxUploadBytes + 1);
        }
        String problem = validatePng(bytes);
        if (problem != null) {
            sendJson(exchange, 400, false, problem + "；代码仍可继续使用", "waiting");
            return;
        }
        if (!session.claim()) {
            sendJson(exchange, 409, false, "该代码已经提交过皮肤", session.state);
            return;
        }
        boolean slim = "slim".equalsIgnoreCase(query.getOrDefault("model", "classic"));
        session.processing("图片校验通过，正在请求 MineSkin 生成签名皮肤");
        try {
            this.handler.handle(session, bytes, slim);
            sendJson(exchange, 202, true, session.message, session.state);
        } catch (Throwable throwable) {
            session.fail("提交后台任务失败，请稍后重试");
            this.logger.warning("网页皮肤提交失败: " + throwable.getMessage());
            sendJson(exchange, 500, false, session.message, session.state);
        }
    }

    private String validatePng(byte[] bytes) {
        if (bytes == null || bytes.length < 24 || bytes.length > this.maxUploadBytes) {
            return "PNG 文件大小无效";
        }
        for (int i = 0; i < PNG_SIGNATURE.length; ++i) {
            if (bytes[i] == PNG_SIGNATURE[i]) {
                continue;
            }
            return "文件不是有效的 PNG";
        }
        int width = readInt(bytes, 16);
        int height = readInt(bytes, 20);
        if (width != 64 || height != 64 && height != 32) {
            return "皮肤必须是 64×64 或兼容旧版的 64×32";
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null || image.getWidth() != width || image.getHeight() != height) {
                return "PNG 内容损坏或无法解码";
            }
        } catch (IOException iOException) {
            return "PNG 内容损坏或无法解码";
        }
        return null;
    }

    private void cleanup() {
        long now = System.currentTimeMillis();
        this.sessions.entrySet().removeIf(entry -> now >= entry.getValue().expiresAt());
    }

    private void trimSessions() {
        if (this.sessions.size() <= MAX_SESSIONS) {
            return;
        }
        ArrayList<UploadSession> ordered = new ArrayList<>(this.sessions.values());
        ordered.sort(Comparator.comparingLong(UploadSession::expiresAt));
        for (int i = 0; i < ordered.size() - MAX_SESSIONS; ++i) {
            UploadSession session = ordered.get(i);
            this.sessions.remove(session.code(), session);
        }
    }

    private Map<String, String> query(HttpExchange exchange) {
        HashMap<String, String> values = new HashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isBlank()) {
            return values;
        }
        for (String pair : raw.split("&")) {
            int equals = pair.indexOf(61);
            String name = equals < 0 ? pair : pair.substring(0, equals);
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            values.put(URLDecoder.decode(name, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return values;
    }

    private void sendJson(HttpExchange exchange, int status, boolean ok, String message, String state) throws IOException {
        String body = "{\"ok\":" + ok + ",\"message\":\"" + jsonEscape(message) + "\"" + (state == null ? "" : ",\"state\":\"" + jsonEscape(state) + "\"") + "}";
        sendText(exchange, status, "application/json; charset=utf-8", body);
    }

    private void sendText(HttpExchange exchange, int status, String contentType, String text) throws IOException {
        sendBytes(exchange, status, contentType, text.getBytes(StandardCharsets.UTF_8));
    }

    private void sendBytes(HttpExchange exchange, int status, String contentType, byte[] bytes) throws IOException {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", contentType);
        headers.set("Cache-Control", "no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; img-src 'self' data:");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream outputStream = exchange.getResponseBody()) {
            outputStream.write(bytes);
        }
    }

    private static int readInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) << 24 | (bytes[offset + 1] & 0xFF) << 16 | (bytes[offset + 2] & 0xFF) << 8 | bytes[offset + 3] & 0xFF;
    }

    private static long parseLong(String value) {
        try {
            return value == null ? -1L : Long.parseLong(value);
        } catch (NumberFormatException numberFormatException) {
            return -1L;
        }
    }

    private static String normalizePublicUrl(String url, String bindAddress, int port) {
        String normalized = url == null ? "" : url.trim();
        if (normalized.isEmpty()) {
            String host = "0.0.0.0".equals(bindAddress) ? "127.0.0.1" : bindAddress;
            normalized = "http://" + host + ":" + port;
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static String jsonEscape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); ++i) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> builder.append("\\\\");
                case '"' -> builder.append("\\\"");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                default -> {
                    if (c < ' ') {
                        builder.append(String.format("\\u%04x", c));
                    } else {
                        builder.append(c);
                    }
                }
            }
        }
        return builder.toString();
    }

    interface UploadHandler {
        void handle(UploadSession session, byte[] bytes, boolean slim);
    }

    static final class UploadSession {
        private final UUID playerId;
        private final String playerName;
        private final String code;
        private final long expiresAt;
        private final AtomicBoolean claimed = new AtomicBoolean();
        private volatile String state = "waiting";
        private volatile String message = "等待上传 PNG 皮肤";

        private UploadSession(UUID playerId, String playerName, String code, long expiresAt) {
            this.playerId = playerId;
            this.playerName = playerName;
            this.code = code;
            this.expiresAt = expiresAt;
        }

        UUID playerId() {
            return this.playerId;
        }

        String playerName() {
            return this.playerName;
        }

        String code() {
            return this.code;
        }

        long expiresAt() {
            return this.expiresAt;
        }

        boolean claim() {
            return this.claimed.compareAndSet(false, true);
        }

        void processing(String message) {
            this.state = "processing";
            this.message = message;
        }

        void complete(String message) {
            this.state = "complete";
            this.message = message;
        }

        void fail(String message) {
            this.state = "failed";
            this.message = message;
        }
    }

    record UploadTicket(String code, String url, long expiresAt) {
    }
}