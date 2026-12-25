package dev.modelmod;

import com.google.gson.*;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Reads binary glTF 2.0: static meshes, node transforms, base color. */
class GlbLoader {
    private final ObjModel model = new ObjModel();
    private JsonObject json;
    private final java.util.Map<Integer, NativeImage> imageCache = new java.util.HashMap<>();
    private ByteBuffer bin;

    static ObjModel load(Path file) throws IOException {
        GlbLoader loader = new GlbLoader();
        loader.read(Files.readAllBytes(file));
        return loader.model;
    }

    private void read(byte[] bytes) throws IOException {
        ByteBuffer data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (bytes.length < 20 || data.getInt(0) != 0x46546C67 || data.getInt(4) != 2) {
            throw new IOException("Not a GLB 2.0 file");
        }
        int jsonLength = data.getInt(12);
        json = JsonParser.parseString(new String(bytes, 20, jsonLength, StandardCharsets.UTF_8)).getAsJsonObject();
        int binStart = 20 + jsonLength + 8;
        if (binStart > bytes.length) throw new IOException("GLB has no embedded data");
        bin = ByteBuffer.wrap(bytes, binStart, bytes.length - binStart).slice().order(ByteOrder.LITTLE_ENDIAN);

        if (json.has("extensionsRequired")) {
            for (JsonElement e : json.getAsJsonArray("extensionsRequired")) {
                if (e.getAsString().contains("compression")) {
                    throw new IOException("Compressed GLB. Re-export without compression");
                }
            }
        }

        if (json.has("scenes")) {
            JsonObject scene = item("scenes", num(json, "scene", 0));
            for (JsonElement n : scene.getAsJsonArray("nodes")) node(n.getAsInt(), new Matrix4f(), 0);
        } else {
            for (int i = 0; i < json.getAsJsonArray("meshes").size(); i++) mesh(i, new Matrix4f());
        }
        if (model.triangleCount == 0) throw new IOException("No triangle meshes found");
    }

    private JsonObject item(String array, int index) {
        return json.getAsJsonArray(array).get(index).getAsJsonObject();
    }

    private static int num(JsonObject o, String key, int fallback) {
        return o.has(key) ? o.get(key).getAsInt() : fallback;
    }

    private static float[] array(JsonObject o, String key, float... fallback) {
        if (!o.has(key)) return fallback;
        JsonArray a = o.getAsJsonArray(key);
        float[] f = new float[a.size()];
        for (int i = 0; i < f.length; i++) f[i] = a.get(i).getAsFloat();
        return f;
    }

    private void node(int index, Matrix4f parent, int depth) throws IOException {
        if (depth > 100) throw new IOException("Node tree too deep");
        JsonObject node = item("nodes", index);
        Matrix4f world = new Matrix4f(parent);
        if (node.has("matrix")) {
            world.mul(new Matrix4f().set(array(node, "matrix"))); // column-major, same as JOML
        } else {
            float[] t = array(node, "translation", 0, 0, 0);
            float[] r = array(node, "rotation", 0, 0, 0, 1);
            float[] s = array(node, "scale", 1, 1, 1);
            world.translate(t[0], t[1], t[2])
                    .rotate(new org.joml.Quaternionf(r[0], r[1], r[2], r[3]))
                    .scale(s[0], s[1], s[2]);
        }
        // skinned meshes ignore their node transform (glTF spec)
        if (node.has("mesh")) mesh(node.get("mesh").getAsInt(), node.has("skin") ? new Matrix4f() : world);
        if (node.has("children")) {
            for (JsonElement c : node.getAsJsonArray("children")) node(c.getAsInt(), world, depth + 1);
        }
    }

    private void mesh(int index, Matrix4f transform) throws IOException {
        Matrix3f normalMatrix = transform.normal(new Matrix3f());
        for (JsonElement element : item("meshes", index).getAsJsonArray("primitives")) {
            JsonObject prim = element.getAsJsonObject();
            if (num(prim, "mode", 4) != 4) continue; // triangles only
            JsonObject attr = prim.getAsJsonObject("attributes");

            int materialIndex = num(prim, "material", -1);
            ObjModel.Material mat = model.materials.get("glb" + materialIndex);
            int uvSet = 0;
            JsonObject pbr = null;
            if (materialIndex >= 0) {
                JsonObject m = item("materials", materialIndex);
                pbr = m.has("pbrMetallicRoughness") ? m.getAsJsonObject("pbrMetallicRoughness") : null;
            }
            JsonObject texture = pbr != null && pbr.has("baseColorTexture")
                    ? pbr.getAsJsonObject("baseColorTexture") : null;
            if (texture != null) uvSet = num(texture, "texCoord", 0);
            if (mat == null) {
                mat = new ObjModel.Material();
                if (pbr != null) {
                    float[] c = array(pbr, "baseColorFactor", 1, 1, 1, 1);
                    mat.r = srgb(c[0]);
                    mat.g = srgb(c[1]);
                    mat.b = srgb(c[2]);
                }
                if (texture != null) mat.image = imageCache.computeIfAbsent(texture.get("index").getAsInt(), this::image);
                model.materials.put("glb" + materialIndex, mat);
            }

            float[][] pos = accessor(attr.get("POSITION").getAsInt());
            float[][] norm = attr.has("NORMAL") ? accessor(attr.get("NORMAL").getAsInt()) : null;
            String uvName = "TEXCOORD_" + uvSet;
            float[][] uv = attr.has(uvName) ? accessor(attr.get(uvName).getAsInt()) : null;
            float[][] indices = prim.has("indices") ? accessor(prim.get("indices").getAsInt()) : null;

            int count = indices != null ? indices.length : pos.length;
            for (int i = 0; i + 2 < count; i += 3) {
                float[][] p = new float[3][], t = new float[3][], n = new float[3][];
                for (int k = 0; k < 3; k++) {
                    int v = indices != null ? (int) indices[i + k][0] : i + k;
                    Vector3f point = transform.transformPosition(new Vector3f(pos[v][0], pos[v][1], pos[v][2]));
                    p[k] = new float[] {point.x, point.y, point.z};
                    t[k] = uv != null ? uv[v] : new float[] {0, 0};
                    if (norm != null) {
                        Vector3f d = normalMatrix.transform(new Vector3f(norm[v][0], norm[v][1], norm[v][2])).normalize();
                        n[k] = new float[] {d.x, d.y, d.z};
                    }
                }
                model.emit(mat, p, t, n);
            }
        }
    }

    private static int srgb(float linear) {
        return (int) (Math.pow(Math.max(0, Math.min(1, linear)), 1 / 2.2) * 255);
    }

    private float[][] accessor(int index) throws IOException {
        JsonObject a = item("accessors", index);
        if (a.has("sparse") || !a.has("bufferView")) throw new IOException("Sparse GLB data isn't supported");
        JsonObject view = item("bufferViews", a.get("bufferView").getAsInt());
        int type = a.get("componentType").getAsInt();
        int size = switch (type) { case 5120, 5121 -> 1; case 5122, 5123 -> 2; default -> 4; };
        int parts = switch (a.get("type").getAsString()) {
            case "SCALAR" -> 1; case "VEC2" -> 2; case "VEC3" -> 3; default -> 4;
        };
        int count = a.get("count").getAsInt();
        int stride = num(view, "byteStride", size * parts);
        int start = num(view, "byteOffset", 0) + num(a, "byteOffset", 0);
        boolean normalized = a.has("normalized") && a.get("normalized").getAsBoolean();

        float[][] out = new float[count][parts];
        for (int i = 0; i < count; i++) {
            for (int j = 0; j < parts; j++) {
                int at = start + i * stride + j * size;
                float value = switch (type) {
                    case 5120 -> bin.get(at);
                    case 5121 -> bin.get(at) & 0xFF;
                    case 5122 -> bin.getShort(at);
                    case 5123 -> bin.getShort(at) & 0xFFFF;
                    case 5125 -> bin.getInt(at);
                    default -> bin.getFloat(at);
                };
                if (normalized) {
                    value /= switch (type) { case 5120 -> 127f; case 5121 -> 255f; case 5122 -> 32767f; default -> 65535f; };
                }
                out[i][j] = value;
            }
        }
        return out;
    }

    /** Decodes an embedded PNG or JPEG. Returns null (plain color) for other formats. */
    private NativeImage image(int textureIndex) {
        JsonObject texture = item("textures", textureIndex);
        if (!texture.has("source")) return null;
        JsonObject image = item("images", texture.get("source").getAsInt());
        if (!image.has("bufferView")) return null;
        JsonObject view = item("bufferViews", image.get("bufferView").getAsInt());
        int length = view.get("byteLength").getAsInt();
        byte[] bytes = new byte[length];
        bin.get(num(view, "byteOffset", 0), bytes);
        try {
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes));
            if (decoded == null) return null;
            NativeImage result = new NativeImage(decoded.getWidth(), decoded.getHeight(), false);
            for (int y = 0; y < decoded.getHeight(); y++) {
                for (int x = 0; x < decoded.getWidth(); x++) result.setPixel(x, y, decoded.getRGB(x, y));
            }
            return result;
        } catch (IOException e) {
            return null;
        }
    }
}
