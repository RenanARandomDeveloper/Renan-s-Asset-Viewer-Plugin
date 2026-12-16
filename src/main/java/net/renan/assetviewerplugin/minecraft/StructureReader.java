package net.renan.assetviewerplugin.minecraft;

import com.google.gson.*;
import net.renan.assetviewerplugin.util.Log;
import net.renan.assetviewerplugin.util.math.Vec;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public final class StructureReader {

    private static final Set<String> INVISIBLE = Set.of("air", "cave_air", "void_air", "structure_void", "barrier",
            "light", "moving_piston");
    private static final Set<String> DEFAULTS = Set.of("false", "none", "0", "north", "bottom", "lower", "straight",
            "y", "floor", "foot", "single");
    private static final double[] SIZE = {16, 16};
    private static final Set<String> UNUSED = Set.of("nbt", "entities");
    private static final Map<String, Legacy> LEGACY = """
            stone variant
            dirt variant
            planks variant _planks
            sapling type _sapling
            log variant _log
            log2 variant _log
            leaves variant _leaves
            leaves2 variant _leaves
            sandstone type
            red_sandstone type
            tallgrass type
            double_plant variant
            yellow_flower type
            red_flower type
            wool color _wool
            carpet color _carpet
            stained_glass color _stained_glass
            stained_glass_pane color _stained_glass_pane
            stained_hardened_clay color _stained_hardened_clay
            concrete color _concrete
            concrete_powder color _concrete_powder
            stonebrick variant
            monster_egg variant _monster_egg
            prismarine variant
            cobblestone_wall variant _wall
            stone_slab variant _slab
            stone_slab2 variant _slab
            wooden_slab variant _slab
            double_stone_slab variant _double_slab
            double_stone_slab2 variant _double_slab
            double_wooden_slab variant _double_slab
            """.lines().map(line -> line.split(" "))
            .collect(Collectors.toMap(row -> row[0], row -> new Legacy(row[1], row.length > 2 ? row[2] : "")));
    private static final String FLUID = "(flowing_)?water|bubble_column|(flowing_)?lava";

    private final BlockAssets assets;
    private final String folder;
    private final Mesh mesh;
    private final Map<String, Boolean> opaque = new HashMap<>();
    private final Map<Pos, State> world = new HashMap<>();

    private StructureReader(BlockAssets assets, Mesh mesh) throws IOException {
        this.assets = assets;
        this.mesh = mesh;
        this.folder = assets.read("textures", "minecraft:blocks/stone", ".png") != null ? "blocks" : "block";
    }

    public static Summary read(Path file, BlockAssets assets, Mesh mesh) throws IOException {
        return new StructureReader(assets, mesh).read(Nbt.read(file, UNUSED));
    }

    private static List<JsonObject> variants(JsonObject blockstate, Map<String, String> properties) {
        var result = new ArrayList<JsonObject>();
        if (blockstate.has("forge_marker"))
            return List.of(forge(blockstate, properties));
        if (blockstate.get("variants") instanceof JsonObject variants) {
            JsonElement best = null;
            int bestScore = -1;
            for (var variant : variants.entrySet()) {
                if (variant.getKey().equals("inventory"))
                    continue;
                int score = 0;
                for (var pair : variant.getKey().split(",")) {
                    var keyValue = pair.split("=", 2);
                    if (keyValue.length < 2)
                        continue;
                    var value = properties.get(keyValue[0]);
                    if (value == null)
                        score += DEFAULTS.contains(keyValue[1]) ? 1 : 0;
                    else if (!value.equals(keyValue[1])) {
                        score = -1;
                        break;
                    }
                }
                if (score > bestScore) {
                    best = variant.getValue();
                    bestScore = score;
                }
            }
            if (best != null)
                result.add(first(best));
        } else if (blockstate.get("multipart") instanceof JsonArray multipart) {
            for (var entry : multipart) {
                var part = entry.getAsJsonObject();
                if (!part.has("when") || matches(part.getAsJsonObject("when"), properties))
                    result.add(first(part.get("apply")));
            }
        }
        return result;
    }

    private static JsonObject forge(JsonObject blockstate, Map<String, String> properties) {
        var apply = new JsonObject();
        if (blockstate.get("defaults") instanceof JsonObject defaults)
            merge(apply, defaults);
        if (blockstate.get("variants") instanceof JsonObject variants)
            for (var variant : variants.entrySet()) {
                var chosen = variant.getKey().equals("normal") ? first(variant.getValue()) :
                        variant.getValue() instanceof JsonObject values && properties.containsKey(variant.getKey()) ?
                                values.get(properties.get(variant.getKey())) : null;
                if (chosen instanceof JsonObject object)
                    merge(apply, object);
            }
        return apply;
    }

    private static void merge(JsonObject target, JsonObject source) {
        source.entrySet().forEach(entry -> {
            if (entry.getKey().equals("textures") && target.get("textures") instanceof JsonObject own
                    && entry.getValue() instanceof JsonObject more)
                more.entrySet().forEach(texture -> own.add(texture.getKey(), texture.getValue()));
            else
                target.add(entry.getKey(), entry.getValue().deepCopy());
        });
    }

    private static JsonObject first(JsonElement apply) {
        return (apply.isJsonArray() ? apply.getAsJsonArray().get(0) : apply).getAsJsonObject();
    }

    private static boolean matches(JsonObject when, Map<String, String> properties) {
        return when.entrySet().stream().allMatch(condition -> switch (condition.getKey()) {
            case "OR" -> condition.getValue().getAsJsonArray().asList().stream()
                    .anyMatch(c -> matches(c.getAsJsonObject(), properties));
            case "AND" -> condition.getValue().getAsJsonArray().asList().stream()
                    .allMatch(c -> matches(c.getAsJsonObject(), properties));
            default -> {
                var options = List.of(condition.getValue().getAsString().split("\\|"));
                var value = properties.get(condition.getKey());
                yield value != null ? options.contains(value) : options.contains("false") || options.contains("none");
            }
        });
    }

    private static Vec turn(JsonObject apply, String key, Vec axis) {
        return apply.has(key) ? axis.scale(-Math.toRadians(apply.get(key).getAsDouble())) : null;
    }

    private static String reference(JsonObject face) {
        return face.get("texture") instanceof JsonPrimitive texture ? texture.getAsString() : "";
    }

    private static String texture(Map<String, String> textures, String reference) {
        for (int depth = 0; reference != null && reference.startsWith("#") && depth < 16; depth++)
            reference = textures.get(reference.substring(1));
        if (reference == null || reference.isEmpty() || reference.startsWith("#"))
            return "";
        return reference.contains(":") ? reference : "minecraft:" + reference;
    }

    private static JsonArray box(int... c) {
        var faces = new StringJoiner(",", "{", "}");
        for (var face : Mesh.Face.values())
            faces.add("\"" + face.id() + "\":{\"texture\":\"#all\",\"cullface\":\"" + face.id() + "\"}");
        return JsonParser.parseString("[{\"from\":[%d,%d,%d],\"to\":[%d,%d,%d],\"faces\":%s}]"
                .formatted(c[0], c[1], c[2], c[3], c[4], c[5], faces)).getAsJsonArray();
    }

    private static Vec tint(String name) {
        return switch (name) {
            case "grass_block", "short_grass", "grass", "tall_grass", "fern", "large_fern", "potted_fern",
                 "sugar_cane", "reeds", "double_grass", "double_fern" -> color(0x91BD59);
            case "oak_leaves", "jungle_leaves", "acacia_leaves", "dark_oak_leaves", "vine" -> color(0x77AB2F);
            case "mangrove_leaves" -> color(0x92C648);
            case "birch_leaves" -> color(0x80A755);
            case "spruce_leaves" -> color(0x619961);
            case "lily_pad", "waterlily" -> color(0x208030);
            case "redstone_wire" -> color(0x4B0000);
            case "water_cauldron" -> color(0x3F76E4);
            default -> Vec.ONE;
        };
    }

    private static Vec color(int rgb) {
        return new Vec(rgb >> 16, rgb >> 8 & 255, rgb & 255).scale(1 / 255d);
    }

    private Summary read(Map<?, ?> root) throws IOException {
        var palette = root.get("palette") instanceof List<?> list ? list :
                root.get("palettes") instanceof List<?> all && !all.isEmpty() ? (List<?>) all.getFirst() : List.of();
        var states = new ArrayList<State>(palette.size());
        for (var entry : palette)
            states.add(state(entry));

        for (var entry : (List<?>) Objects.requireNonNullElse(root.get("blocks"), List.of())) {
            var block = (Map<?, ?>) entry;
            var pos = (List<?>) block.get("pos");
            var state = states.get((Integer) block.get("state"));
            if (state != null)
                world.put(new Pos((Integer) pos.get(0), (Integer) pos.get(1), (Integer) pos.get(2)), state);
        }
        if (!(root.get("DataVersion") instanceof Integer version) || version < 1519)
            connect();
        var blocks = usage();
        var indices = IntStream.range(0, blocks.size()).boxed()
                .collect(Collectors.toMap(i -> blocks.get(i).id(), i -> i));
        for (boolean translucent : new boolean[]{false, true})
            for (var block : world.entrySet())
                if (block.getValue().translucent == translucent) {
                    mesh.useBlock(indices.get(block.getValue().id));
                    place(block.getKey(), block.getValue());
                }
        mesh.useBlock(-1);
        mesh.moveTo(Vec.ZERO);
        var size = root.get("size") instanceof List<?> list ?
                list.stream().map(Integer.class::cast).toList() : List.<Integer>of();
        return new Summary(size, blocks);
    }

    private void connect() throws IOException {
        var cache = new HashMap<String, State>();
        for (var entry : world.entrySet()) {
            var state = entry.getValue();
            var kind = state.id.replaceFirst(".*:", "");
            kind = kind.matches("(.*_)?fence") ? "fence" : kind.matches("(.*_)?glass_pane|iron_bars") ? "pane" :
                    kind.endsWith("_wall") ? "wall" : null;
            if (kind == null)
                continue;

            var pos = entry.getKey();
            var properties = new HashMap<>(state.properties);
            var connected = new HashMap<String, Boolean>();
            for (var side : List.of(new Pos(0, 0, -1), new Pos(1, 0, 0), new Pos(0, 0, 1), new Pos(-1, 0, 0))) {
                var name = side.z < 0 ? "north" : side.x > 0 ? "east" : side.z > 0 ? "south" : "west";
                var next = world.get(new Pos(pos.x + side.x, pos.y, pos.z + side.z));
                boolean joined = next != null && (next.occludes && !next.id.endsWith("leaves")
                        || next.id.endsWith("fence_gate") || next.id.equals(state.id)
                        || switch (kind) {
                    case "fence" -> next.id.endsWith("fence") && next.id.endsWith("nether_brick_fence") ==
                            state.id.endsWith("nether_brick_fence");
                    case "pane" -> next.id.endsWith("glass_pane") || next.id.endsWith("iron_bars")
                            || next.id.endsWith("glass");
                    default -> next.id.endsWith("_wall");
                });
                connected.put(name, joined);
                properties.put(name, String.valueOf(joined));
            }
            if (kind.equals("wall")) {
                boolean north = connected.get("north"), east = connected.get("east");
                boolean straight = north == connected.get("south") && east == connected.get("west") && north != east;
                properties.put("up", String.valueOf(!straight || world.containsKey(new Pos(pos.x, pos.y + 1, pos.z))));
            }

            var key = state.id + new TreeMap<>(properties);
            var derived = cache.get(key);
            if (derived == null)
                cache.put(key, derived = state(state.id, properties));
            if (derived != null)
                entry.setValue(derived);
        }
    }

    private List<Usage> usage() throws IOException {
        var counts = new HashMap<String, Integer>();
        var samples = new HashMap<String, State>();
        for (var state : world.values()) {
            counts.merge(state.id, state.amount, Integer::sum);
            samples.putIfAbsent(state.id, state);
        }
        var result = new ArrayList<Usage>(counts.size());
        for (var entry : counts.entrySet())
            result.add(usage(samples.get(entry.getKey()), entry.getValue()));
        result.sort(Comparator.comparingInt(Usage::count).reversed().thenComparing(Usage::name));
        return result;
    }

    private Usage usage(State state, int count) throws IOException {
        int colon = state.id.indexOf(':');
        var namespace = colon < 0 ? "minecraft" : state.id.substring(0, colon);
        var path = state.id.substring(colon + 1);
        var name = assets.json("lang", namespace + ":en_us").get("block." + namespace + "." + path.replace('/', '.'))
                instanceof JsonPrimitive text ? text.getAsString() : path.replace('_', ' ');

        for (var side : new String[]{"north", "up"})
            for (var part : state.parts)
                for (var element : part.elements)
                    if (element.getAsJsonObject().get("faces") instanceof JsonObject faces
                            && faces.get(side) instanceof JsonObject face) {
                        var tint = state.fluid || face.has("tintindex") ? state.tint : Vec.ONE;
                        return new Usage(state.id, name, count, texture(part.textures, reference(face)), tint);
                    }
        var particle = state.parts.isEmpty() ? "" : texture(state.parts.getFirst().textures, "#particle");
        return new Usage(state.id, name, count, particle, Vec.ONE);
    }

    private State state(Object entry) throws IOException {
        if (entry instanceof Map<?, ?> wrapper && wrapper.containsKey(""))
            entry = wrapper.get("");
        var compound = entry instanceof Map<?, ?> map ? map : Map.of("id", entry);
        var id = (String) (compound.containsKey("id") ? compound.get("id") : compound.get("Name"));
        var values = compound.containsKey("id") ? compound.get("properties") : compound.get("Properties");
        var properties = new HashMap<String, String>();
        if (values instanceof Map<?, ?> map)
            map.forEach((key, value) -> properties.put((String) key, (String) value));
        return state(id, properties);
    }

    private State state(String id, Map<String, String> properties) throws IOException {
        var name = id.substring(id.indexOf(':') + 1);
        if (id.startsWith("minecraft:") && INVISIBLE.contains(name))
            return null;
        id = legacy(id, properties);
        name = id.substring(id.indexOf(':') + 1);
        int amount = "upper".equals(properties.get("half")) || "head".equals(properties.get("part")) ? 0 :
                name.endsWith("double_slab") || name.endsWith("_slab") && "double".equals(properties.get("type")) ? 2 : 1;
        boolean translucent = name.matches("(flowing_)?water|bubble_column|slime(_block)?|honey_block|(nether_)?portal|"
                + "tinted_glass|ice|frosted_ice|.*stained_glass.*");
        if (name.matches(FLUID))
            return fluid(id, properties, name.endsWith("lava"), translucent, amount);

        var parts = new ArrayList<Part>();
        try {
            for (var apply : variants(assets.json("blockstates", id), properties))
                parts.add(part(apply));
        } catch (RuntimeException e) {
            Log.warn("Invalid blockstate or model: {}", id, e);
            parts.clear();
        }
        if (parts.stream().allMatch(part -> part.elements.isEmpty()))
            return placeholder(id, properties, name, parts, translucent, amount);

        boolean occludes = false;
        for (var part : parts)
            for (var element : part.elements)
                occludes |= !translucent && covers(element.getAsJsonObject(), part);
        return new State(id, properties, parts, occludes, translucent, tint(name), false, amount);
    }

    private String legacy(String id, Map<String, String> properties) throws IOException {
        int colon = id.indexOf(':');
        if (colon >= 0 && !id.startsWith("minecraft:"))
            return id;
        var namespace = id.substring(0, colon + 1);
        var path = id.substring(colon + 1);
        if (path.equals("quartz_block") && properties.get("variant") instanceof String variant) {
            if (variant.startsWith("lines_"))
                properties.put("axis", variant.substring("lines_".length()));
            return namespace + (variant.equals("default") ? path : variant.equals("chiseled") ? "chiseled_quartz_block"
                    : "quartz_column");
        }
        var rule = LEGACY.get(path);
        var value = rule == null ? null : properties.get(rule.property);
        var mapped = namespace + value + (rule == null ? "" : rule.suffix);
        return value != null && assets.json("blockstates", mapped).size() > 0 ? mapped : id;
    }

    private Part part(JsonObject apply) throws IOException {
        var textures = new HashMap<String, String>();
        if (apply.get("textures") instanceof JsonObject own)
            own.entrySet().forEach(texture -> textures.put(texture.getKey(), texture.getValue().getAsString()));
        var elements = new JsonArray();
        var id = apply.get("model") instanceof JsonPrimitive named ? named.getAsString() : null;
        for (int depth = 0; id != null && depth < 16; depth++) {
            var model = model(id);
            if (model.get("textures") instanceof JsonObject map)
                map.entrySet().forEach(texture -> textures.putIfAbsent(texture.getKey(),
                        texture.getValue() instanceof JsonObject sprite ? sprite.get("sprite").getAsString() :
                                texture.getValue().getAsString()));
            if (elements.isEmpty() && model.get("elements") instanceof JsonArray own)
                elements = own;
            id = model.get("parent") instanceof JsonPrimitive parent ? parent.getAsString() : null;
        }
        var rotations = new Vec[]{turn(apply, "x", new Vec(1, 0, 0)), turn(apply, "y", new Vec(0, 1, 0)),
                turn(apply, "z", new Vec(0, 0, 1))};
        var center = Vec.ONE.scale(0.5);
        UnaryOperator<Vec> rotate = point -> {
            for (var rotation : rotations)
                if (rotation != null)
                    point = point.sub(center).rotate(rotation).add(center);
            return point;
        };
        return new Part(elements, textures, rotate, apply.has("uvlock") && apply.get("uvlock").getAsBoolean());
    }

    private JsonObject model(String id) throws IOException {
        var model = assets.json("models", id);
        if (model.size() > 0 || id.contains("/"))
            return model;
        int colon = id.indexOf(':');
        return assets.json("models", id.substring(0, colon + 1) + "block/" + id.substring(colon + 1));
    }

    private boolean covers(JsonObject element, Part part) throws IOException {
        if (!Vec.of(element.get("from")).equals(Vec.ZERO) || !Vec.of(element.get("to")).equals(Vec.ONE.scale(16))
                || !(element.get("faces") instanceof JsonObject faces) || faces.size() < 6)
            return false;
        for (var face : faces.entrySet())
            if (!opaque(texture(part.textures, reference(face.getValue().getAsJsonObject()))))
                return false;
        return true;
    }

    private boolean opaque(String id) throws IOException {
        var known = opaque.get(id);
        if (known == null) {
            var bytes = id.isEmpty() ? null : assets.read("textures", id, ".png");
            var image = bytes == null ? null : ImageIO.read(new ByteArrayInputStream(bytes));
            known = image != null;
            if (image != null && image.getColorModel().hasAlpha())
                known = Arrays.stream(image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth()))
                        .allMatch(argb -> argb >>> 24 == 255);
            opaque.put(id, known);
        }
        return known;
    }

    private State fluid(String id, Map<String, String> properties, boolean lava, boolean translucent, int amount) {
        var textures = Map.of("all", "minecraft:" + folder + (lava ? "/lava_still" : "/water_still"));
        return new State(id, properties,
                List.of(new Part(box(0, 0, 0, 16, 14, 16), textures, UnaryOperator.identity(), false)),
                false, translucent, lava ? Vec.ONE : color(0x3F76E4), true, amount);
    }

    private State placeholder(String id, Map<String, String> properties, String name, List<Part> parts,
                              boolean translucent, int amount) {
        var box = name.endsWith("chest") ? box(1, 0, 1, 15, 14, 15) :
                name.matches("(.*_)?bed") ? box(0, 0, 0, 16, 9, 16) :
                        name.matches("(.*_)?(head|skull)") ? box(4, 0, 4, 12, 8, 12) :
                                name.endsWith("sign") || name.endsWith("banner") ? box(6, 0, 6, 10, 16, 10) : box(0, 0, 0, 16, 16, 16);
        var builtin = switch (name) {
            case "chest", "trapped_chest", "standing_sign", "wall_sign", "standing_banner", "wall_banner", "bed" ->
                    "planks_oak";
            case "ender_chest" -> "obsidian";
            case "skull" -> "soul_sand";
            default -> null;
        };
        var particle = Map.of("all", !parts.isEmpty() ? texture(parts.getFirst().textures, "#particle") :
                builtin == null ? "" : "minecraft:" + folder + "/" + builtin);
        return new State(id, properties, List.of(new Part(box, particle, UnaryOperator.identity(), false)), false,
                translucent,
                Vec.ONE, false, amount);
    }

    private void place(Pos pos, State state) {
        mesh.moveTo(new Vec(pos.x, pos.y, pos.z));
        var above = world.get(new Pos(pos.x, pos.y + 1, pos.z));
        boolean full = state.fluid && above != null && above.id.equals(state.id);
        for (var part : state.parts) {
            UnaryOperator<Vec> rotate = full ?
                    p -> p.mul(new Vec(1, p.y() > 0 ? 8 / 7d : 1, 1)) : part.rotate;
            for (var element : part.compiled)
                JsonModelReader.emit(element, mesh, rotate, part.uvLock, face -> hidden(pos, state, part, face),
                        state.tint, state.fluid);
        }
    }

    private boolean hidden(Pos pos, State state, Part part, JsonModelReader.Face face) {
        if (face.cull() == null)
            return false;
        var offset = part.culling.computeIfAbsent(face.cull(), side -> {
            var direction = switch (side) {
                case "up" -> new Vec(0, 1, 0);
                case "down", "bottom" -> new Vec(0, -1, 0);
                case "north" -> new Vec(0, 0, -1);
                case "south" -> new Vec(0, 0, 1);
                case "west" -> new Vec(-1, 0, 0);
                default -> new Vec(1, 0, 0);
            };
            var turned = part.rotate.apply(direction.add(Vec.ONE.scale(0.5))).sub(Vec.ONE.scale(0.5));
            return new int[]{(int) Math.round(turned.x()), (int) Math.round(turned.y()), (int) Math.round(turned.z())};
        });
        var next = world.get(new Pos(pos.x + offset[0], pos.y + offset[1], pos.z + offset[2]));
        return next != null && next.id.equals(state.id) && (next.occludes || state.translucent);
    }

    public record Summary(List<Integer> size, List<Usage> blocks) {
    }

    public record Usage(String id, String name, int count, String icon, Vec tint) {
    }

    private record Pos(int x, int y, int z) {
    }

    private record Legacy(String property, String suffix) {
    }

    private record Part(JsonArray elements, Map<String, String> textures, UnaryOperator<Vec> rotate, boolean uvLock,
                        List<JsonModelReader.Element> compiled, Map<String, int[]> culling) {

        Part(JsonArray elements, Map<String, String> textures, UnaryOperator<Vec> rotate, boolean uvLock) {
            this(elements, textures, rotate, uvLock, elements.asList().stream()
                    .map(element -> JsonModelReader.compile(element.getAsJsonObject(), SIZE,
                            face -> texture(textures, reference(face)))).toList(), new HashMap<>());
        }
    }

    private record State(String id, Map<String, String> properties, List<Part> parts, boolean occludes,
                         boolean translucent, Vec tint, boolean fluid,
                         int amount) {
    }
}
