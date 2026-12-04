package cn.dogserver.skins;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Logger;
import javax.imageio.ImageIO;

/** Differential harness: rc14 skin upload payload/server vs the recovered Gradle source. */
public final class SkinUploadDifferentialTest {
    private static final String PAYLOAD = "cn.dogserver.skins.SkinUploadPayload";
    private static final String SERVER = "cn.dogserver.skins.SkinUploadServer";
    private static final String HANDLER = "cn.dogserver.skins.SkinUploadServer$UploadHandler";

    public static void main(String[] args) throws Throwable {
        Path rc14 = Path.of(args[0]);
        Path compiled = Path.of(args[1]);
        List<String> diffs = new ArrayList<>();
        StringBuilder transcript = new StringBuilder();
        int checks = 0;

        byte[] png64 = png(64, 64);
        byte[] png64x32 = png(64, 32);
        byte[] png32 = png(32, 32);

        try (Loader oldSide = new Loader(rc14); Loader newSide = new Loader(compiled)) {
            for (String name : List.of(PAYLOAD, SERVER, "cn.dogserver.skins.SkinUploadServer$UploadSession",
                    "cn.dogserver.skins.SkinUploadServer$UploadTicket", HANDLER)) {
                checks++;
                compareShape(name, oldSide, newSide, diffs);
            }
            checks++;
            compare(diffs, "payload-components", components(oldSide), components(newSide));
            checks++;
            compare(diffs, "server-nested", nested(oldSide.server), nested(newSide.server));

            for (Object[] scenario : List.of(
                    new Object[]{"Steve", true, "public", new byte[0]},
                    new Object[]{"a\r\nb", false, "private", new byte[]{1}},
                    new Object[]{"\u0130\u0131", false, "unlisted", new byte[200]},
                    new Object[]{"x", true, "secret", new byte[]{0, 1, 2}},
                    new Object[]{"", true, "", new byte[7]})) {
                checks++;
                String label = "payload[" + (String) scenario[0] + "," + scenario[1] + "," + scenario[2] + "]";
                String oldPayload = payloadTranscript(oldSide, scenario);
                String newPayload = payloadTranscript(newSide, scenario);
                compare(diffs, label, oldPayload, newPayload);
                transcript.append(label).append('=').append(oldPayload).append('\n');
            }

            String oldServer = serverTranscript(oldSide, png64, png64x32, png32);
            String newServer = serverTranscript(newSide, png64, png64x32, png32);
            checks += oldServer.split("\n").length;
            compare(diffs, "server", oldServer, newServer);
            transcript.append(oldServer);

            checks++;
            String oldClamp = clampTranscript(oldSide);
            String newClamp = clampTranscript(newSide);
            compare(diffs, "clamp", oldClamp, newClamp);
            transcript.append("clamp=").append(oldClamp).append('\n');

            if (!diffs.isEmpty()) {
                System.err.println("SKIN_UPLOAD_DIFFERENTIAL_FAIL checks=" + checks + " diffs=" + diffs.size());
                for (String d : diffs.subList(0, Math.min(8, diffs.size()))) {
                    System.err.println(d);
                }
                throw new AssertionError("Skin upload rc14 differential mismatch: " + diffs.size());
            }
            System.out.println("SKIN_UPLOAD_DIFFERENTIAL_PASS checks=" + checks + " digest=" + sha256(transcript.toString()));
        }
    }

    private static String payloadTranscript(Loader loader, Object[] scenario) throws Throwable {
        Class<?> payload = Class.forName(PAYLOAD, true, loader.loader);
        Method image = payload.getDeclaredMethod("image", byte[].class, String.class, boolean.class, String.class);
        image.setAccessible(true);
        Object value = image.invoke(null, scenario[3], scenario[0], scenario[1], scenario[2]);
        String contentType = (String) access(value, "contentType");
        byte[] bytes = (byte[]) access(value, "bytes");
        String boundary = contentType.substring("multipart/form-data; boundary=".length());
        String text = new String(bytes, StandardCharsets.ISO_8859_1).replace(boundary, "<B>");
        return "ct=" + contentType.replace(boundary, "<B>")
                + "|boundary=" + boundary.matches("DogSkin-[0-9a-f-]{36}")
                + "|body=" + text;
    }

    private static String serverTranscript(Loader loader, byte[] png64, byte[] png64x32, byte[] png32) throws Throwable {
        Class<?> serverClass = Class.forName(SERVER, true, loader.loader);
        Class<?> sessionClass = Class.forName("cn.dogserver.skins.SkinUploadServer$UploadSession", true, loader.loader);
        Class<?> handlerClass = Class.forName(HANDLER, true, loader.loader);
        Constructor<?> constructor = serverClass.getDeclaredConstructor(Logger.class, String.class, int.class, String.class,
                String.class, int.class, int.class, String.class, handlerClass);
        constructor.setAccessible(true);

        List<String> handled = new ArrayList<>();
        Object handler = Proxy.newProxyInstance(loader.loader, new Class<?>[]{handlerClass}, (proxy, method, args) -> {
            if (method.getName().equals("handle")) {
                byte[] body = (byte[]) args[1];
                handled.add("slim=" + args[2] + ";len=" + body.length + ";player=" + sessionCall(sessionClass, args[0], "playerName"));
                sessionCall(sessionClass, args[0], "complete", "done");
            }
            return null;
        });

        Object server = constructor.newInstance(Logger.getLogger("skin-test"), "127.0.0.1", 0, "", null, 5, 20_000,
                "<html>skin</html>", handler);
        invoke(server, "start");
        Field httpServerField = serverClass.getDeclaredField("server");
        httpServerField.setAccessible(true);
        int port = ((com.sun.net.httpserver.HttpServer) httpServerField.get(server)).getAddress().getPort();

        List<String> out = new ArrayList<>();
        out.add("local=" + invoke(server, "localUrl"));
        out.add("public=" + invoke(server, "publicUrl"));
        invoke(server, "updatePlayerUrl", new Class<?>[]{String.class}, "https://Example.COM///");
        out.add("public2=" + invoke(server, "publicUrl"));
        invoke(server, "updatePlayerUrl", new Class<?>[]{String.class}, (Object) null);
        out.add("public3=" + invoke(server, "publicUrl"));

        Object ticket = invoke(server, "createTicket", new Class<?>[]{UUID.class, String.class}, new UUID(7L, 9L), "Alice");
        String code = (String) access(ticket, "code");
        String url = (String) access(ticket, "url");
        long expires = (Long) access(ticket, "expiresAt");
        out.add("ticket.code=" + code.matches("[A-Z2-9]{8}"));
        out.add("ticket.url=" + url.replace(code, "<CODE>"));
        out.add("ticket.ttl=" + (expires - System.currentTimeMillis() >= 299_000L && expires - System.currentTimeMillis() <= 301_000L));
        out.add("sessions=" + sessionCount(server));

        String base = "http://127.0.0.1:" + port;
        out.add("status.ok=" + http("GET", base + "/api/status?code=" + code, null, null).replace(code, "<CODE>"));
        out.add("status.lower=" + http("GET", base + "/api/status?code=" + code.toLowerCase(), null, null).replace(code, "<CODE>"));
        out.add("status.unknown=" + http("GET", base + "/api/status?code=ZZZZZZZZ", null, null));
        out.add("status.post=" + http("POST", base + "/api/status?code=" + code, null, new byte[0]));
        out.add("page.get=" + http("GET", base + "/", null, null));
        out.add("page.post=" + http("POST", base + "/", "text/plain", new byte[0]));

        out.add("upload.nonpng=" + http("POST", base + "/api/upload?code=" + code, "text/plain", new byte[0]).replace(code, "<CODE>"));
        out.add("upload.big=" + http("POST", base + "/api/upload?code=" + code, "image/png", new byte[20_001]).replace(code, "<CODE>"));
        out.add("upload.short=" + http("POST", base + "/api/upload?code=" + code, "image/png", new byte[10]).replace(code, "<CODE>"));
        out.add("upload.dims=" + http("POST", base + "/api/upload?code=" + code, "image/png", png32).replace(code, "<CODE>"));
        out.add("upload.ok=" + http("POST", base + "/api/upload?code=" + code + "&model=slim", "image/png", png64).replace(code, "<CODE>"));
        out.add("upload.dup=" + http("POST", base + "/api/upload?code=" + code, "image/png", png64).replace(code, "<CODE>"));
        out.add("handled=" + String.join(";", handled));

        Object ticket2 = invoke(server, "createTicket", new Class<?>[]{UUID.class, String.class}, new UUID(0L, 5L), "Bob");
        String code2 = (String) access(ticket2, "code");
        out.add("upload.classic=" + http("POST", base + "/api/upload?code=" + code2, "image/png", png64x32).replace(code2, "<CODE>"));
        out.add("handled2=" + String.join(";", handled));
        out.add("sessions2=" + sessionCount(server));

        for (int i = 0; i < 512; i++) {
            invoke(server, "createTicket", new Class<?>[]{UUID.class, String.class}, new UUID(1000L + i, 1L), "P" + i);
        }
        out.add("sessions.cap=" + sessionCount(server));
        out.add("first.evicted=" + http("GET", base + "/api/status?code=" + code, null, null));

        invoke(server, "close");
        out.add("sessions.closed=" + sessionCount(server));
        return String.join("\n", out);
    }

    private static String clampTranscript(Loader loader) throws Throwable {
        Class<?> serverClass = Class.forName(SERVER, true, loader.loader);
        Class<?> handlerClass = Class.forName(HANDLER, true, loader.loader);
        Constructor<?> constructor = serverClass.getDeclaredConstructor(Logger.class, String.class, int.class, String.class,
                String.class, int.class, int.class, String.class, handlerClass);
        constructor.setAccessible(true);
        Object noop = Proxy.newProxyInstance(loader.loader, new Class<?>[]{handlerClass}, (proxy, method, args) -> null);
        StringBuilder out = new StringBuilder();
        for (int[] config : new int[][]{{0, 1}, {100, 2_000_000}, {30, 16_384}, {31, 1_048_576}, {-3, 8_192}}) {
            Object server = constructor.newInstance(Logger.getLogger("skin-clamp"), "127.0.0.1", 0, "", null,
                    config[0], config[1], "<html>skin</html>", noop);
            out.append(config[0]).append('/').append(config[1]).append('=')
                    .append(fieldValue(server, "ticketLifetimeMillis")).append(',').append(fieldValue(server, "maxUploadBytes")).append(';');
            Field executor = serverClass.getDeclaredField("executor");
            executor.setAccessible(true);
            ((java.util.concurrent.ExecutorService) executor.get(server)).shutdownNow();
        }
        return out.toString();
    }

    private static String http(String method, String url, String contentType, byte[] body) {
        try {
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            if (contentType != null) {
                connection.setRequestProperty("Content-Type", contentType);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Length", String.valueOf(body.length));
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body);
                }
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String text = stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return status + "|" + connection.getHeaderField("Content-Type") + "|" + connection.getHeaderField("Cache-Control")
                    + "|" + connection.getHeaderField("X-Content-Type-Options") + "|" + text;
        } catch (Throwable t) {
            return "EX:" + t.getClass().getName() + "(" + t.getMessage() + ")";
        }
    }

    private static String sessionCall(Class<?> sessionClass, Object session, String name, String argument) throws Exception {
        Method method = sessionClass.getDeclaredMethod(name, String.class);
        method.setAccessible(true);
        method.invoke(session, argument);
        return "";
    }

    private static String sessionCall(Class<?> sessionClass, Object session, String name) throws Exception {
        Method method = sessionClass.getDeclaredMethod(name);
        method.setAccessible(true);
        return String.valueOf(method.invoke(session));
    }

    private static int sessionCount(Object server) throws Exception {
        Field field = server.getClass().getDeclaredField("sessions");
        field.setAccessible(true);
        return ((Map<?, ?>) field.get(server)).size();
    }

    private static Object fieldValue(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static Object access(Object target, String name) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    private static Object invoke(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> type = target.getClass();
        Method method = type.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(target, args);
    }

    private static Object invoke(Object target, String name) throws Exception {
        return invoke(target, name, new Class<?>[0]);
    }

    private static String components(Loader loader) throws Exception {
        Class<?> payload = Class.forName(PAYLOAD, true, loader.loader);
        List<String> parts = new ArrayList<>();
        for (java.lang.reflect.RecordComponent component : payload.getRecordComponents()) {
            parts.add(component.getName() + ":" + component.getType().getName());
        }
        return String.join(",", parts);
    }

    private static byte[] png(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, 0xFF000000 | (x * 4) << 16 | (y * 4) << 8 | (x + y) & 0xFF);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static void compareShape(String name, Loader oldSide, Loader newSide, List<String> diffs) throws Exception {
        Class<?> a = Class.forName(name, true, oldSide.loader);
        Class<?> b = Class.forName(name, true, newSide.loader);
        compare(diffs, name + ".shape", shape(a), shape(b));
    }

    private static String shape(Class<?> type) {
        List<String> lines = new ArrayList<>();
        lines.add("mod=" + Modifier.toString(type.getModifiers()) + "|" + (type.getSuperclass() == null ? "-" : type.getSuperclass().getName()));
        lines.add("interfaces=" + Arrays.toString(Arrays.stream(type.getInterfaces()).map(Class::getName).sorted().toArray()));
        for (Field field : type.getDeclaredFields()) {
            if (!field.isSynthetic()) {
                lines.add("field=" + field.getName() + ":" + field.getType().getName() + ":" + Modifier.toString(field.getModifiers()));
            }
        }
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (!constructor.isSynthetic()) {
                lines.add("ctor=" + Arrays.toString(Arrays.stream(constructor.getParameterTypes()).map(Class::getName).toArray()) + ":" + Modifier.toString(constructor.getModifiers()));
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (!method.isSynthetic() && !method.isBridge()) {
                lines.add("method=" + method.getName() + Arrays.toString(Arrays.stream(method.getParameterTypes()).map(Class::getName).toArray())
                        + "->" + method.getReturnType().getName() + ":" + Modifier.toString(method.getModifiers()));
            }
        }
        lines.sort(Comparator.naturalOrder());
        return String.join(";", lines);
    }

    private static String nested(Class<?> type) {
        List<String> names = new ArrayList<>();
        for (Class<?> nested : type.getDeclaredClasses()) {
            names.add(nested.getName());
        }
        names.sort(Comparator.naturalOrder());
        return String.join(",", names);
    }

    private static void compare(List<String> diffs, String label, String a, String b) {
        if (!Objects.equals(a, b)) {
            diffs.add(label + "\n  old=" + a + "\n  new=" + b);
        }
    }

    private static String sha256(String value) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) {
            hex.append(String.format("%02x", b & 0xff));
        }
        return hex.toString();
    }

    private static final class Loader implements AutoCloseable {
        private final URLClassLoader loader;
        private final Class<?> server;

        Loader(Path path) throws Exception {
            this.loader = new URLClassLoader(new URL[]{path.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
            this.server = Class.forName(SERVER, true, this.loader);
        }

        @Override
        public void close() throws Exception {
            this.loader.close();
        }
    }
}
