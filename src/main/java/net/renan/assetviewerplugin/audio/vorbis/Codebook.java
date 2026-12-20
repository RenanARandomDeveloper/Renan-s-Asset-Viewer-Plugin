package net.renan.assetviewerplugin.audio.vorbis;

import java.io.IOException;
import java.util.Arrays;

import static net.renan.assetviewerplugin.audio.vorbis.Bits.ilog;

final class Codebook {
    final int dimensions;
    final float[] table;
    private int[] tree = new int[64];
    private int nodes = 1;

    Codebook(Bits in) throws IOException {
        if (in.read(24) != 0x564342)
            throw new IOException("Invalid Vorbis codebook");
        dimensions = in.read(16);
        int entries = in.read(24);
        var lengths = new int[entries];
        if (in.read(1) != 0) {
            int entry = 0, length = in.read(5) + 1;
            while (entry < entries) {
                int run = in.read(ilog(entries - entry));
                if (run > entries - entry)
                    throw new IOException("Invalid Vorbis codebook");
                Arrays.fill(lengths, entry, entry + run, length++);
                entry += run;
            }
        } else {
            boolean sparse = in.read(1) != 0;
            for (int i = 0; i < entries; i++)
                lengths[i] = sparse && in.read(1) == 0 ? 0 : in.read(5) + 1;
        }

        var free = new int[33];
        int first = 0;
        while (first < entries && lengths[first] == 0)
            first++;
        if (first < entries) {
            insert(0, lengths[first], first);
            for (int i = 1; i <= lengths[first]; i++)
                free[i] = 1 << 32 - i;
        }
        for (int entry = first + 1; entry < entries; entry++) {
            int length = lengths[entry], depth = length;
            if (length == 0)
                continue;
            while (depth > 0 && free[depth] == 0)
                depth--;
            if (depth == 0)
                throw new IOException("Invalid Vorbis codebook");
            int code = free[depth];
            free[depth] = 0;
            insert(code, length, entry);
            for (int i = length; i > depth; i--)
                free[i] = code + (1 << 32 - i);
        }

        int type = in.read(4);
        if (type == 0) {
            table = null;
            return;
        }
        if (type > 2)
            throw new IOException("Invalid Vorbis codebook lookup");
        double minimum = unpack(in.read(32)), delta = unpack(in.read(32));
        int bits = in.read(4) + 1;
        boolean sequence = in.read(1) != 0;
        int values = entries * dimensions;
        if (type == 1)
            for (values = 0; Math.pow(values + 1, dimensions) <= entries; )
                values++;
        var multiplicands = new int[values];
        for (int i = 0; i < values; i++)
            multiplicands[i] = in.read(bits);
        table = new float[entries * dimensions];
        for (int entry = 0; entry < entries; entry++) {
            double last = 0;
            long divisor = 1;
            for (int j = 0; j < dimensions; j++) {
                int index = type == 1 ? (int) (entry / divisor % values) : entry * dimensions + j;
                double value = multiplicands[index] * delta + minimum + last;
                table[entry * dimensions + j] = (float) value;
                if (sequence)
                    last = value;
                divisor *= values;
            }
        }
    }

    private static double unpack(int value) {
        double mantissa = value & 0x1fffff;
        return (value < 0 ? -mantissa : mantissa) * Math.pow(2, (value >>> 21 & 0x3ff) - 788);
    }

    private void insert(int code, int length, int entry) {
        int node = 0;
        for (int i = 0; i < length; i++) {
            int slot = node * 2 + (code >>> 31 - i & 1);
            if (i == length - 1) {
                tree[slot] = -entry - 1;
                return;
            }
            if (tree[slot] <= 0) {
                if (nodes * 2 + 2 > tree.length)
                    tree = Arrays.copyOf(tree, tree.length * 2);
                tree[slot] = nodes++;
            }
            node = tree[slot];
        }
    }

    int scalar(Bits in) {
        int node = 0;
        while (!in.overrun) {
            int next = tree[node * 2 + in.read(1)];
            if (next < 0)
                return -next - 1;
            if (next == 0)
                break;
            node = next;
        }
        return 0;
    }
}
