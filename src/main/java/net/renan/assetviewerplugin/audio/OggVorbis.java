package net.renan.assetviewerplugin.audio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

public final class OggVorbis {

    private static final int[] RANGES = {256, 128, 86, 64};
    private static final float[] DB = new float[256];

    static {
        for (int i = 0; i < 256; i++)
            DB[i] = (float) Math.pow(1.0649863e-7, (255 - i) / 255d);
    }

    public final int channels, rate;

    private final List<byte[]> packets = new ArrayList<>();
    private final long length;
    private final int[] blocksize = new int[2];
    private final Mdct[] mdct = new Mdct[2];
    private final float[][] windows = new float[5][];
    private final Codebook[] books;
    private final Floor[] floors;
    private final Residue[] residues;
    private final Mapping[] mappings;
    private final Mode[] modes;
    private int next = 3;
    private float[][] tail;
    private long produced;

    public OggVorbis(byte[] file) throws IOException {
        length = demux(file);
        if (packets.size() < 4)
            throw new IOException("Not an Ogg Vorbis file");

        var id = header(0, 1);
        if (id.read(32) != 0)
            throw new IOException("Unsupported Vorbis version");
        channels = id.read(8);
        rate = id.read(32);
        id.read(32);
        id.read(32);
        id.read(32);
        blocksize[0] = 1 << id.read(4);
        blocksize[1] = 1 << id.read(4);
        if (channels == 0 || rate <= 0 || blocksize[0] < 64 || blocksize[0] > blocksize[1] || blocksize[1] > 8192)
            throw new IOException("Invalid Vorbis identification header");
        mdct[0] = new Mdct(blocksize[0]);
        mdct[1] = new Mdct(blocksize[1]);

        var setup = header(2, 5);
        books = new Codebook[setup.read(8) + 1];
        for (int i = 0; i < books.length; i++)
            books[i] = new Codebook(setup);
        for (int i = setup.read(6) + 1; i > 0; i--)
            if (setup.read(16) != 0)
                throw new IOException("Invalid Vorbis time domain transform");
        floors = new Floor[setup.read(6) + 1];
        for (int i = 0; i < floors.length; i++) {
            if (setup.read(16) != 1)
                throw new IOException("Unsupported Vorbis floor type");
            floors[i] = new Floor(setup);
        }
        residues = new Residue[setup.read(6) + 1];
        for (int i = 0; i < residues.length; i++)
            residues[i] = new Residue(setup);
        mappings = new Mapping[setup.read(6) + 1];
        for (int i = 0; i < mappings.length; i++) {
            if (setup.read(16) != 0)
                throw new IOException("Invalid Vorbis mapping type");
            mappings[i] = new Mapping(setup);
        }
        modes = new Mode[setup.read(6) + 1];
        for (int i = 0; i < modes.length; i++) {
            var mode = new Mode(setup.read(1), setup.read(16), setup.read(16), setup.read(8));
            if (mode.mapping >= mappings.length)
                throw new IOException("Invalid Vorbis mode");
            modes[i] = mode;
        }
    }

    private static float slope(int i, int width) {
        double s = Math.sin((i + 0.5) / width * Math.PI / 2);
        return (float) Math.sin(Math.PI / 2 * s * s);
    }

    private static int ilog(int value) {
        return 32 - Integer.numberOfLeadingZeros(value);
    }

    public long length() {
        return length;
    }

    public short[] next() throws IOException {
        while (next < packets.size() && (length < 0 || produced < length)) {
            var block = block(packets.get(next++));
            if (block == null)
                continue;

            int count = length < 0 ? block[0].length : (int) Math.min(block[0].length, length - produced);
            produced += count;
            var pcm = new short[count * channels];
            for (int i = 0; i < count; i++)
                for (int c = 0; c < channels; c++)
                    pcm[i * channels + c] = (short) Math.clamp(Math.round(block[c][i] * 32768f), -32768, 32767);
            return pcm;
        }
        return null;
    }

    private long demux(byte[] file) throws IOException {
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
        return last;
    }

    private Bits header(int index, int type) throws IOException {
        var data = packets.get(index);
        if (data.length < 7 || data[0] != type || !new String(data, 1, 6).equals("vorbis"))
            throw new IOException("Invalid Vorbis header " + index);
        var bits = new Bits(data);
        bits.read(24);
        bits.read(24);
        bits.read(8);
        return bits;
    }

    private float[][] block(byte[] packet) throws IOException {
        var in = new Bits(packet);
        if (in.read(1) != 0)
            return null;
        int index = in.read(ilog(modes.length - 1));
        if (index >= modes.length)
            throw new IOException("Invalid Vorbis mode");
        var mode = modes[index];
        int n = blocksize[mode.flag], half = n / 2;
        boolean previousLong = true, nextLong = true;
        if (mode.flag == 1) {
            previousLong = in.read(1) != 0;
            nextLong = in.read(1) != 0;
        }
        var map = mappings[mode.mapping];

        var curves = new float[channels][];
        var silent = new boolean[channels];
        for (int c = 0; c < channels; c++) {
            curves[c] = floors[map.floor[map.mux[c]]].curve(in, half);
            silent[c] = curves[c] == null;
        }
        for (int s = 0; s < map.magnitude.length; s++)
            if (!silent[map.magnitude[s]] || !silent[map.angle[s]])
                silent[map.magnitude[s]] = silent[map.angle[s]] = false;

        var spectrum = new float[channels][half];
        for (int s = 0; s < map.residue.length; s++) {
            int submap = s;
            var members = IntStream.range(0, channels).filter(c -> map.mux[c] == submap).toArray();
            var residue = residues[map.residue[s]];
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

        for (int s = map.magnitude.length - 1; s >= 0; s--) {
            var magnitude = spectrum[map.magnitude[s]];
            var angle = spectrum[map.angle[s]];
            for (int i = 0; i < half; i++) {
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

        var window = window(mode.flag, previousLong, nextLong);
        var current = new float[channels][n];
        for (int c = 0; c < channels; c++) {
            if (curves[c] == null)
                continue;
            for (int i = 0; i < half; i++)
                spectrum[c][i] *= curves[c][i];
            mdct[mode.flag].inverse(spectrum[c], current[c]);
            for (int i = 0; i < n; i++)
                current[c][i] *= window[i];
        }

        float[][] result = null;
        if (tail != null) {
            int size = tail[0].length, count = size / 4 + n / 4;
            result = new float[channels][count];
            for (int c = 0; c < channels; c++)
                for (int i = 0; i < count; i++) {
                    int old = size / 2 + i, now = n / 2 - count + i;
                    result[c][i] = (old < size ? tail[c][old] : 0) + (now >= 0 ? current[c][now] : 0);
                }
        }
        tail = current;
        return result;
    }

    private float[] window(int flag, boolean previousLong, boolean nextLong) {
        int key = flag == 0 ? 0 : 1 + (previousLong ? 1 : 0) + (nextLong ? 2 : 0);
        if (windows[key] == null) {
            int n = blocksize[flag], small = blocksize[0];
            boolean shortLeft = flag == 1 && !previousLong, shortRight = flag == 1 && !nextLong;
            int leftStart = shortLeft ? n / 4 - small / 4 : 0, leftEnd = shortLeft ? n / 4 + small / 4 : n / 2;
            int rightStart = shortRight ? 3 * n / 4 - small / 4 : n / 2;
            int rightEnd = shortRight ? 3 * n / 4 + small / 4 : n;
            var window = new float[n];
            for (int i = 0; i < n; i++)
                window[i] = i < leftStart ? 0 : i < leftEnd ? slope(i - leftStart, leftEnd - leftStart) :
                        i < rightStart ? 1 : i < rightEnd ? slope(rightEnd - 1 - i, rightEnd - rightStart) : 0;
            windows[key] = window;
        }
        return windows[key];
    }

    private record Mode(int flag, int window, int transform, int mapping) {
    }

    private static final class Codebook {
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

    private static final class Mdct {
        private final int n, m, h;
        private final float[] preCos, preSin, postCos, postSin, fftCos, fftSin, re, im, y;
        private final int[] reversed;

        Mdct(int n) {
            this.n = n;
            m = n / 2;
            h = m / 2;
            preCos = new float[h];
            preSin = new float[h];
            postCos = new float[h];
            postSin = new float[h];
            fftCos = new float[h / 2];
            fftSin = new float[h / 2];
            reversed = new int[h];
            re = new float[h];
            im = new float[h];
            y = new float[m];
            for (int k = 0; k < h; k++) {
                preCos[k] = (float) Math.cos(Math.PI * (4 * k + 1) / (4d * m));
                preSin[k] = (float) Math.sin(Math.PI * (4 * k + 1) / (4d * m));
                postCos[k] = (float) Math.cos(Math.PI * k / m);
                postSin[k] = (float) Math.sin(Math.PI * k / m);
                reversed[k] = Integer.reverse(k) >>> 32 - (ilog(h) - 1);
            }
            for (int k = 0; k < h / 2; k++) {
                fftCos[k] = (float) Math.cos(2 * Math.PI * k / h);
                fftSin[k] = (float) -Math.sin(2 * Math.PI * k / h);
            }
        }

        void inverse(float[] spectrum, float[] out) {
            for (int k = 0; k < h; k++) {
                float a = spectrum[2 * k], b = spectrum[m - 1 - 2 * k];
                re[reversed[k]] = a * preCos[k] + b * preSin[k];
                im[reversed[k]] = b * preCos[k] - a * preSin[k];
            }
            for (int size = 2; size <= h; size <<= 1) {
                int half = size / 2, stride = h / size;
                for (int start = 0; start < h; start += size)
                    for (int j = 0; j < half; j++) {
                        float wr = fftCos[j * stride], wi = fftSin[j * stride];
                        int a = start + j, b = a + half;
                        float tr = re[b] * wr - im[b] * wi, ti = re[b] * wi + im[b] * wr;
                        re[b] = re[a] - tr;
                        im[b] = im[a] - ti;
                        re[a] += tr;
                        im[a] += ti;
                    }
            }
            for (int k = 0; k < h; k++) {
                y[2 * k] = re[k] * postCos[k] + im[k] * postSin[k];
                y[m - 1 - 2 * k] = -(im[k] * postCos[k] - re[k] * postSin[k]);
            }
            for (int i = 0; i < n; i++) {
                int index = i + m / 2;
                out[i] = index < m ? y[index] : index < 2 * m ? -y[2 * m - 1 - index] : -y[index - 2 * m];
            }
        }
    }

    private static final class Bits {
        final byte[] data;
        long position;
        boolean overrun;

        Bits(byte[] data) {
            this.data = data;
        }

        int read(int count) {
            int value = 0;
            for (int i = 0; i < count; i++, position++) {
                int index = (int) (position >> 3);
                if (index >= data.length)
                    overrun = true;
                else
                    value |= (data[index] >> (position & 7) & 1) << i;
            }
            return value;
        }
    }

    private final class Mapping {
        final int[] magnitude, angle, mux = new int[channels], floor, residue;

        Mapping(Bits in) throws IOException {
            int submaps = in.read(1) != 0 ? in.read(4) + 1 : 1;
            int steps = in.read(1) != 0 ? in.read(8) + 1 : 0;
            magnitude = new int[steps];
            angle = new int[steps];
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
            floor = new int[submaps];
            residue = new int[submaps];
            for (int i = 0; i < submaps; i++) {
                in.read(8);
                floor[i] = in.read(8);
                residue[i] = in.read(8);
                if (floor[i] >= floors.length || residue[i] >= residues.length)
                    throw new IOException("Invalid Vorbis mapping");
            }
        }
    }

    private final class Floor {
        final int[] partitionClass, dimensions, subclasses, masters, x, order, low, high;
        final int[][] subbooks;
        final int multiplier;

        Floor(Bits in) throws IOException {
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

    private final class Residue {
        final int type, begin, end, partition, classes, classbook;
        final int[][] books;

        Residue(Bits in) throws IOException {
            type = in.read(16);
            if (type > 2)
                throw new IOException("Invalid Vorbis residue type");
            begin = in.read(24);
            end = in.read(24);
            partition = in.read(24) + 1;
            classes = in.read(6) + 1;
            classbook = in.read(8);
            if (classbook >= OggVorbis.this.books.length)
                throw new IOException("Invalid Vorbis residue");
            var cascade = new int[classes];
            for (int i = 0; i < classes; i++) {
                int low = in.read(3);
                cascade[i] = (in.read(1) != 0 ? in.read(5) << 3 : 0) | low;
            }
            books = new int[classes][8];
            for (int i = 0; i < classes; i++)
                for (int j = 0; j < 8; j++) {
                    books[i][j] = (cascade[i] & 1 << j) != 0 ? in.read(8) : -1;
                    if (books[i][j] >= OggVorbis.this.books.length
                            || books[i][j] >= 0 && OggVorbis.this.books[books[i][j]].table == null)
                        throw new IOException("Invalid Vorbis residue");
                }
        }

        void decode(Bits in, float[][] vectors, boolean[] skip) {
            int size = vectors[0].length, from = Math.min(begin, size), to = Math.min(end, size);
            int count = (to - from) / partition;
            var classbook = OggVorbis.this.books[this.classbook];
            int perWord = classbook.dimensions;
            var assigned = new int[vectors.length][count + perWord];
            for (int pass = 0; pass < 8; pass++)
                for (int p = 0; p < count; ) {
                    if (pass == 0)
                        for (int j = 0; j < vectors.length; j++)
                            if (!skip[j]) {
                                int word = classbook.scalar(in);
                                for (int i = perWord - 1; i >= 0; i--) {
                                    assigned[j][p + i] = word % classes;
                                    word /= classes;
                                }
                            }
                    for (int i = 0; i < perWord && p < count; i++, p++)
                        for (int j = 0; j < vectors.length; j++) {
                            int book = skip[j] ? -1 : books[assigned[j][p]][pass];
                            if (book >= 0)
                                add(in, OggVorbis.this.books[book], vectors[j], from + p * partition);
                        }
                    if (in.overrun)
                        return;
                }
        }

        private void add(Bits in, Codebook book, float[] out, int offset) {
            int dim = book.dimensions;
            if (type == 0) {
                int stride = partition / dim;
                for (int i = 0; i < stride; i++) {
                    int entry = book.scalar(in) * dim;
                    for (int j = 0; j < dim; j++)
                        out[offset + i + j * stride] += book.table[entry + j];
                }
            } else
                for (int i = 0; i < partition; i += dim) {
                    int entry = book.scalar(in) * dim;
                    for (int j = 0; j < dim; j++)
                        out[offset + i + j] += book.table[entry + j];
                }
        }
    }
}
