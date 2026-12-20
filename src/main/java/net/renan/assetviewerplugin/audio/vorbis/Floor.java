package net.renan.assetviewerplugin.audio.vorbis;

import java.io.IOException;
import java.util.stream.IntStream;

import static net.renan.assetviewerplugin.audio.vorbis.Bits.ilog;

final class Floor {

    private static final int[] RANGES = {256, 128, 86, 64};
    private static final float[] DB = new float[256];

    static {
        for (int i = 0; i < 256; i++)
            DB[i] = (float) Math.pow(1.0649863e-7, (255 - i) / 255d);
    }

    private final Codebook[] books;
    private final int[] partitionClass, dimensions, subclasses, masters, x, order, low, high;
    private final int[][] subbooks;
    private final int multiplier;

    Floor(Bits in, Codebook[] books) throws IOException {
        this.books = books;
        partitionClass = new int[in.read(5)];
        int classes = 0;
        for (int i = 0; i < partitionClass.length; i++)
            classes = Math.max(classes, (partitionClass[i] = in.read(4)) + 1);
        dimensions = new int[classes];
        subclasses = new int[classes];
        masters = new int[classes];
        subbooks = new int[classes][];
        for (int i = 0; i < classes; i++) {
            dimensions[i] = in.read(3) + 1;
            subclasses[i] = in.read(2);
            if (subclasses[i] != 0 && (masters[i] = in.read(8)) >= books.length)
                throw new IOException("Invalid Vorbis floor");
            subbooks[i] = new int[1 << subclasses[i]];
            for (int j = 0; j < subbooks[i].length; j++)
                if ((subbooks[i][j] = in.read(8) - 1) >= books.length)
                    throw new IOException("Invalid Vorbis floor");
        }
        multiplier = in.read(2) + 1;
        int bits = in.read(4);
        x = new int[2 + IntStream.of(partitionClass).map(c -> dimensions[c]).sum()];
        x[1] = 1 << bits;
        for (int i = 2; i < x.length; i++)
            x[i] = in.read(bits);

        order = IntStream.range(0, x.length).boxed().sorted((a, b) -> Integer.compare(x[a], x[b]))
                .mapToInt(Integer::intValue).toArray();
        low = new int[x.length];
        high = new int[x.length];
        for (int i = 2; i < x.length; i++) {
            int lo = -1, hi = -1;
            for (int j = 0; j < i; j++) {
                if (x[j] < x[i] && (lo < 0 || x[j] > x[lo]))
                    lo = j;
                if (x[j] > x[i] && (hi < 0 || x[j] < x[hi]))
                    hi = j;
            }
            if (lo < 0 || hi < 0)
                throw new IOException("Invalid Vorbis floor");
            low[i] = lo;
            high[i] = hi;
        }
    }

    private static int predict(int x0, int y0, int x1, int y1, int x) {
        int dy = y1 - y0, offset = Math.abs(dy) * (x - x0) / (x1 - x0);
        return dy < 0 ? y0 - offset : y0 + offset;
    }

    private static void line(float[] out, int x0, int y0, int x1, int y1) {
        int dy = y1 - y0, width = x1 - x0, base = dy / width, y = y0, error = 0;
        int step = dy < 0 ? base - 1 : base + 1, remainder = Math.abs(dy) - Math.abs(base) * width;
        if (x0 < out.length)
            out[x0] = DB[Math.clamp(y, 0, 255)];
        for (int x = x0 + 1; x < Math.min(x1, out.length); x++) {
            error += remainder;
            if (error >= width) {
                error -= width;
                y += step;
            } else
                y += base;
            out[x] = DB[Math.clamp(y, 0, 255)];
        }
    }

    float[] curve(Bits in, int half) {
        if (in.read(1) == 0)
            return null;

        int range = RANGES[multiplier - 1], bits = ilog(range - 1);
        var y = new int[x.length];
        y[0] = in.read(bits);
        y[1] = in.read(bits);
        int offset = 2;
        for (int cls : partitionClass) {
            int sub = subclasses[cls], select = 0;
            if (sub > 0)
                select = books[masters[cls]].scalar(in);
            for (int j = 0; j < dimensions[cls]; j++) {
                int book = subbooks[cls][select & (1 << sub) - 1];
                select >>>= sub;
                y[offset + j] = book >= 0 ? books[book].scalar(in) : 0;
            }
            offset += dimensions[cls];
        }
        if (in.overrun)
            return null;

        var amplitude = new int[x.length];
        var used = new boolean[x.length];
        amplitude[0] = y[0];
        amplitude[1] = y[1];
        used[0] = used[1] = true;
        for (int i = 2; i < x.length; i++) {
            int lo = low[i], hi = high[i];
            int predicted = predict(x[lo], amplitude[lo], x[hi], amplitude[hi], x[i]);
            int value = y[i], highRoom = range - predicted, lowRoom = predicted;
            if (value == 0) {
                amplitude[i] = predicted;
                continue;
            }
            used[lo] = used[hi] = used[i] = true;
            if (value >= Math.min(highRoom, lowRoom) * 2)
                amplitude[i] = highRoom > lowRoom ? value - lowRoom + predicted : predicted - value + highRoom - 1;
            else
                amplitude[i] = (value & 1) != 0 ? predicted - (value + 1 >> 1) : predicted + (value >> 1);
        }

        var curve = new float[half];
        int lx = 0, ly = amplitude[order[0]] * multiplier, hx = 0, hy = 0;
        for (int i = 1; i < order.length; i++) {
            int j = order[i];
            if (!used[j])
                continue;
            hx = x[j];
            hy = amplitude[j] * multiplier;
            line(curve, lx, ly, hx, hy);
            lx = hx;
            ly = hy;
        }
        if (hx < half)
            line(curve, hx, hy, half, hy);
        return curve;
    }
}
