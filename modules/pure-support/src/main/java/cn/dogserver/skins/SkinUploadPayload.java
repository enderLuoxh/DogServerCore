package cn.dogserver.skins;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

record SkinUploadPayload(String contentType, byte[] bytes) {
    static SkinUploadPayload image(byte[] image, String name, boolean slim, String visibility) throws IOException {
        String boundary = "DogSkin-" + UUID.randomUUID();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        field(out, boundary, "name", name.replaceAll("[\\r\\n]", ""));
        field(out, boundary, "variant", slim ? "slim" : "classic");
        field(out, boundary, "visibility", switch (visibility) {
            case "public", "private" -> visibility;
            default -> "unlisted";
        });
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(image);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return new SkinUploadPayload("multipart/form-data; boundary=" + boundary, out.toByteArray());
    }

    private static void field(ByteArrayOutputStream out, String boundary, String name, String value) throws IOException {
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
}