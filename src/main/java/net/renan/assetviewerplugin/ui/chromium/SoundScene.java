package net.renan.assetviewerplugin.ui.chromium;

import com.google.gson.Gson;
import net.mcreator.ui.init.L10N;
import net.mcreator.workspace.Workspace;
import net.mcreator.workspace.elements.SoundElement;
import net.renan.assetviewerplugin.audio.Controls;
import net.renan.assetviewerplugin.audio.SoundPlayer;
import net.renan.assetviewerplugin.util.Pages;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static java.util.Map.entry;

public final class SoundScene implements Scene {

    private static final Gson GSON = new Gson();
    private static final Controls CONTROLS = new Controls();
    private static final Pattern COMMAND =
            Pattern.compile("(state|play|toggle|stop|seek|volume|speed|pitch|mute|loop|link)(?:/(\\d{1,5}))?");

    private final String root;
    private final List<Path> files;
    private final byte[] json;
    private SoundPlayer player;
    private int index = -1;
    private boolean closed;

    public SoundScene(Workspace workspace, SoundElement sound, String root) throws IOException {
        this.root = root;
        var folder = workspace.getFolderManager().getSoundsDir();
        if (folder == null || sound.getFiles().isEmpty())
            throw new IOException(L10N.t("plugin.assetviewer.sound.error.files.empty"));
        var names = List.copyOf(sound.getFiles());
        files = names.stream().map(name -> folder.toPath().resolve(name + ".ogg")).toList();
        json = bytes(Map.of("files", names, "labels", labels()));
    }

    private static Map<String, String> labels() {
        return Map.ofEntries(
                entry("loading", L10N.t("plugin.assetviewer.loading")),
                entry("play", L10N.t("plugin.assetviewer.sound.control.play")),
                entry("pause", L10N.t("plugin.assetviewer.sound.control.pause")),
                entry("stop", L10N.t("plugin.assetviewer.sound.control.stop")),
                entry("previous", L10N.t("plugin.assetviewer.sound.file.previous")),
                entry("next", L10N.t("plugin.assetviewer.sound.file.next")),
                entry("loop", L10N.t("plugin.assetviewer.sound.control.loop")),
                entry("mute", L10N.t("plugin.assetviewer.sound.control.mute")),
                entry("volume", L10N.t("plugin.assetviewer.sound.control.volume")),
                entry("speed", L10N.t("plugin.assetviewer.sound.control.speed")),
                entry("pitch", L10N.t("plugin.assetviewer.sound.control.pitch")),
                entry("link", L10N.t("plugin.assetviewer.sound.control.link")),
                entry("seek", L10N.t("plugin.assetviewer.sound.control.seek")),
                entry("mono", L10N.t("plugin.assetviewer.sound.channel.mono")),
                entry("stereo", L10N.t("plugin.assetviewer.sound.channel.stereo")),
                entry("stereo_hint", L10N.t("plugin.assetviewer.sound.channel.stereo.hint")),
                entry("error_sound", L10N.t("plugin.assetviewer.sound.error.playback")));
    }

    private static byte[] bytes(Object value) {
        return GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public InputStream handleRequest(String path) throws IOException {
        if (!path.startsWith(root))
            return null;

        var name = path.substring(root.length());
        if (name.equals("sounds.json"))
            return new ByteArrayInputStream(json);
        if (name.equals("peaks.json"))
            return new ByteArrayInputStream(bytes(peaks()));

        var command = COMMAND.matcher(name);
        if (!command.matches())
            return Pages.open(name);
        int value = command.group(2) == null ? 0 : Integer.parseInt(command.group(2));
        return new ByteArrayInputStream(bytes(execute(command.group(1), value)));
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (player != null)
            player.close();
    }

    private synchronized float[] peaks() {
        return player == null ? new float[0] : player.peaks(400);
    }

    private synchronized State execute(String command, int value) {
        switch (command) {
            case "play" -> play(value);
            case "toggle" -> {
                if (player != null)
                    player.toggle();
            }
            case "stop" -> {
                if (player != null)
                    player.stop();
            }
            case "seek" -> {
                if (player != null)
                    player.seek(value / 10000d);
            }
            case "volume" -> {
                CONTROLS.volume = Math.min(value, 100);
                CONTROLS.muted = false;
            }
            case "speed" -> {
                if (!CONTROLS.linked)
                    CONTROLS.speed = Math.clamp(value, 50, 200);
            }
            case "pitch" -> {
                CONTROLS.pitch = Math.clamp(value, 50, 200);
                if (CONTROLS.linked)
                    CONTROLS.speed = CONTROLS.pitch;
            }
            case "mute" -> CONTROLS.muted = !CONTROLS.muted;
            case "loop" -> CONTROLS.loop = !CONTROLS.loop;
            case "link" -> {
                CONTROLS.linked = !CONTROLS.linked;
                if (CONTROLS.linked)
                    CONTROLS.speed = CONTROLS.pitch;
            }
            default -> {
            }
        }
        return new State(index, CONTROLS.volume, CONTROLS.speed, CONTROLS.pitch, CONTROLS.muted, CONTROLS.loop,
                CONTROLS.linked, player == null ? null : player.status());
    }

    private void play(int file) {
        if (closed || file >= files.size())
            return;
        if (player != null)
            player.close();
        index = file;
        player = new SoundPlayer(files.get(file), CONTROLS);
    }

    private record State(int index, int volume, int speed, int pitch, boolean muted, boolean loop, boolean linked,
                         SoundPlayer.Status sound) {
    }
}
