package net.renan.assetviewerplugin.minecraft;

import net.renan.assetviewerplugin.util.math.Vec;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.function.UnaryOperator;

public final class Mesh {

    private static final int STRIDE = 8;
    private final Map<Group, Vertices> groups = new LinkedHashMap<>();
    private final List<Bone> bones = new ArrayList<>();
    private int bone = -1;
    private int block = -1;
    private Vec origin = Vec.ZERO;
    private Group last;
    private Vertices lastData;

    static double shade(Vec[] points) {
        var n = points[1].sub(points[0]).cross(points[2].sub(points[0]));
        double x = Math.abs(n.x()), y = Math.abs(n.y()), z = Math.abs(n.z());
        return y >= z && y >= x ? (n.y() > 0 ? 1 : 0.5) : z >= x ? 0.8 : 0.6;
    }

    private static void vertex(Vertices data, Vec p, double[] uv, Vec color) {
        var v = data.floats;
        int i = data.size;
        v[i] = (float) p.x();
        v[i + 1] = (float) p.y();
        v[i + 2] = (float) p.z();
        v[i + 3] = (float) uv[0];
        v[i + 4] = (float) uv[1];
        v[i + 5] = (float) color.x();
        v[i + 6] = (float) color.y();
        v[i + 7] = (float) color.z();
        data.size = i + STRIDE;
    }

    private static void lock(Vec[] points, double[][] coords) {
        var n = points[1].sub(points[0]).cross(points[2].sub(points[0]));
        double x = Math.abs(n.x()), y = Math.abs(n.y()), z = Math.abs(n.z());
        for (int i = 0; i < points.length; i++) {
            var p = points[i];
            coords[i] = y >= x && y >= z ? new double[]{p.x(), n.y() > 0 ? p.z() : 1 - p.z()} :
                    z >= x ? new double[]{n.z() > 0 ? p.x() : 1 - p.x(), 1 - p.y()} :
                            new double[]{n.x() > 0 ? 1 - p.z() : p.z(), 1 - p.y()};
        }
    }

    int addBone(String name, int parent, Vec offset, Vec rotation) {
        bones.add(new Bone(name, parent, offset.array(), rotation.array()));
        return bones.size() - 1;
    }

    void useBone(int index) {
        bone = index;
    }

    void useBlock(int index) {
        block = index;
    }

    void moveTo(Vec position) {
        origin = position;
    }

    public List<Bone> bones() {
        return List.copyOf(bones);
    }

    public Set<String> materials() {
        var result = new LinkedHashSet<String>();
        groups.keySet().forEach(group -> result.add(group.material));
        return result;
    }

    void polygon(String material, Vec[] points, double[][] uv, Vec color) {
        if (last == null || last.bone != bone || last.block != block || !last.material.equals(material)) {
            last = new Group(material, bone, block);
            lastData = groups.computeIfAbsent(last, ignored -> new Vertices());
        }
        var data = lastData;
        data.reserve((points.length - 2) * 3 * STRIDE);
        for (int i = 2; i < points.length; i++) {
            vertex(data, points[0].add(origin), uv[0], color);
            vertex(data, points[i - 1].add(origin), uv[i - 1], color);
            vertex(data, points[i].add(origin), uv[i], color);
        }
    }

    void quad(String material, Vec min, Vec max, int[] corners, UnaryOperator<Vec> transform, double[] uv,
              double[] size, int turns, boolean shaded) {
        quad(material, min, max, corners, transform, uv, size, turns, shaded, Vec.ONE, false);
    }

    void quad(String material, Vec min, Vec max, int[] corners, UnaryOperator<Vec> transform, double[] uv,
              double[] size, int turns, boolean shaded, Vec tint, boolean uvLock) {
        var points = new Vec[4];
        var coords = new double[4][];
        for (int i = 0; i < 4; i++) {
            int t = Math.floorMod(i + turns, 4);
            points[i] = transform.apply(min.corner(max, corners[i]));
            coords[i] = new double[]{uv[t < 2 ? 0 : 2] / size[0], uv[t == 1 || t == 2 ? 3 : 1] / size[1]};
        }
        if (uvLock)
            lock(points, coords);
        polygon(material, points, coords, shaded ? tint.scale(shade(points)) : tint);
    }

    public Geometry build() {
        var all = ByteBuffer.allocate(groups.values().stream().mapToInt(data -> data.size).sum() * Float.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        var floats = all.asFloatBuffer();
        var parts = new ArrayList<Part>();
        groups.forEach((group, data) -> {
            parts.add(new Part(group.material, group.bone, group.block, floats.position() / STRIDE, data.size / STRIDE));
            floats.put(data.floats, 0, data.size);
        });
        return new Geometry(parts, all.array());
    }

    enum Face {
        NORTH(6, 4, 0, 2), SOUTH(3, 1, 5, 7), WEST(2, 0, 1, 3), EAST(7, 5, 4, 6), UP(2, 3, 7, 6), DOWN(1, 0, 4, 5);

        final int[] corners;

        Face(int... corners) {
            this.corners = corners;
        }

        String id() {
            return name().toLowerCase(Locale.ENGLISH);
        }
    }

    public record Bone(String name, int parent, double[] offset, double[] rotation) {
    }

    public record Part(String material, int bone, int block, int first, int count) {
    }

    public record Geometry(List<Part> parts, byte[] vertices) {
    }

    private record Group(String material, int bone, int block) {
    }

    private static final class Vertices {
        float[] floats = new float[64 * STRIDE];
        int size;

        void reserve(int count) {
            if (size + count > floats.length)
                floats = Arrays.copyOf(floats, Math.max(floats.length * 2, size + count));
        }
    }
}
