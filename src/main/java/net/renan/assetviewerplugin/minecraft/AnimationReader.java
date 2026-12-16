package net.renan.assetviewerplugin.minecraft;

import net.renan.assetviewerplugin.util.Log;
import net.renan.assetviewerplugin.util.Text;

import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

public final class AnimationReader {

    private static final Pattern DEFINITION = Pattern.compile(
            "AnimationDefinition\\s+(\\w+)\\s*=\\s*(?:AnimationDefinition\\s*\\.\\s*)?Builder\\s*\\.\\s*withLength\\(([^)]*)\\)");
    private static final Pattern CHANNEL = Pattern.compile("\\.\\s*addAnimation\\(\\s*\"([^\"]*)\"\\s*,\\s*"
            + "new\\s+AnimationChannel\\(\\s*(?:AnimationChannel\\s*\\.\\s*)?Targets\\s*\\.\\s*(\\w+)");
    private static final Pattern KEYFRAME = Pattern.compile("new\\s+Keyframe\\(\\s*([^,]*),\\s*"
            + "(?:KeyframeAnimations\\s*\\.\\s*)?(\\w+)\\(([^)]*)\\)\\s*,\\s*"
            + "(?:AnimationChannel\\s*\\.\\s*)?Interpolations\\s*\\.\\s*(\\w+)");

    private static final Map<Path, SoftReference<Cached>> CACHE = new ConcurrentHashMap<>();

    public static List<Clip> read(Path file) throws IOException {
        var attributes = Files.readAttributes(file, BasicFileAttributes.class);
        long modified = attributes.lastModifiedTime().toMillis(), size = attributes.size();
        var key = file.toAbsolutePath();
        var reference = CACHE.get(key);
        var cached = reference == null ? null : reference.get();
        if (cached != null && cached.modified == modified && cached.size == size)
            return cached.clips;

        var clips = read(Text.read(file));
        CACHE.put(key, new SoftReference<>(new Cached(modified, size, clips)));
        return clips;
    }

    public static List<Clip> read(String source) {
        var code = JavaModelReader.COMMENT.matcher(source).replaceAll("");
        var clips = new ArrayList<Clip>();
        var definitions = DEFINITION.matcher(code).results().toList();
        for (int d = 0; d < definitions.size(); d++) {
            var body = code.substring(definitions.get(d).end(),
                    d + 1 < definitions.size() ? definitions.get(d + 1).start() : code.length());
            try {
                clips.add(clip(definitions.get(d), body));
            } catch (RuntimeException e) {
                Log.warn("Skipped animation clip {}", definitions.get(d).group(), e);
            }
        }
        return clips;
    }

    private static Clip clip(MatchResult definition, String body) {
        var channels = new ArrayList<Channel>();
        var starts = CHANNEL.matcher(body).results().toList();
        for (int c = 0; c < starts.size(); c++) {
            var keys = KEYFRAME.matcher(body.substring(starts.get(c).end(),
                            c + 1 < starts.size() ? starts.get(c + 1).start() : body.length())).results()
                    .map(AnimationReader::key).toList();
            if (!keys.isEmpty())
                channels.add(new Channel(starts.get(c).group(1), starts.get(c).group(2).toLowerCase(Locale.ENGLISH), keys));
        }
        return new Clip("", definition.group(1), JavaModelReader.number(definition.group(2)),
                body.contains(".looping()"), channels);
    }

    private static Key key(MatchResult m) {
        var v = Arrays.stream(m.group(3).split(",")).mapToDouble(JavaModelReader::number).toArray();
        var value = switch (m.group(2)) {
            case "degreeVec" -> new double[]{Math.toRadians(v[0]), Math.toRadians(v[1]), Math.toRadians(v[2])};
            case "posVec" -> new double[]{v[0], -v[1], v[2]};
            default -> new double[]{v[0] - 1, v[1] - 1, v[2] - 1};
        };
        return new Key(JavaModelReader.number(m.group(1)), value, m.group(4));
    }

    private record Cached(long modified, long size, List<Clip> clips) {
    }

    public record Key(double time, double[] value, String interpolation) {
    }

    public record Channel(String bone, String target, List<Key> keys) {
    }

    public record Clip(String group, String name, double length, boolean loop, List<Channel> channels) {
        public Clip in(String group) {
            return new Clip(group, name, length, loop, channels);
        }
    }
}
