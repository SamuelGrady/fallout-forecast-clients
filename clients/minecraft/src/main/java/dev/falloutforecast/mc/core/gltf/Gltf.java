package dev.falloutforecast.mc.core.gltf;

import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.math.Mat4;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Binary glTF 2.0 (GLB) loader for the exported asset pack: node hierarchy (names drive animation),
 * triangle meshes (POSITION / NORMAL / TEXCOORD_0 / COLOR_0 / indices), PBR base colour + emissive
 * materials (KHR_materials_unlit, KHR_materials_emissive_strength) and embedded PNG images.
 */
public final class Gltf {
    public final List<Node> nodes = new ArrayList<>();
    public final List<Integer> roots = new ArrayList<>();
    public final List<Mesh> meshes = new ArrayList<>();
    public final List<Material> materials = new ArrayList<>();
    public final List<byte[]> images = new ArrayList<>();
    /** texture index → {image index, nearest filter? 1 : 0} */
    public final List<int[]> textures = new ArrayList<>();
    private final Map<String, Integer> byName = new HashMap<>();
    public final String name;

    public static final class Node {
        public String name = "";
        public int mesh = -1;
        public final List<Integer> children = new ArrayList<>();
        public int parent = -1;
        public float[] t = {0, 0, 0}, r = {0, 0, 0, 1}, s = {1, 1, 1};
        public float[] matrix;

        public Mat4 local() {
            if (matrix != null) return Mat4.of(matrix);
            return Mat4.trs(t, r, s);
        }
    }

    public static final class Primitive {
        public float[] positions, normals, uvs, colors;
        public int[] indices;
        public int material = -1;
        public float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        public float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;

        public int vertexCount() {
            return positions.length / 3;
        }
    }

    public static final class Mesh {
        public String name = "";
        public final List<Primitive> primitives = new ArrayList<>();
    }

    public static final class Material {
        public String name = "";
        public float[] baseColor = {1, 1, 1, 1};
        public float[] emissive = {0, 0, 0};
        public int baseTexture = -1;
        public boolean unlit, doubleSided;
        /** OPAQUE, MASK, BLEND */
        public String alphaMode = "OPAQUE";
        public float alphaCutoff = 0.5f;
        public float metallic, roughness = 1;
    }

    private Gltf(String name) {
        this.name = name;
    }

    public int node(String name) {
        return byName.getOrDefault(name, -1);
    }

    public static Gltf parse(String name, byte[] glb) {
        ByteBuffer b = ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN);
        if (glb.length < 20 || b.getInt(0) != 0x46546C67) throw new IllegalArgumentException(name + ": not a GLB");
        int jsonLen = b.getInt(12);
        if (b.getInt(16) != 0x4E4F534A) throw new IllegalArgumentException(name + ": first chunk is not JSON");
        String json = new String(glb, 20, jsonLen, StandardCharsets.UTF_8);
        int binStart = 20 + jsonLen;
        ByteBuffer bin = null;
        if (binStart + 8 <= glb.length) {
            int binLen = b.getInt(binStart);
            bin = ByteBuffer.wrap(glb, binStart + 8, binLen).slice().order(ByteOrder.LITTLE_ENDIAN);
        }
        Gltf g = new Gltf(name);
        g.load(Json.parseObject(json), bin);
        return g;
    }

    private void load(Map<String, Object> j, ByteBuffer bin) {
        List<Object> bufferViews = Json.list(j, "bufferViews");
        List<Object> accessors = Json.list(j, "accessors");
        for (Object o : Json.list(j, "images")) {
            Map<String, Object> im = Json.asObj(o);
            if (im.get("bufferView") instanceof Number n && bin != null) {
                Map<String, Object> bv = Json.asObj(bufferViews.get(n.intValue()));
                int off = Json.integer(bv, "byteOffset", 0), len = Json.integer(bv, "byteLength", 0);
                byte[] data = new byte[len];
                bin.get(off, data);
                images.add(data);
            } else {
                images.add(null);
            }
        }
        List<Object> samplers = Json.list(j, "samplers");
        for (Object o : Json.list(j, "textures")) {
            Map<String, Object> t = Json.asObj(o);
            int src = Json.integer(t, "source", -1);
            int nearest = 0;
            if (t.get("sampler") instanceof Number sn && sn.intValue() < samplers.size()) {
                nearest = Json.integer(samplers.get(sn.intValue()), "magFilter", 9729) == 9728 ? 1 : 0;
            }
            textures.add(new int[] {src, nearest});
        }
        for (Object o : Json.list(j, "materials")) {
            Map<String, Object> m = Json.asObj(o);
            Material mat = new Material();
            mat.name = Json.str(m, "name", "");
            Map<String, Object> pbr = Json.asObj(m.get("pbrMetallicRoughness"));
            if (pbr.get("baseColorFactor") != null) mat.baseColor = Json.floats(pbr.get("baseColorFactor"));
            if (pbr.get("baseColorTexture") instanceof Map<?, ?> bt) mat.baseTexture = Json.integer(bt, "index", -1);
            mat.metallic = (float) Json.num(pbr, "metallicFactor", 1);
            mat.roughness = (float) Json.num(pbr, "roughnessFactor", 1);
            if (m.get("emissiveFactor") != null) mat.emissive = Json.floats(m.get("emissiveFactor"));
            Map<String, Object> ext = Json.asObj(m.get("extensions"));
            if (ext.containsKey("KHR_materials_unlit")) mat.unlit = true;
            if (ext.get("KHR_materials_emissive_strength") instanceof Map<?, ?> es) {
                float k = (float) Json.num(es, "emissiveStrength", 1);
                for (int i = 0; i < 3; i++) mat.emissive[i] *= k;
            }
            mat.alphaMode = Json.str(m, "alphaMode", "OPAQUE");
            mat.alphaCutoff = (float) Json.num(m, "alphaCutoff", 0.5);
            mat.doubleSided = Json.bool(m, "doubleSided", false);
            materials.add(mat);
        }
        for (Object o : Json.list(j, "meshes")) {
            Map<String, Object> m = Json.asObj(o);
            Mesh mesh = new Mesh();
            mesh.name = Json.str(m, "name", "");
            for (Object po : Json.list(m, "primitives")) {
                Map<String, Object> p = Json.asObj(po);
                int mode = Json.integer(p, "mode", 4);
                if (mode != 4) continue; // triangles only
                Map<String, Object> attrs = Json.asObj(p.get("attributes"));
                Primitive prim = new Primitive();
                prim.material = Json.integer(p, "material", -1);
                prim.positions = floats(accessors, bufferViews, bin, attrs.get("POSITION"));
                if (prim.positions == null) continue;
                prim.normals = floats(accessors, bufferViews, bin, attrs.get("NORMAL"));
                prim.uvs = floats(accessors, bufferViews, bin, attrs.get("TEXCOORD_0"));
                float[] col = floats(accessors, bufferViews, bin, attrs.get("COLOR_0"));
                if (col != null) {
                    int comps = accessorComps(accessors, attrs.get("COLOR_0"));
                    if (comps == 3) {
                        float[] c4 = new float[col.length / 3 * 4];
                        for (int i = 0, k = 0; i < col.length; i += 3, k += 4) {
                            c4[k] = col[i];
                            c4[k + 1] = col[i + 1];
                            c4[k + 2] = col[i + 2];
                            c4[k + 3] = 1;
                        }
                        col = c4;
                    }
                }
                prim.colors = col;
                if (p.get("indices") != null) {
                    prim.indices = ints(accessors, bufferViews, bin, p.get("indices"));
                } else {
                    prim.indices = new int[prim.positions.length / 3];
                    for (int i = 0; i < prim.indices.length; i++) prim.indices[i] = i;
                }
                for (int i = 0; i < prim.positions.length; i += 3) {
                    prim.minX = Math.min(prim.minX, prim.positions[i]);
                    prim.maxX = Math.max(prim.maxX, prim.positions[i]);
                    prim.minY = Math.min(prim.minY, prim.positions[i + 1]);
                    prim.maxY = Math.max(prim.maxY, prim.positions[i + 1]);
                    prim.minZ = Math.min(prim.minZ, prim.positions[i + 2]);
                    prim.maxZ = Math.max(prim.maxZ, prim.positions[i + 2]);
                }
                if (prim.normals == null) prim.normals = flatNormals(prim);
                mesh.primitives.add(prim);
            }
            meshes.add(mesh);
        }
        List<Object> ns = Json.list(j, "nodes");
        for (Object o : ns) {
            Map<String, Object> n = Json.asObj(o);
            Node node = new Node();
            node.name = Json.str(n, "name", "");
            node.mesh = Json.integer(n, "mesh", -1);
            for (Object c : Json.list(n, "children")) node.children.add(((Number) c).intValue());
            if (n.get("translation") != null) node.t = Json.floats(n.get("translation"));
            if (n.get("rotation") != null) node.r = Json.floats(n.get("rotation"));
            if (n.get("scale") != null) node.s = Json.floats(n.get("scale"));
            if (n.get("matrix") != null) node.matrix = Json.floats(n.get("matrix"));
            nodes.add(node);
        }
        for (int i = 0; i < nodes.size(); i++) {
            for (int c : nodes.get(i).children) if (c < nodes.size()) nodes.get(c).parent = i;
            byName.putIfAbsent(nodes.get(i).name, i);
        }
        List<Object> scenes = Json.list(j, "scenes");
        int scene = Json.integer(j, "scene", 0);
        if (!scenes.isEmpty() && scene < scenes.size()) {
            for (Object r : Json.list(scenes.get(scene), "nodes")) roots.add(((Number) r).intValue());
        } else {
            for (int i = 0; i < nodes.size(); i++) if (nodes.get(i).parent < 0) roots.add(i);
        }
    }

    private static int accessorComps(List<Object> accessors, Object idx) {
        if (!(idx instanceof Number n)) return 0;
        return comps(Json.str(accessors.get(n.intValue()), "type", "SCALAR"));
    }

    private static int comps(String type) {
        return switch (type) {
            case "SCALAR" -> 1;
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4", "MAT2" -> 4;
            case "MAT3" -> 9;
            case "MAT4" -> 16;
            default -> 1;
        };
    }

    private static int compSize(int ct) {
        return switch (ct) {
            case 5120, 5121 -> 1;
            case 5122, 5123 -> 2;
            default -> 4;
        };
    }

    private static double readComp(ByteBuffer bin, int at, int ct, boolean normalized) {
        return switch (ct) {
            case 5126 -> bin.getFloat(at);
            case 5121 -> normalized ? (bin.get(at) & 0xFF) / 255.0 : bin.get(at) & 0xFF;
            case 5120 -> normalized ? Math.max(bin.get(at) / 127.0, -1) : bin.get(at);
            case 5123 -> normalized ? (bin.getShort(at) & 0xFFFF) / 65535.0 : bin.getShort(at) & 0xFFFF;
            case 5122 -> normalized ? Math.max(bin.getShort(at) / 32767.0, -1) : bin.getShort(at);
            case 5125 -> bin.getInt(at) & 0xFFFFFFFFL;
            default -> 0;
        };
    }

    private static float[] floats(List<Object> accessors, List<Object> views, ByteBuffer bin, Object idx) {
        if (!(idx instanceof Number n) || bin == null) return null;
        Map<String, Object> a = Json.asObj(accessors.get(n.intValue()));
        int count = Json.integer(a, "count", 0);
        int c = comps(Json.str(a, "type", "SCALAR"));
        int ct = Json.integer(a, "componentType", 5126);
        boolean norm = Json.bool(a, "normalized", false) || ct != 5126;
        float[] out = new float[count * c];
        if (!(a.get("bufferView") instanceof Number bvi)) return out;
        Map<String, Object> bv = Json.asObj(views.get(bvi.intValue()));
        int base = Json.integer(bv, "byteOffset", 0) + Json.integer(a, "byteOffset", 0);
        int stride = Json.integer(bv, "byteStride", 0);
        int cs = compSize(ct);
        if (stride == 0) stride = cs * c;
        for (int i = 0; i < count; i++)
            for (int k = 0; k < c; k++) out[i * c + k] = (float) readComp(bin, base + i * stride + k * cs, ct, norm && ct != 5126);
        return out;
    }

    private static int[] ints(List<Object> accessors, List<Object> views, ByteBuffer bin, Object idx) {
        Map<String, Object> a = Json.asObj(accessors.get(((Number) idx).intValue()));
        int count = Json.integer(a, "count", 0);
        int ct = Json.integer(a, "componentType", 5125);
        Map<String, Object> bv = Json.asObj(views.get(Json.integer(a, "bufferView", 0)));
        int base = Json.integer(bv, "byteOffset", 0) + Json.integer(a, "byteOffset", 0);
        int cs = compSize(ct);
        int stride = Json.integer(bv, "byteStride", 0);
        if (stride == 0) stride = cs;
        int[] out = new int[count];
        for (int i = 0; i < count; i++) out[i] = (int) readComp(bin, base + i * stride, ct, false);
        return out;
    }

    private static float[] flatNormals(Primitive p) {
        float[] n = new float[p.positions.length];
        float[] v = p.positions;
        for (int i = 0; i + 2 < p.indices.length; i += 3) {
            int a = p.indices[i] * 3, b = p.indices[i + 1] * 3, c = p.indices[i + 2] * 3;
            float ux = v[b] - v[a], uy = v[b + 1] - v[a + 1], uz = v[b + 2] - v[a + 2];
            float wx = v[c] - v[a], wy = v[c + 1] - v[a + 1], wz = v[c + 2] - v[a + 2];
            float nx = uy * wz - uz * wy, ny = uz * wx - ux * wz, nz = ux * wy - uy * wx;
            for (int k : new int[] {a, b, c}) {
                n[k] += nx;
                n[k + 1] += ny;
                n[k + 2] += nz;
            }
        }
        for (int i = 0; i < n.length; i += 3) {
            float l = (float) Math.sqrt(n[i] * n[i] + n[i + 1] * n[i + 1] + n[i + 2] * n[i + 2]);
            if (l > 1e-12f) {
                n[i] /= l;
                n[i + 1] /= l;
                n[i + 2] /= l;
            } else {
                n[i + 1] = 1;
            }
        }
        return n;
    }

    /** World matrices for every node, given optional per-node local overrides (animation). */
    public Mat4[] worldMatrices(Mat4 root, java.util.function.IntFunction<Mat4> localOverride) {
        Mat4[] out = new Mat4[nodes.size()];
        for (int r : roots) walk(r, root, out, localOverride);
        return out;
    }

    private void walk(int i, Mat4 parent, Mat4[] out, java.util.function.IntFunction<Mat4> override) {
        Mat4 local = override != null ? override.apply(i) : null;
        if (local == null) local = nodes.get(i).local();
        Mat4 w = Mat4.mul(parent, local);
        out[i] = w;
        for (int c : nodes.get(i).children) walk(c, w, out, override);
    }

    public int triangleCount() {
        int n = 0;
        for (Mesh m : meshes) for (Primitive p : m.primitives) n += p.indices.length / 3;
        return n;
    }
}
