package net.renan.assetviewerplugin.minecraft;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.renan.assetviewerplugin.util.math.Vec;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;

public final class BedrockModelReader {

    public static void read(JsonObject file, Mesh mesh) {
        var geometry = file.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        var description = geometry.getAsJsonObject("description");
        double[] size = {number(description, "texture_width", 64), number(description, "texture_height", 64)};

        var bones = new LinkedHashMap<String, JsonObject>();
        for (var bone : geometry.getAsJsonArray("bones"))
            bones.put(bone.getAsJsonObject().get("name").getAsString(), bone.getAsJsonObject());

        for (var bone : bones.values()) {
            if (!bone.has("cubes"))
                continue;
            var boneTransform = transform(bone, bones, 0);
            for (var entry : bone.getAsJsonArray("cubes")) {
                var cube = entry.getAsJsonObject();
                Vec origin = Vec.of(cube.get("origin")), dimensions = Vec.of(cube.get("size"));
                var inflate = Vec.ONE.scale(number(cube, "inflate", number(bone, "inflate", 0)));
                var corner = new Vec(-origin.x() - dimensions.x(), origin.y(), origin.z());
                var turn = rotation(cube);
                UnaryOperator<Vec> transform = p -> boneTransform.apply(turn.apply(p));
                var mirrorSource = cube.has("mirror") ? cube : bone;
                boolean mirror = mirrorSource.has("mirror") && mirrorSource.get("mirror").getAsBoolean();

                for (var face : Mesh.Face.values()) {
                    double[] uv;
                    int turns = 0;
                    if (cube.get("uv") instanceof JsonArray box) {
                        uv = boxUv(face, box.get(0).getAsDouble(), box.get(1).getAsDouble(), dimensions, mirror);
                    } else if (cube.get("uv") instanceof JsonObject faces && faces.get(face.id()) instanceof JsonObject data) {
                        uv = faceUv(face, data, dimensions);
                        turns = (int) number(data, "uv_rotation", 0) / 90;
                    } else {
                        continue;
                    }
                    mesh.quad("", corner.sub(inflate), corner.add(dimensions).add(inflate), face.corners, transform, uv,
                            size, turns, true);
                }
            }
        }
    }

    private static UnaryOperator<Vec> transform(JsonObject bone, Map<String, JsonObject> bones, int depth) {
        if (depth > bones.size())
            throw new IllegalArgumentException("Bone parents form a cycle");
        var parent = bone.has("parent") ? bones.get(bone.get("parent").getAsString()) : null;
        UnaryOperator<Vec> outer = parent == null ? p -> p.scale(1 / 16d) : transform(parent, bones, depth + 1);
        var local = rotation(bone);
        return p -> outer.apply(local.apply(p));
    }

    private static UnaryOperator<Vec> rotation(JsonObject node) {
        var pivot = Vec.of(node.get("pivot")).mul(new Vec(-1, 1, 1));
        var radians = Vec.of(node.get("rotation")).mul(new Vec(-1, -1, 1)).scale(Math.PI / 180);
        return p -> p.sub(pivot).rotate(radians).add(pivot);
    }

    private static double[] boxUv(Mesh.Face face, double u, double v, Vec size, boolean mirror) {
        double w = Math.floor(size.x()), h = Math.floor(size.y()), d = Math.floor(size.z());
        var side = switch (face) {
            case WEST -> mirror ? Mesh.Face.EAST : face;
            case EAST -> mirror ? Mesh.Face.WEST : face;
            default -> face;
        };
        double[] r = switch (side) {
            case EAST -> new double[]{u, v + d, d, h};
            case NORTH -> new double[]{u + d, v + d, w, h};
            case WEST -> new double[]{u + d + w, v + d, d, h};
            case SOUTH -> new double[]{u + 2 * d + w, v + d, w, h};
            case UP -> new double[]{u + d + w, v + d, -w, -d};
            case DOWN -> new double[]{u + d + 2 * w, v, -w, d};
        };
        double u1 = r[0], u2 = r[0] + r[2];
        return new double[]{mirror ? u2 : u1, r[1], mirror ? u1 : u2, r[1] + r[3]};
    }

    private static double[] faceUv(Mesh.Face face, JsonObject data, Vec cube) {
        var uv = data.getAsJsonArray("uv");
        var size = data.getAsJsonArray("uv_size");
        double u1 = uv.get(0).getAsDouble(), v1 = uv.get(1).getAsDouble();
        double u2 = u1 + (size != null ? size.get(0).getAsDouble() :
                face == Mesh.Face.EAST || face == Mesh.Face.WEST ? cube.z() : cube.x());
        double v2 = v1 + (size != null ? size.get(1).getAsDouble() :
                face == Mesh.Face.UP || face == Mesh.Face.DOWN ? cube.z() : cube.y());
        return face == Mesh.Face.UP || face == Mesh.Face.DOWN ?
                new double[]{u2, v2, u1, v1} :
                new double[]{u1, v1, u2, v2};
    }

    private static double number(JsonObject object, String key, double fallback) {
        return object.has(key) ? object.get(key).getAsDouble() : fallback;
    }
}
