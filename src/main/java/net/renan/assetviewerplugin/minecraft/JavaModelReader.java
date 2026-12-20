package net.renan.assetviewerplugin.minecraft;

import net.renan.assetviewerplugin.util.math.Vec;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

public final class JavaModelReader {

    static final Pattern COMMENT = Pattern.compile("//[^\n]*|/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern TEXTURE_SIZE = Pattern.compile(
            "LayerDefinition\\.create\\(\\s*\\w+\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)");
    private static final Pattern NAME = Pattern.compile("\\s*\"([^\"]*)\"");
    private static final Pattern GET_CHILD = Pattern.compile("getChild\\(\\s*\"([^\"]*)\"\\s*\\)\\s*$");
    private static final Pattern CALL = Pattern.compile(
            "\\.\\s*(texOffs|addBox|mirror|offsetAndRotation|offset|rotation)\\s*\\(");
    private static final Pattern NOISE = Pattern.compile("\\(float\\)|[()\\s]");
    private static final Pattern PI = Pattern.compile("(?:Math|Mth)\\.PI");
    private static final Pattern NOT_A_NUMBER = Pattern.compile("(?s)\".*|new .*|CubeDeformation.*|true|false");
    private static final Pattern UP_TO_LAST_SPACE = Pattern.compile("(?s).*\\s");
    private static final Pattern OPERATOR = Pattern.compile("(?<=[*/])|(?=[*/])");
    private static final String PI_VALUE = String.valueOf(Math.PI);

    public static void read(String source, Mesh mesh) {
        if (!source.contains("addOrReplaceChild") && (source.contains("ModelRenderer") || source.contains("RendererModel"))) {
            LegacyModelReader.read(source, mesh);
            return;
        }
        var code = COMMENT.matcher(source).replaceAll("");
        var sizeMatcher = TEXTURE_SIZE.matcher(code);
        double[] textureSize = sizeMatcher.find() ?
                new double[]{Double.parseDouble(sizeMatcher.group(1)), Double.parseDouble(sizeMatcher.group(2))} :
                new double[]{64, 32};

        var bones = new HashMap<String, Integer>();
        for (var statement : code.split(";")) {
            int call = statement.indexOf(".addOrReplaceChild(");
            if (call < 0)
                continue;

            var head = statement.substring(0, call);
            int equals = head.lastIndexOf('=');
            var receiver = head.substring(equals + 1).trim();
            var child = GET_CHILD.matcher(receiver);
            int parent = bones.getOrDefault(child.find() ? child.group(1) : receiver, -1);

            var body = statement.substring(statement.indexOf('(', call) + 1);
            var cubes = new ArrayList<Cube>();
            Vec offset = Vec.ZERO, angles = Vec.ZERO;
            double u = 0, v = 0;
            boolean mirror = false;
            var matcher = CALL.matcher(body);
            while (matcher.find()) {
                var args = arguments(body, matcher.end());
                switch (matcher.group(1)) {
                    case "texOffs" -> {
                        u = number(args.get(0));
                        v = number(args.get(1));
                    }
                    case "mirror" -> mirror = args.isEmpty() || Boolean.parseBoolean(args.getFirst());
                    case "addBox" -> cubes.add(cube(args, u, v, mirror));
                    case "offset" -> offset = vector(args, 0);
                    case "rotation" -> angles = vector(args, 0);
                    case "offsetAndRotation" -> {
                        offset = vector(args, 0);
                        angles = vector(args, 3);
                    }
                }
            }

            var name = NAME.matcher(body);
            var partName = name.lookingAt() ? name.group(1) : "";
            int bone = mesh.addBone(partName, parent, offset, angles);
            mesh.useBone(bone);
            if (equals >= 0)
                bones.put(UP_TO_LAST_SPACE.matcher(head.substring(0, equals).trim()).replaceAll(""), bone);
            bones.put(partName, bone);
            cubes.forEach(cube -> emit(mesh, cube, textureSize));
        }
    }

    private static Cube cube(List<String> args, double u, double v, boolean mirror) {
        var numbers = args.stream().filter(a -> !NOT_A_NUMBER.matcher(a).matches())
                .mapToDouble(JavaModelReader::number).toArray();
        var grow = args.stream().filter(a -> a.startsWith("new CubeDeformation")).findFirst().map(a -> {
            var g = arguments(a, a.indexOf('(') + 1);
            return g.size() == 3 ? vector(g, 0) : Vec.ONE.scale(number(g.getFirst()));
        }).orElse(Vec.ZERO);
        return new Cube(new Vec(numbers[0], numbers[1], numbers[2]), new Vec(numbers[3], numbers[4], numbers[5]), grow,
                u, v, mirror || args.contains("true"));
    }

    static void emit(Mesh mesh, Cube c, double[] textureSize) {
        Vec min = c.origin.sub(c.grow), max = c.origin.add(c.size).add(c.grow);
        if (c.mirror) {
            var swapped = new Vec(max.x(), min.y(), min.z());
            max = new Vec(min.x(), max.y(), max.z());
            min = swapped;
        }
        double dx = c.size.x(), dy = c.size.y(), dz = c.size.z();
        double u0 = c.u, u1 = u0 + dz, u2 = u1 + dx, u3 = u2 + dz, v0 = c.v, v1 = v0 + dz, v2 = v1 + dy;

        int[][] corners = {{1, 0, 4, 5}, {2, 3, 7, 6}, {1, 3, 2, 0}, {0, 2, 6, 4}, {4, 6, 7, 5},
                {5, 7, 3, 1}};
        double[][] uvs = {{u1, v0, u2, v1}, {u2, v1, u2 + dx, v0}, {u0, v1, u1, v2}, {u1, v1, u2, v2},
                {u2, v1, u3, v2}, {u3, v1, u3 + dx, v2}};
        for (int i = 0; i < 6; i++)
            mesh.quad("", min, max, corners[i], UnaryOperator.identity(), uvs[i], textureSize, 0, false);
    }

    static List<String> arguments(String code, int start) {
        var result = new ArrayList<String>();
        int depth = 0, from = start;
        for (int i = start; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && depth-- == 0 || c == ',' && depth == 0) {
                var argument = code.substring(from, i).trim();
                if (!argument.isEmpty())
                    result.add(argument);
                if (c == ')')
                    return result;
                from = i + 1;
            }
        }
        throw new IllegalArgumentException("Unbalanced parentheses in model code");
    }

    private static Vec vector(List<String> args, int from) {
        return new Vec(number(args.get(from)), number(args.get(from + 1)), number(args.get(from + 2)));
    }

    static double number(String expression) {
        try {
            return Double.parseDouble(expression);
        } catch (NumberFormatException ignored) {
            return evaluate(expression);
        }
    }

    private static double evaluate(String expression) {
        var tokens = OPERATOR.split(PI.matcher(NOISE.matcher(expression).replaceAll("")).replaceAll(PI_VALUE));
        double value = Double.parseDouble(tokens[0]);
        for (int i = 1; i + 1 < tokens.length; i += 2) {
            double operand = Double.parseDouble(tokens[i + 1]);
            value = tokens[i].equals("/") ? value / operand : value * operand;
        }
        return value;
    }

    record Cube(Vec origin, Vec size, Vec grow, double u, double v, boolean mirror) {
    }
}
