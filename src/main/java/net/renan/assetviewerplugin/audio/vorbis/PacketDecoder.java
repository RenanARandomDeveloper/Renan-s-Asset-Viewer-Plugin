package net.renan.assetviewerplugin.audio.vorbis;

import java.io.IOException;
import java.util.stream.IntStream;

import static net.renan.assetviewerplugin.audio.vorbis.Bits.ilog;

final class PacketDecoder {

    private final Setup setup;
    private final Lapping lapping;

    PacketDecoder(Setup setup) {
        this.setup = setup;
        lapping = new Lapping(setup.blocksize(), setup.channels());
    }

    private static void uncouple(float[] magnitude, float[] angle) {
        for (int i = 0; i < magnitude.length; i++) {
            float m = magnitude[i], a = angle[i];
            if (m > 0 ? a > 0 : a <= 0) {
                angle[i] = m > 0 ? m - a : m;
                magnitude[i] = m > 0 ? m : m - a;
            } else {
                angle[i] = m > 0 ? m : m + a;
                magnitude[i] = m > 0 ? m + a : m;
            }
        }
    }

    float[][] decode(byte[] packet) throws IOException {
        var in = new Bits(packet);
        if (in.read(1) != 0)
            return null;
        var modes = setup.modes();
        int index = in.read(ilog(modes.length - 1));
        if (index >= modes.length)
            throw new IOException("Invalid Vorbis mode");
        var mode = modes[index];
        int channels = setup.channels(), half = setup.blocksize()[mode.flag()] / 2;
        boolean previousLong = true, nextLong = true;
        if (mode.flag() == 1) {
            previousLong = in.read(1) != 0;
            nextLong = in.read(1) != 0;
        }
        var map = setup.mappings()[mode.mapping()];

        var curves = new float[channels][];
        var silent = new boolean[channels];
        for (int c = 0; c < channels; c++) {
            curves[c] = setup.floors()[map.floor()[map.mux()[c]]].curve(in, half);
            silent[c] = curves[c] == null;
        }
        for (int s = 0; s < map.magnitude().length; s++)
            if (!silent[map.magnitude()[s]] || !silent[map.angle()[s]])
                silent[map.magnitude()[s]] = silent[map.angle()[s]] = false;

        var spectrum = residues(in, map, silent, half);
        for (int s = map.magnitude().length - 1; s >= 0; s--)
            uncouple(spectrum[map.magnitude()[s]], spectrum[map.angle()[s]]);

        for (int c = 0; c < channels; c++) {
            if (curves[c] == null)
                spectrum[c] = null;
            else
                for (int i = 0; i < half; i++)
                    spectrum[c][i] *= curves[c][i];
        }
        return lapping.add(mode.flag(), previousLong, nextLong, spectrum);
    }

    private float[][] residues(Bits in, Setup.Mapping map, boolean[] silent, int half) {
        int channels = setup.channels();
        var spectrum = new float[channels][half];
        for (int s = 0; s < map.residue().length; s++) {
            int submap = s;
            var members = IntStream.range(0, channels).filter(c -> map.mux()[c] == submap).toArray();
            var residue = setup.residues()[map.residue()[s]];
            if (residue.type == 2) {
                if (IntStream.of(members).allMatch(c -> silent[c]))
                    continue;
                var vector = new float[1][half * members.length];
                residue.decode(in, vector, new boolean[1]);
                for (int m = 0; m < members.length; m++)
                    for (int i = 0; i < half; i++)
                        spectrum[members[m]][i] = vector[0][i * members.length + m];
            } else {
                var vectors = new float[members.length][];
                var skip = new boolean[members.length];
                for (int m = 0; m < members.length; m++) {
                    vectors[m] = spectrum[members[m]];
                    skip[m] = silent[members[m]];
                }
                residue.decode(in, vectors, skip);
            }
        }
        return spectrum;
    }
}
