package net.renan.assetviewerplugin.audio.vorbis;

import java.io.IOException;
import java.util.List;

import static net.renan.assetviewerplugin.audio.vorbis.Bits.ilog;

record Setup(int channels, int rate, int[] blocksize, Floor[] floors, Residue[] residues, Mapping[] mappings,
             Mode[] modes) {

    static Setup read(List<byte[]> packets) throws IOException {
        var id = header(packets, 0, 1);
        if (id.read(32) != 0)
            throw new IOException("Unsupported Vorbis version");
        int channels = id.read(8), rate = id.read(32);
        id.read(32);
        id.read(32);
        id.read(32);
        int[] blocksize = {1 << id.read(4), 1 << id.read(4)};
        if (channels == 0 || rate <= 0 || blocksize[0] < 64 || blocksize[0] > blocksize[1] || blocksize[1] > 8192)
            throw new IOException("Invalid Vorbis identification header");

        var in = header(packets, 2, 5);
        var books = new Codebook[in.read(8) + 1];
        for (int i = 0; i < books.length; i++)
            books[i] = new Codebook(in);
        for (int i = in.read(6) + 1; i > 0; i--)
            if (in.read(16) != 0)
                throw new IOException("Invalid Vorbis time domain transform");
        var floors = new Floor[in.read(6) + 1];
        for (int i = 0; i < floors.length; i++) {
            if (in.read(16) != 1)
                throw new IOException("Unsupported Vorbis floor type");
            floors[i] = new Floor(in, books);
        }
        var residues = new Residue[in.read(6) + 1];
        for (int i = 0; i < residues.length; i++)
            residues[i] = new Residue(in, books);
        var mappings = new Mapping[in.read(6) + 1];
        for (int i = 0; i < mappings.length; i++) {
            if (in.read(16) != 0)
                throw new IOException("Invalid Vorbis mapping type");
            mappings[i] = Mapping.read(in, channels, floors.length, residues.length);
        }
        var modes = new Mode[in.read(6) + 1];
        for (int i = 0; i < modes.length; i++) {
            int flag = in.read(1);
            in.read(16);
            in.read(16);
            int mapping = in.read(8);
            if (mapping >= mappings.length)
                throw new IOException("Invalid Vorbis mode");
            modes[i] = new Mode(flag, mapping);
        }
        return new Setup(channels, rate, blocksize, floors, residues, mappings, modes);
    }

    private static Bits header(List<byte[]> packets, int index, int type) throws IOException {
        var data = packets.get(index);
        if (data.length < 7 || data[0] != type || !new String(data, 1, 6).equals("vorbis"))
            throw new IOException("Invalid Vorbis header " + index);
        var bits = new Bits(data);
        bits.read(24);
        bits.read(24);
        bits.read(8);
        return bits;
    }

    record Mode(int flag, int mapping) {
    }

    record Mapping(int[] magnitude, int[] angle, int[] mux, int[] floor, int[] residue) {

        private static Mapping read(Bits in, int channels, int floors, int residues) throws IOException {
            int submaps = in.read(1) != 0 ? in.read(4) + 1 : 1;
            int steps = in.read(1) != 0 ? in.read(8) + 1 : 0;
            int[] magnitude = new int[steps], angle = new int[steps], mux = new int[channels];
            for (int i = 0; i < steps; i++) {
                magnitude[i] = in.read(ilog(channels - 1));
                angle[i] = in.read(ilog(channels - 1));
                if (magnitude[i] == angle[i] || magnitude[i] >= channels || angle[i] >= channels)
                    throw new IOException("Invalid Vorbis channel coupling");
            }
            if (in.read(2) != 0)
                throw new IOException("Invalid Vorbis mapping");
            if (submaps > 1)
                for (int c = 0; c < channels; c++)
                    if ((mux[c] = in.read(4)) >= submaps)
                        throw new IOException("Invalid Vorbis mapping");
            int[] floor = new int[submaps], residue = new int[submaps];
            for (int i = 0; i < submaps; i++) {
                in.read(8);
                floor[i] = in.read(8);
                residue[i] = in.read(8);
                if (floor[i] >= floors || residue[i] >= residues)
                    throw new IOException("Invalid Vorbis mapping");
            }
            return new Mapping(magnitude, angle, mux, floor, residue);
        }
    }
}
