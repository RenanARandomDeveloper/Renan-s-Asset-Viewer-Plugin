package net.renan.assetviewerplugin.minecraft;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

final class Nbt {

    static Map<?, ?> read(Path file) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (in.readByte() != 10)
                throw new IOException("Not an NBT compound: " + file.getFileName());
            in.readUTF();
            return (Map<?, ?>) payload(in, 10, 0);
        }
    }

    private static Object payload(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 512)
            throw new IOException("NBT nested too deeply");
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7, 11, 12 -> {
                in.skipNBytes((long) in.readInt() * (type == 7 ? 1 : type == 11 ? 4 : 8));
                yield null;
            }
            case 8 -> in.readUTF();
            case 9 -> {
                int element = in.readByte(), size = in.readInt();
                var list = new ArrayList<>();
                for (int i = 0; i < size; i++)
                    list.add(payload(in, element, depth + 1));
                yield list;
            }
            case 10 -> {
                var map = new HashMap<String, Object>();
                for (int tag = in.readByte(); tag != 0; tag = in.readByte())
                    map.put(in.readUTF(), payload(in, tag, depth + 1));
                yield map;
            }
            default -> throw new IOException("Unknown NBT tag " + type);
        };
    }
}
