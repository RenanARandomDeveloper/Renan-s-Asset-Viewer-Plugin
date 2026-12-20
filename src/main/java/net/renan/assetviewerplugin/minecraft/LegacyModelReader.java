package net.renan.assetviewerplugin.minecraft;

import net.renan.assetviewerplugin.util.math.Vec;

import java.util.*;
import java.util.regex.Pattern;

final class LegacyModelReader {

    private static final Pattern CREATE = Pattern.compile(
            "^(?:(?:public|private|protected|final)\\s+)*(?:(?:ModelRenderer|RendererModel)\\s+)?(?:this\\.)?(\\w+)\\s*=\\s*new\\s+(?:ModelRenderer|RendererModel)\\s*\\(");
    private static final Pattern CREATE_ANY = Pattern.compile("new\\s+(?:ModelRenderer|RendererModel)\\s*\\(");
    private static final Pattern SIZE = Pattern.compile("^(?:this\\.)?(textureWidth|texWidth|textureHeight|texHeight)\\s*=\\s*(.+)$",
            Pattern.DOTALL);
    private static final Pattern HELPER = Pattern.compile("^(?:this\\.)?setRotat\\w*\\s*\\(");
    private static final Pattern LIST = Pattern.compile(
            "^(?:this\\.)?(\\w+)\\s*\\.\\s*cubeList\\s*\\.\\s*add\\s*\\(\\s*new\\s+ModelBox\\s*\\(");
    private static final Pattern PROPERTY = Pattern.compile("^(?:this\\.)?(\\w+)\\.(\\w+)\\s*=\\s*(.+)$", Pattern.DOTALL);
    private static final Pattern RECEIVER = Pattern.compile("^(?:this\\.)?(\\w+)\\s*\\.");
    private static final Pattern CALL = Pattern.compile(
            "\\.\\s*(texOffs|setTextureOffset|addBox|mirror|setPos|setRotationPoint|setTexSize|setTextureSize|addChild)\\s*\\(");
    private static final Pattern BOOLEAN = Pattern.compile("true|false");

    static void read(String source, Mesh mesh) {
        var code = constructor(JavaModelReader.COMMENT.matcher(source).replaceAll(""));
        double[] size = {64, 32};
        var parts = new LinkedHashMap<String, Part>();

        for (var chunk : code.split(";")) {
            var statement = chunk.substring(Math.max(chunk.lastIndexOf('{'), chunk.lastIndexOf('}')) + 1).trim();
            try {
                statement(statement, parts, size);
            } catch (RuntimeException ignored) {
            }
        }

        var placed = new HashMap<Part, Integer>();
        parts.values().forEach(part -> place(part, mesh, placed, new HashSet<>()));
    }

    private static String constructor(String code) {
        var type = Pattern.compile("\\bclass\\s+(\\w+)").matcher(code);
        if (type.find()) {
            var start = Pattern.compile("\\b" + type.group(1) + "\\s*\\([^)]*\\)\\s*(?:throws[^{]*)?\\{").matcher(code);
            if (start.find(type.end())) {
                int depth = 1, i = start.end();
                for (; i < code.length() && depth > 0; i++)
                    depth += code.charAt(i) == '{' ? 1 : code.charAt(i) == '}' ? -1 : 0;
                var body = code.substring(start.end(), i);
                if (CREATE_ANY.matcher(body).find())
                    return body;
            }
        }
        return code;
    }

    private static void statement(String statement, Map<String, Part> parts, double[] size) {
        var create = CREATE.matcher(statement);
        if (create.find()) {
            var part = new Part(create.group(1), size.clone());
            var args = JavaModelReader.arguments(statement, create.end());
            if (args.size() >= 3) {
                part.u = JavaModelReader.number(args.get(1));
                part.v = JavaModelReader.number(args.get(2));
            }
            parts.put(part.name, part);
            return;
        }

        var global = SIZE.matcher(statement);
        if (global.find()) {
            size[global.group(1).endsWith("Width") ? 0 : 1] = JavaModelReader.number(global.group(2));
            return;
        }

        var helper = HELPER.matcher(statement);
        if (helper.find()) {
            var args = JavaModelReader.arguments(statement, helper.end());
            var part = parts.get(name(args.getFirst()));
            if (part != null)
                part.angles = vector(args, 1);
            return;
        }

        var list = LIST.matcher(statement);
        if (list.find()) {
            var part = parts.get(list.group(1));
            if (part != null) {
                var args = JavaModelReader.arguments(statement, list.end());
                part.cubes.add(cube(args.subList(1, args.size()), part, true));
            }
            return;
        }

        var property = PROPERTY.matcher(statement);
        if (property.find() && parts.get(property.group(1)) instanceof Part part) {
            var value = property.group(3).trim();
            switch (property.group(2)) {
                case "rotateAngleX", "xRot" -> part.angles = with(part.angles, 0, JavaModelReader.number(value));
                case "rotateAngleY", "yRot" -> part.angles = with(part.angles, 1, JavaModelReader.number(value));
                case "rotateAngleZ", "zRot" -> part.angles = with(part.angles, 2, JavaModelReader.number(value));
                case "rotationPointX", "x" -> part.offset = with(part.offset, 0, JavaModelReader.number(value));
                case "rotationPointY", "y" -> part.offset = with(part.offset, 1, JavaModelReader.number(value));
                case "rotationPointZ", "z" -> part.offset = with(part.offset, 2, JavaModelReader.number(value));
                case "mirror" -> part.mirror = Boolean.parseBoolean(value);
                default -> {
                }
            }
            return;
        }

        var receiver = RECEIVER.matcher(statement);
        if (!receiver.find() || !(parts.get(receiver.group(1)) instanceof Part part))
            return;
        var calls = CALL.matcher(statement);
        for (int from = receiver.end() - 1; calls.find(from); from = calls.end()) {
            var args = JavaModelReader.arguments(statement, calls.end());
            switch (calls.group(1)) {
                case "texOffs", "setTextureOffset" -> {
                    part.u = JavaModelReader.number(args.get(0));
                    part.v = JavaModelReader.number(args.get(1));
                }
                case "mirror" -> part.mirror = args.isEmpty() || Boolean.parseBoolean(args.getFirst());
                case "addBox" -> part.cubes.add(cube(args, part, false));
                case "setPos", "setRotationPoint" -> part.offset = vector(args, 0);
                case "setTexSize", "setTextureSize" -> {
                    part.texture[0] = JavaModelReader.number(args.get(0));
                    part.texture[1] = JavaModelReader.number(args.get(1));
                }
                case "addChild" -> {
                    if (parts.get(name(args.getFirst())) instanceof Part child && child != part)
                        child.parent = part;
                }
            }
        }
    }

    private static JavaModelReader.Cube cube(List<String> args, Part part, boolean withOffset) {
        var flag = args.stream().filter(a -> BOOLEAN.matcher(a).matches()).findFirst();
        var numbers = args.stream().filter(a -> !a.startsWith("\"") && !BOOLEAN.matcher(a).matches())
                .mapToDouble(JavaModelReader::number).toArray();
        int at = withOffset ? 2 : 0;
        var grow = numbers.length >= at + 9 ? new Vec(numbers[at + 6], numbers[at + 7], numbers[at + 8]) :
                numbers.length == at + 7 ? Vec.ONE.scale(numbers[at + 6]) : Vec.ZERO;
        return new JavaModelReader.Cube(new Vec(numbers[at], numbers[at + 1], numbers[at + 2]),
                new Vec(numbers[at + 3], numbers[at + 4], numbers[at + 5]), grow,
                withOffset ? numbers[0] : part.u, withOffset ? numbers[1] : part.v,
                flag.map(Boolean::parseBoolean).orElse(part.mirror));
    }

    private static int place(Part part, Mesh mesh, Map<Part, Integer> placed, Set<Part> visiting) {
        if (placed.containsKey(part))
            return placed.get(part);
        int parent = part.parent != null && visiting.add(part) ? place(part.parent, mesh, placed, visiting) : -1;
        if (placed.containsKey(part))
            return placed.get(part);

        int bone = mesh.addBone(part.name, parent, part.offset, part.angles);
        placed.put(part, bone);
        mesh.useBone(bone);
        part.cubes.forEach(cube -> JavaModelReader.emit(mesh, cube, part.texture));
        return bone;
    }

    private static String name(String expression) {
        return expression.replaceFirst("^this\\.", "").trim();
    }

    private static Vec vector(List<String> args, int from) {
        return new Vec(JavaModelReader.number(args.get(from)), JavaModelReader.number(args.get(from + 1)),
                JavaModelReader.number(args.get(from + 2)));
    }

    private static Vec with(Vec v, int axis, double value) {
        return new Vec(axis == 0 ? value : v.x(), axis == 1 ? value : v.y(), axis == 2 ? value : v.z());
    }

    private static final class Part {
        final String name;
        final double[] texture;
        final List<JavaModelReader.Cube> cubes = new ArrayList<>();
        Part parent;
        Vec offset = Vec.ZERO, angles = Vec.ZERO;
        double u, v;
        boolean mirror;

        Part(String name, double[] texture) {
            this.name = name;
            this.texture = texture;
        }
    }
}
