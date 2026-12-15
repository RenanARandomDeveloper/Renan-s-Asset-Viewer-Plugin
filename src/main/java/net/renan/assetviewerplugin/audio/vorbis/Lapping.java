package net.renan.assetviewerplugin.audio.vorbis;

final class Lapping {

    private final int channels;
    private final int[] blocksize;
    private final Mdct[] mdct;
    private final float[][] windows = new float[5][];
    private float[][] tail;

    Lapping(int[] blocksize, int channels) {
        this.blocksize = blocksize;
        this.channels = channels;
        mdct = new Mdct[]{new Mdct(blocksize[0]), new Mdct(blocksize[1])};
    }

    private static float slope(int i, int width) {
        double s = Math.sin((i + 0.5) / width * Math.PI / 2);
        return (float) Math.sin(Math.PI / 2 * s * s);
    }

    float[][] add(int flag, boolean previousLong, boolean nextLong, float[][] spectrum) {
        int n = blocksize[flag];
        var window = window(flag, previousLong, nextLong);
        var current = new float[channels][n];
        for (int c = 0; c < channels; c++) {
            if (spectrum[c] == null)
                continue;
            mdct[flag].inverse(spectrum[c], current[c]);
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
}
