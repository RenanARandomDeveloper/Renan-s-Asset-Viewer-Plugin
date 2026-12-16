package net.renan.assetviewerplugin.minecraft;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

final class Nbt {

    static Map<?, ?> read(Path file, Set<String> skip) throws IOException {
        byte[] data;
        try (var in = new GZIPInputStream(Files.newInputStream(file), 1 << 16)) {
            data = in.readAllBytes();
        }
        var buffer = ByteBuffer.wrap(data);
        try {
            if (buffer.get() != 10)
                throw new IOException("Not an NBT compound: " + file.getFileName());
            string(buffer);
            return (Map<?, ?>) payload(buffer, 10, 0, skip);
        } catch (BufferUnderflowException | IllegalArgumentException e) {
            throw new IOException("Truncated NBT: " + file.getFileName(), e);
        }
    }

    private static Object payload(ByteBuffer in, int type, int depth, Set<String> skip) throws IOException {
        if (depth > 512)
            throw new IOException("NBT nested too deeply");
        return switch (type) {
            case 1 -> in.get();
            case 2 -> in.getShort();
            case 3 -> in.getInt();
            case 4 -> in.getLong();
            case 5 -> in.getFloat();
            case 6 -> in.getDouble();
            case 7, 11, 12 -> {
                advance(in, (long) in.getInt() * (type == 7 ? 1 : type == 11 ? 4 : 8));
                yield null;
            }
            case 8 -> string(in);
            case 9 -> {
                int element = in.get(), size = in.getInt();
                var list = new ArrayList<>(Math.clamp(size, 0, 1 << 16));
                for (int i = 0; i < size; i++)
                    list.add(payload(in, element, depth + 1, skip));
                yield list;
            }
            case 10 -> {
                var map = new HashMap<String, Object>(4);
                for (int tag = in.get(); tag != 0; tag = in.get()) {
                    var name = string(in);
                    if (skip.contains(name))
                        skip(in, tag, depth + 1);
                    else
                        map.put(name, payload(in, tag, depth + 1, skip));
                }
                yield map;
            }
            default -> throw new IOException("Unknown NBT tag " + type);
        };
    }

    private static void skip(ByteBuffer in, int type, int depth) throws IOException {
        if (depth > 512)
            throw new IOException("NBT nested too deeply");
        switch (type) {
            case 1 -> advance(in, 1);
            case 2 -> advance(in, 2);
            case 3, 5 -> advance(in, 4);
            case 4, 6 -> advance(in, 8);
            case 7 -> advance(in, in.getInt());
            case 11 -> advance(in, in.getInt() * 4L);
            case 12 -> advance(in, in.getInt() * 8L);
            case 8 -> advance(in, in.getShort() & 0xFFFF);
            case 9 -> {
                int element = in.get(), size = in.getInt();
                for (int i = 0; i < size; i++)
                    skip(in, element, depth + 1);
            }
            case 10 -> {
                for (int tag = in.get(); tag != 0; tag = in.get()) {
                    advance(in, in.getShort() & 0xFFFF);
                    skip(in, tag, depth + 1);
                }
            }
            default -> throw new IOException("Unknown NBT tag " + type);
        }
    }

    private static void advance(ByteBuffer in, long bytes) {
        if (bytes < 0 || bytes > in.remaining())
            throw new BufferUnderflowException();
        in.position(in.position() + (int) bytes);
    }

    private static String string(ByteBuffer in) throws IOException {
        int length = in.getShort() & 0xFFFF, from = in.arrayOffset() + in.position();
        advance(in, length);
        var bytes = in.array();
        for (int i = from; i < from + length; i++)
            if (bytes[i] <= 0)
                return new DataInputStream(new ByteArrayInputStream(
                        ByteBuffer.allocate(2 + length).putShort((short) length).put(bytes, from, length).array()))
                        .readUTF();
        return new String(bytes, from, length, StandardCharsets.ISO_8859_1);
    }
}
