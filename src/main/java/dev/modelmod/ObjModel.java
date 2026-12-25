package dev.modelmod;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Parses OBJ + MTL (GLB is handled by GlbLoader). Safe to run off the render thread. */
public class ObjModel {
    public record Vertex(float x, float y, float z, float u, float v, float nx, float ny, float nz) {}

    public static class Material {
        int r = 255, g = 255, b = 255;
        NativeImage image; // null = plain color
        public final List<Vertex[]> triangles = new ArrayList<>();
        final List<List<Vertex[]>> lods = new ArrayList<>(); // 0 = full detail
    }

    public final Map<String, Material> materials = new LinkedHashMap<>();
    public float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
    public float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
    public int triangleCount;
    private final Map<Path, NativeImage> imageCache = new HashMap<>();

    public static ObjModel load(Path obj) throws IOException {
        if (obj.getFileName().toString().toLowerCase().endsWith(".glb")) return GlbLoader.load(obj);
        ObjModel m = new ObjModel();
        List<float[]> pos = new ArrayList<>(), uv = new ArrayList<>(), norm = new ArrayList<>();
        Material current = m.materials.computeIfAbsent("", k -> new Material());

        // ISO_8859_1 never throws on odd bytes in comments or names
        for (String raw : Files.readAllLines(obj, StandardCharsets.ISO_8859_1)) {
            String line = raw.trim();
            String[] p = line.split("\\s+");
            switch (p[0]) {
                case "v" -> pos.add(floats(p, 3));
                case "vt" -> uv.add(floats(p, 2));
                case "vn" -> norm.add(floats(p, 3));
                case "mtllib" -> m.loadMtl(obj.resolveSibling(rest(line)));
                case "usemtl" -> current = m.materials.computeIfAbsent(rest(line), k -> new Material());
                case "f" -> {
                    // fan triangulation handles quads and convex polygons
                    for (int i = 2; i < p.length - 1; i++) {
                        m.addTriangle(current, new String[] {p[1], p[i], p[i + 1]}, pos, uv, norm);
                    }
                }
                default -> {}
            }
        }
        if (m.triangleCount == 0) throw new IOException("No faces found in file");
        return m;
    }

    private void addTriangle(Material mat, String[] corners, List<float[]> pos,
                             List<float[]> uv, List<float[]> norm) throws IOException {
        float[][] p = new float[3][], t = new float[3][], n = new float[3][];
        for (int i = 0; i < 3; i++) {
            String[] idx = corners[i].split("/");
            p[i] = get(pos, idx[0]);
            t[i] = idx.length > 1 && !idx[1].isEmpty() ? get(uv, idx[1]) : new float[] {0, 0};
            n[i] = idx.length > 2 ? get(norm, idx[2]) : null;
            t[i] = new float[] {t[i][0], 1 - t[i][1]}; // OBJ's V axis points up
        }
        emit(mat, p, t, n);
    }

    /** Adds one triangle. UVs are top-down; a null normal means "compute it". */
    void emit(Material mat, float[][] p, float[][] t, float[][] n) throws IOException {
        triangleCount++;
        // flat normal for files that have none
        float ax = p[1][0] - p[0][0], ay = p[1][1] - p[0][1], az = p[1][2] - p[0][2];
        float bx = p[2][0] - p[0][0], by = p[2][1] - p[0][1], bz = p[2][2] - p[0][2];
        float[] flat = {ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx};
        float len = (float) Math.sqrt(flat[0] * flat[0] + flat[1] * flat[1] + flat[2] * flat[2]);
        if (len > 0) for (int i = 0; i < 3; i++) flat[i] /= len;

        Vertex[] tri = new Vertex[3];
        for (int i = 0; i < 3; i++) {
            float[] nn = n[i] != null ? n[i] : flat;
            tri[i] = new Vertex(p[i][0], p[i][1], p[i][2], t[i][0], t[i][1], nn[0], nn[1], nn[2]);
            minX = Math.min(minX, p[i][0]); maxX = Math.max(maxX, p[i][0]);
            minY = Math.min(minY, p[i][1]); maxY = Math.max(maxY, p[i][1]);
            minZ = Math.min(minZ, p[i][2]); maxZ = Math.max(maxZ, p[i][2]);
        }
        mat.triangles.add(tri);
    }

    private void loadMtl(Path mtl) throws IOException {
        if (!Files.exists(mtl)) return;
        Material current = null;
        for (String raw : Files.readAllLines(mtl, StandardCharsets.ISO_8859_1)) {
            String line = raw.trim();
            String[] p = line.split("\\s+");
            if (p[0].equals("newmtl")) {
                current = materials.computeIfAbsent(rest(line), k -> new Material());
            } else if (current != null && p[0].equals("Kd") && p.length >= 4) {
                float[] c = floats(p, 3);
                current.r = (int) (c[0] * 255);
                current.g = (int) (c[1] * 255);
                current.b = (int) (c[2] * 255);
            } else if (current != null && p[0].equals("map_Kd")) {
                String name = rest(line);
                if (name.startsWith("-")) name = p[p.length - 1]; // skip map options
                Path png = mtl.resolveSibling(name.replace('\\', '/'));
                NativeImage loaded = imageCache.get(png);
                if (loaded != null) {
                    current.image = loaded;
                    current.r = current.g = current.b = 255;
                } else if (Files.exists(png) && name.toLowerCase().endsWith(".png")) {
                    try (InputStream in = Files.newInputStream(png)) {
                        current.image = NativeImage.read(in);
                        imageCache.put(png, current.image);
                        current.r = current.g = current.b = 255;
                    }
                }
            }
        }
    }

    /** Builds simpler versions by merging nearby vertices. Run off the render thread. */
    void buildLods() {
        float longest = Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ));
        for (Material m : materials.values()) m.lods.add(m.triangles);
        for (int cells : new int[] {96, 32}) {
            float cell = Math.max(longest, 1e-6f) / cells;
            // shared between materials so their edges stay joined
            Map<Long, Vertex> merged = new HashMap<>();
            for (Material m : materials.values()) {
                List<Vertex[]> out = new ArrayList<>();
                for (Vertex[] t : m.triangles) {
                    long a = key(t[0], cell), b = key(t[1], cell), c = key(t[2], cell);
                    if (a == b || b == c || a == c) continue; // collapsed to nothing
                    out.add(new Vertex[] {snap(merged, a, t[0]), snap(merged, b, t[1]), snap(merged, c, t[2])});
                }
                m.lods.add(out);
            }
        }
    }

    private long key(Vertex v, float cell) {
        long x = (long) ((v.x() - minX) / cell), y = (long) ((v.y() - minY) / cell), z = (long) ((v.z() - minZ) / cell);
        return x | (y << 20) | (z << 40);
    }

    private static Vertex snap(Map<Long, Vertex> merged, long key, Vertex v) {
        Vertex r = merged.computeIfAbsent(key, k -> v);
        return new Vertex(r.x(), r.y(), r.z(), v.u(), v.v(), v.nx(), v.ny(), v.nz());
    }

    private static String rest(String line) {
        int i = line.indexOf(' ');
        return i < 0 ? "" : line.substring(i + 1).trim();
    }

    private static float[] floats(String[] p, int n) throws IOException {
        if (p.length <= n) throw new IOException("Malformed line in model file");
        float[] f = new float[n];
        for (int i = 0; i < n; i++) f[i] = Float.parseFloat(p[i + 1]);
        return f;
    }

    private static float[] get(List<float[]> list, String index) throws IOException {
        int i = Integer.parseInt(index);
        i = i < 0 ? list.size() + i : i - 1; // negative = relative
        if (i < 0 || i >= list.size()) throw new IOException("Bad face index in model file");
        return list.get(i);
    }
}
