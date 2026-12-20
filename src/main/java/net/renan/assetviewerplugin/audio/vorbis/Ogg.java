package net.renan.assetviewerplugin.audio.vorbis;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

record Ogg(List<byte[]> packets, long length) {

    static Ogg read(byte[] file) throws IOException {
        var packets = new ArrayList<byte[]>();
        var packet = new ByteArrayOutputStream();
        var buffer = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        long last = -1;
        for (int page = 0; page + 27 <= file.length; ) {
            if (file[page] != 'O' || file[page + 1] != 'g' || file[page + 2] != 'g' || file[page + 3] != 'S')
                throw new IOException("Not an Ogg file");
            int segments = file[page + 26] & 255, data = page + 27 + segments;
            if (data > file.length)
                throw new IOException("Truncated Ogg file");
            for (int i = 0; i < segments; i++) {
                int size = file[page + 27 + i] & 255;
                if (data + size > file.length)
                    throw new IOException("Truncated Ogg file");
                packet.write(file, data, size);
                data += size;
                if (size < 255) {
                    packets.add(packet.toByteArray());
                    packet.reset();
                }
            }
            long granule = buffer.getLong(page + 6);
            if (granule >= 0)
                last = granule;
            page = data;
        }
        return new Ogg(packets, last);
    }
}
