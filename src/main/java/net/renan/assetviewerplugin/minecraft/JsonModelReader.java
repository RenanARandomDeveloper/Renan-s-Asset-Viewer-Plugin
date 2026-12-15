package net.renan.assetviewerplugin.minecraft;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.mcreator.ui.init.L10N;
import net.renan.assetviewerplugin.util.Text;
import net.renan.assetviewerplugin.util.math.Vec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

public final class JsonModelReader {

    private static final double[] SIZE = {16, 16};
    private static final Pattern PARENT_FOLDERS = Pattern.compile(".*[/\\\\:]");

    public static void read(Path file, Mesh mesh) throws IOException {
        for (var element : elements(Text.json(file), file.getParent(), 0))
            element(element.getAsJsonObject(), mesh, UnaryOperator.identity(), false, SIZE,
                    face -> face.get("texture") instanceof JsonPrimitive texture ?
                            texture.getAsString().replace("#", "") : "",
                    _ -> Vec.ONE);
    }

    static void element(JsonObject element, Mesh mesh, UnaryOperator<Vec> outer, boolean uvLock, double[] size,
                        Function<JsonObject, String> material, Function<JsonObject, Vec> tint) {
        if (!(element.get("faces") instanceof JsonObject faces))
            return;
        Vec from = Vec.of(element.get("from")), to = Vec.of(element.get("to"));
        var own = transform(element.getAsJsonObject("rotation"));
        UnaryOperator<Vec> transform = p -> outer.apply(own.apply(p));
        boolean shaded = !element.has("shade") || element.get("shade").getAsBoolean();
        for (var face : Mesh.Face.values()) {
            if (faces.get(face.id()) instanceof JsonObject data && material.apply(data) instanceof String name) {
                var uv = data.has("uv") ?
                        data.getAsJsonArray("uv").asList().stream().mapToDouble(JsonElement::getAsDouble).toArray() :
                        defaultUv(face, from, to);
                mesh.quad(name, from, to, face.corners, transform, uv, size,
                        data.has("rotation") ? data.get("rotation").getAsInt() / 90 : 0, shaded, tint.apply(data),
                        uvLock);
            }
        }
    }

    private static JsonArray elements(JsonObject model, Path folder, int depth) throws IOException {
        if (model.get("elements") instanceof JsonArray elements)
            return elements;
        if (depth < 16 && folder != null && model.get("parent") instanceof JsonPrimitive parent) {
            var file = folder.resolve(PARENT_FOLDERS.matcher(parent.getAsString()).replaceFirst("") + ".json");
            if (Files.isRegularFile(file))
                return elements(Text.json(file), folder, depth + 1);
        }
        throw new IOException(L10N.t("plugin.assetviewer.model.error.elements.empty"));
    }

    private static UnaryOperator<Vec> transform(JsonObject rotation) {
        if (rotation == null)
            return p -> p.scale(1 / 16d);

        var origin = Vec.of(rotation.get("origin"));
        Vec degrees;
        if (rotation.has("axis")) {
            var axis = switch (rotation.get("axis").getAsString()) {
                case "x" -> new Vec(1, 0, 0);
                case "y" -> new Vec(0, 1, 0);
                default -> new Vec(0, 0, 1);
            };
            degrees = axis.scale(rotation.get("angle").getAsDouble());
        } else {
            degrees = new Vec(angle(rotation, "x"), angle(rotation, "y"), angle(rotation, "z"));
        }

        var radians = degrees.scale(Math.PI / 180);
        var factor = rotation.has("rescale") && rotation.get("rescale").getAsBoolean() ?
                new Vec(fit(new Vec(1, 0, 0), radians), fit(new Vec(0, 1, 0), radians), fit(new Vec(0, 0, 1), radians)) :
                Vec.ONE;
        return p -> p.sub(origin).mul(factor).rotate(radians).add(origin).scale(1 / 16d);
    }

    private static double fit(Vec axis, Vec radians) {
        var r = axis.rotate(radians);
        return 1 / Math.max(Math.abs(r.x()), Math.max(Math.abs(r.y()), Math.abs(r.z())));
    }

    private static double angle(JsonObject rotation, String axis) {
        return rotation.has(axis) ? rotation.get(axis).getAsDouble() : 0;
    }

    private static double[] defaultUv(Mesh.Face face, Vec f, Vec t) {
        return switch (face) {
            case DOWN -> new double[]{f.x(), 16 - t.z(), t.x(), 16 - f.z()};
            case UP -> new double[]{f.x(), f.z(), t.x(), t.z()};
            case NORTH -> new double[]{16 - t.x(), 16 - t.y(), 16 - f.x(), 16 - f.y()};
            case SOUTH -> new double[]{f.x(), 16 - t.y(), t.x(), 16 - f.y()};
            case WEST -> new double[]{f.z(), 16 - t.y(), t.z(), 16 - f.y()};
            case EAST -> new double[]{16 - t.z(), 16 - t.y(), 16 - f.z(), 16 - f.y()};
        };
    }
}
