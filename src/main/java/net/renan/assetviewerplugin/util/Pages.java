package net.renan.assetviewerplugin.util;

import module java.base;

public final class Pages {

    private static final Pattern NAME = Pattern.compile("\\w+\\.(?:html|js|css)");
    private static final Map<String, byte[]> CACHE = new ConcurrentHashMap<>();

    public static InputStream open(String name) throws IOException {
        if (!NAME.matcher(name).matches())
            return null;
        var bytes = CACHE.get(name);
        if (bytes == null) {
            try (var in = Pages.class.getResourceAsStream("/assetviewer/" + name)) {
                if (in == null)
                    return null;
                CACHE.put(name, bytes = in.readAllBytes());
            }
        }
        return new ByteArrayInputStream(bytes);
    }
}
