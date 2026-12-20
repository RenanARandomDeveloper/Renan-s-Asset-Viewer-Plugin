package net.renan.assetviewerplugin.ui.chromium;

import com.google.gson.Gson;
import net.mcreator.element.parts.TextureHolder;
import net.mcreator.generator.GeneratorUtils;
import net.mcreator.minecraft.resourcepack.ResourcePackInfo;
import net.mcreator.ui.dialogs.file.FileDialogs;
import net.mcreator.ui.init.L10N;
import net.mcreator.ui.workspace.resources.TextureType;
import net.mcreator.util.image.ImageUtils;
import net.mcreator.workspace.Workspace;
import net.mcreator.workspace.resources.CustomTexture;
import net.mcreator.workspace.resources.Model;
import net.mcreator.workspace.resources.Texture;
import net.mcreator.workspace.resources.TexturedModel;
import net.renan.assetviewerplugin.minecraft.*;
import net.renan.assetviewerplugin.util.Log;
import net.renan.assetviewerplugin.util.Pages;
import net.renan.assetviewerplugin.util.Text;
import net.renan.assetviewerplugin.util.math.Vec;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import static java.util.Map.entry;

public final class ModelScene implements Scene {

    private static final Gson GSON = new Gson();
    private static final Pattern INDEXED = Pattern.compile("clip-(\\d{1,9})\\.json|(\\d{1,9})\\.png");

    private final Window owner;
    private final Workspace workspace;
    private final String root;
    private final List<Callable<byte[]>> textures = new CopyOnWriteArrayList<>();
    private final List<Skin> loaded = new CopyOnWriteArrayList<>();
    private final CompletableFuture<Prepared> prepared = new CompletableFuture<>();
    private volatile boolean choosing;
    private volatile boolean closed;

    public ModelScene(Window owner, Workspace workspace, Object source, String root) {
        this.owner = owner;
        this.workspace = workspace;
        this.root = root;
        Thread.ofVirtual().name("viewer-scene").start(() -> {
            try {
                var start = System.nanoTime();
                prepared.complete(prepare(source));
                Log.info("Prepared {} in {} ms", source, (System.nanoTime() - start) / 1_000_000);
            } catch (Throwable e) {
                prepared.completeExceptionally(e);
            }
        });
    }

    private static byte[] tinted(byte[] png, Vec tint) throws IOException {
        var source = tint.equals(Vec.ONE) ? null : ImageIO.read(new ByteArrayInputStream(png));
        if (source == null)
            return png;
        var image = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++)
            for (int x = 0; x < image.getWidth(); x++) {
                int argb = source.getRGB(x, y);
                image.setRGB(x, y, argb & 0xFF000000 | (int) ((argb >> 16 & 255) * tint.x()) << 16
                        | (int) ((argb >> 8 & 255) * tint.y()) << 8 | (int) ((argb & 255) * tint.z()));
            }
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static InputStream json(Object value) {
        return new ByteArrayInputStream(GSON.toJson(value).getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] firstFrame(byte[] png) throws IOException {
        if (png.length > 24 && ByteBuffer.wrap(png).getInt(16) >= ByteBuffer.wrap(png).getInt(20))
            return png;
        var image = ImageIO.read(new ByteArrayInputStream(png));
        return image == null || image.getHeight() <= image.getWidth() ? png : firstFrame(image);
    }

    private static byte[] firstFrame(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image.getSubimage(0, 0, image.getWidth(), Math.min(image.getWidth(), image.getHeight())), "png",
                out);
        return out.toByteArray();
    }

    private static Map<String, String> labels() {
        return new HashMap<>(Map.ofEntries(
                entry("hint", L10N.t("plugin.assetviewer.model.hint")),
                entry("textures", L10N.t("plugin.assetviewer.model.texture.title")),
                entry("search", L10N.t("plugin.assetviewer.model.texture.search")),
                entry("all", L10N.t("plugin.assetviewer.model.filter.all")),
                entry("no_results", L10N.t("plugin.assetviewer.model.texture.empty")),
                entry("no_texture", L10N.t("plugin.assetviewer.model.texture.none")),
                entry("texture", L10N.t("plugin.assetviewer.model.texture.load")),
                entry("no_animation", L10N.t("plugin.assetviewer.model.animation.none")),
                entry("no_animations_found", L10N.t("plugin.assetviewer.model.animation.empty")),
                entry("search_animations", L10N.t("plugin.assetviewer.model.animation.search")),
                entry("no_animation_results", L10N.t("plugin.assetviewer.model.animation.search.empty")),
                entry("previous_animation", L10N.t("plugin.assetviewer.model.animation.previous")),
                entry("next_animation", L10N.t("plugin.assetviewer.model.animation.next")),
                entry("blocks", L10N.t("plugin.assetviewer.structure.block.title")),
                entry("search_blocks", L10N.t("plugin.assetviewer.structure.block.search")),
                entry("no_blocks", L10N.t("plugin.assetviewer.structure.block.empty")),
                entry("view_front", L10N.t("plugin.assetviewer.model.view.front")),
                entry("view_side", L10N.t("plugin.assetviewer.model.view.side")),
                entry("view_top", L10N.t("plugin.assetviewer.model.view.top")),
                entry("view_reset", L10N.t("plugin.assetviewer.model.view.reset")),
                entry("ortho", L10N.t("plugin.assetviewer.model.view.orthographic")),
                entry("rotate", L10N.t("plugin.assetviewer.model.control.rotate")),
                entry("grid", L10N.t("plugin.assetviewer.model.view.grid")),
                entry("speed", L10N.t("plugin.assetviewer.model.animation.speed")),
                entry("triangles", L10N.t("plugin.assetviewer.model.mesh.triangles"))));
    }

    @Override
    public CompletionStage<?> ready() {
        return prepared;
    }

    @Override
    public void close() {
        closed = true;
    }

    private Prepared prepare(Object source) throws IOException {
        var skins = new ArrayList<Skin>();
        var mesh = new Mesh();
        var model = source instanceof Model m ? m : null;
        StructureReader.Summary structure = null;
        List<Block> blocks = null;
        var file = model == null ? (Path) source : model.getFile().toPath();
        if (model == null) {
            blocks = new ArrayList<>();
            structure = readStructure(file, mesh, skins, blocks);
        } else switch (model.getType()) {
            case JSON -> JsonModelReader.read(file, mesh);
            case BEDROCK -> BedrockModelReader.read(Text.json(file), mesh);
            case JAVA -> JavaModelReader.read(Text.read(file), mesh);
            case OBJ -> {
                var files = model.getFiles();
                var mtl = files.length > 1 ? files[1].toPath() :
                        file.resolveSibling(file.getFileName().toString().replaceFirst("(?i)\\.obj$", "") + ".mtl");
                ObjModelReader.read(file, mtl, mesh);
            }
            default -> throw new IOException("Unsupported model type: " + model.getType());
        }
        var built = mesh.build();
        if (built.parts().isEmpty())
            throw new IOException(L10N.t("plugin.assetviewer.model.error.geometry.empty", file.getFileName()));

        boolean block = model == null || model.getType() == Model.Type.JSON || model.getType() == Model.Type.OBJ;
        if (model != null) {
            if (block)
                addTextureMappings(model, skins);
            addProjectTextures(skins);
        }
        var labels = labels();
        if (structure != null)
            labels.put("summary", L10N.t("plugin.assetviewer.structure.summary",
                    structure.size().stream().map(String::valueOf).collect(Collectors.joining(" × ")),
                    structure.blocks().stream().mapToInt(StructureReader.Usage::count).sum(),
                    structure.blocks().size()));
        var clips = animationsFor(mesh);
        var listing = clips.stream().map(c -> new Listing(c.group(), c.name(), c.length(), c.loop())).toList();
        var json = GSON.toJson(new Data(built.parts(), mesh.bones(), listing, skins, labels, block,
                model != null && model.getType() == Model.Type.JAVA, blocks)).getBytes(StandardCharsets.UTF_8);
        return new Prepared(json, built.vertices(), clips);
    }

    private StructureReader.Summary readStructure(Path file, Mesh mesh, List<Skin> skins, List<Block> blocks)
            throws IOException {
        var vanilla = new ResourcePackInfo.Vanilla(workspace).packFile();
        var modAssets = GeneratorUtils.getSpecificRoot(workspace, workspace.getGeneratorConfiguration(),
                "mod_assets_root");
        if (vanilla == null || modAssets == null)
            throw new IOException(L10N.t("plugin.assetviewer.structure.error.assets.missing"));

        var materials = new HashMap<String, Integer>();
        StructureReader.Summary summary;
        try (var assets = new BlockAssets(modAssets.getParentFile().toPath().toAbsolutePath().normalize(),
                vanilla.toPath())) {
            summary = StructureReader.read(file, assets, mesh);
            for (var material : mesh.materials()) {
                var bytes = material.isEmpty() ? null : assets.read("textures", material, ".png");
                if (bytes != null)
                    materials.put(material, register(() -> firstFrame(bytes)));
            }
            for (var usage : summary.blocks()) {
                var bytes = usage.icon().isEmpty() ? null : assets.read("textures", usage.icon(), ".png");
                var icon = bytes == null ? null : register(() -> tinted(firstFrame(bytes), usage.tint()));
                blocks.add(new Block(usage.id(), usage.name(), usage.count(), icon));
            }
        }
        skins.add(new Skin(file.getFileName().toString(), "", null, materials));
        return summary;
    }

    @Override
    public InputStream handleRequest(String path) throws Exception {
        if (!path.startsWith(root))
            return null;

        var name = path.substring(root.length());
        return switch (name) {
            case "scene.json" -> prepared.state() == Future.State.SUCCESS
                    ? new ByteArrayInputStream(prepared.resultNow().json())
                    : json(Map.of("loading", L10N.t("plugin.assetviewer.loading")));
            case "geometry.bin" -> new ByteArrayInputStream(prepared.resultNow().geometry());
            case "loaded.json" -> json(new Loaded(choosing, loaded));
            case "load-texture" -> {
                if (!choosing) {
                    choosing = true;
                    SwingUtilities.invokeLater(this::loadTexture);
                }
                yield InputStream.nullInputStream();
            }
            default -> {
                var indexed = INDEXED.matcher(name);
                if (!indexed.matches())
                    yield Pages.open(name);
                boolean clip = indexed.group(1) != null;
                int index = Integer.parseInt(indexed.group(clip ? 1 : 2));
                if (clip) {
                    var clips = prepared.resultNow().clips();
                    yield index < clips.size() ? json(clips.get(index).channels()) : null;
                }
                yield index < textures.size() ? new ByteArrayInputStream(textures.get(index).call()) : null;
            }
        };
    }

    private List<AnimationReader.Clip> animationsFor(Mesh mesh) {
        var names = mesh.bones().stream().map(Mesh.Bone::name).collect(Collectors.toSet());
        if (names.isEmpty())
            return List.of();
        var files = workspace.getFolderManager().getModelAnimationsDir()
                .listFiles((dir, name) -> name.endsWith(".java"));
        if (files == null)
            return List.of();

        var all = Stream.of(files).parallel().flatMap(file -> {
            var group = file.getName().substring(0, file.getName().length() - ".java".length());
            try {
                return AnimationReader.read(file.toPath()).stream().map(clip -> clip.in(group));
            } catch (IOException | RuntimeException e) {
                Log.warn("Could not read animation {}", group, e);
                return Stream.empty();
            }
        }).collect(Collectors.toCollection(ArrayList::new));
        all.sort(Comparator.comparing(AnimationReader.Clip::group, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(AnimationReader.Clip::name, String.CASE_INSENSITIVE_ORDER));
        var matching = all.stream()
                .filter(clip -> clip.channels().stream().anyMatch(channel -> names.contains(channel.bone()))).toList();
        return matching.isEmpty() ? all : matching;
    }

    private void addTextureMappings(Model model, List<Skin> skins) {
        var mappings = TexturedModel.getTextureMappingsForModel(workspace, model);
        if (mappings == null)
            return;

        var group = L10N.t("plugin.assetviewer.model.texture.group.mapping");
        var vanilla = vanillaTextures(mappings.values().stream().flatMap(mapping -> mapping.map().values().stream()));
        var indices = new HashMap<String, Integer>();
        mappings.entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<String, TexturedModel.TextureMapping> e) -> !e.getKey()
                        .equals("default")).thenComparing(Map.Entry::getKey))
                .forEach(entry -> {
                    var materials = new TreeMap<String, Integer>();
                    entry.getValue().map().forEach((material, holder) -> {
                        if (!holder.isEmpty())
                            materials.put(material, indices.computeIfAbsent(holder.getRawTextureName(), name -> {
                                var bytes = vanilla.get(name);
                                return register(bytes != null ? () -> firstFrame(bytes)
                                        : () -> png(holder.toTexture(TextureType.BLOCK)));
                            }));
                    });
                    var preview = materials.isEmpty() ? null : materials.firstEntry().getValue();
                    skins.add(new Skin(entry.getKey(), group, preview, materials));
                });
    }

    private Map<String, byte[]> vanillaTextures(Stream<TextureHolder> holders) {
        var names = holders.map(TextureHolder::getRawTextureName).filter(name -> name.startsWith("minecraft:"))
                .collect(Collectors.toSet());
        var folder = workspace.getGeneratorConfiguration().getSpecificRoot("vanilla_block_textures_dir");
        var jar = names.isEmpty() ? null : new ResourcePackInfo.Vanilla(workspace).packFile();
        var found = new HashMap<String, byte[]>();
        if (jar == null || folder == null)
            return found;

        try (var zip = new ZipFile(jar)) {
            for (var name : names) {
                var entry = zip.getEntry(folder + "/" + name.substring("minecraft:".length()) + ".png");
                if (entry != null)
                    try (var in = zip.getInputStream(entry)) {
                        found.put(name, in.readAllBytes());
                    }
            }
        } catch (IOException e) {
            Log.warn("Could not read vanilla textures from {}", jar, e);
        }
        return found;
    }

    private void addProjectTextures(List<Skin> skins) {
        for (var type : TextureType.values()) {
            var group = type.toString();
            CustomTexture.getTexturesOfType(workspace, type).stream()
                    .sorted(Comparator.comparing(Texture::getTextureName, String.CASE_INSENSITIVE_ORDER))
                    .forEach(texture -> skins.add(new Skin(texture.getTextureName(), group,
                            register(() -> png(texture)), null)));
        }
    }

    private int register(Callable<byte[]> texture) {
        var cache = new AtomicReference<byte[]>();
        textures.add(() -> {
            var bytes = cache.get();
            if (bytes == null)
                cache.set(bytes = texture.call());
            return bytes;
        });
        return textures.size() - 1;
    }

    private void loadTexture() {
        try {
            var file = closed ? null : FileDialogs.getOpenDialog(owner, new String[]{".png"});
            if (file != null) {
                loaded.add(new Skin(file.getName(), L10N.t("plugin.assetviewer.model.texture.group.file"),
                        register(() -> Files.readAllBytes(file.toPath())), null));
            }
        } finally {
            choosing = false;
        }
    }

    private byte[] png(Texture texture) throws IOException {
        BufferedImage image;
        if (texture instanceof CustomTexture custom) {
            var file = custom.getTextureFile();
            if (!new File(file.getPath() + ".mcmeta").isFile())
                return Files.readAllBytes(file.toPath());
            image = ImageIO.read(file);
            if (image == null)
                throw new IOException("Not an image: " + file);
        } else {
            image = ImageUtils.toBufferedImage(texture.getTextureIcon(workspace).getImage());
        }
        return firstFrame(image);
    }

    private record Prepared(byte[] json, byte[] geometry, List<AnimationReader.Clip> clips) {
    }

    private record Data(List<Mesh.Part> parts, List<Mesh.Bone> bones, List<Listing> animations, List<Skin> skins,
                        Map<String, String> labels, boolean block, boolean lit,
                        List<Block> blocks) {
    }

    private record Block(String id, String name, int count, Integer icon) {
    }

    private record Listing(String group, String name, double length, boolean loop) {
    }

    private record Skin(String name, String group, Integer texture, Map<String, Integer> materials) {
    }

    private record Loaded(boolean choosing, List<Skin> skins) {
    }
}
