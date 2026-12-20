package net.renan.assetviewerplugin.minecraft;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipFile;

public final class BlockAssets implements Closeable {

    private final Path assets;
    private final ZipFile vanilla;
    private final Map<String, JsonObject> json = new HashMap<>();

    public BlockAssets(Path assets, Path vanilla) throws IOException {
        this.assets = assets;
        this.vanilla = new ZipFile(vanilla.toFile());
    }

    public byte[] read(String folder, String id, String extension) throws IOException {
        int colon = id.indexOf(':');
        var name = (colon < 0 ? "minecraft" : id.substring(0, colon)) + "/" + folder + "/" + id.substring(colon + 1)
                + extension;
        var local = assets.resolve(name).normalize();
        if (local.startsWith(assets) && Files.isRegularFile(local))
            return Files.readAllBytes(local);
        var entry = vanilla.getEntry("assets/" + name);
        if (entry == null)
            return null;
        try (var in = vanilla.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    JsonObject json(String folder, String id) throws IOException {
        var key = folder + "/" + id;
        var cached = json.get(key);
        if (cached == null) {
            var bytes = read(folder, id, ".json");
            try {
                cached = bytes == null ? new JsonObject() :
                        JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (RuntimeException ignored) {
                cached = new JsonObject();
            }
            json.put(key, cached);
        }
        return cached;
    }

    @Override
    public void close() throws IOException {
        vanilla.close();
    }
}
