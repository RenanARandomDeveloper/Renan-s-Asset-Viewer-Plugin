package net.renan.assetviewerplugin.audio.vorbis;

import static net.renan.assetviewerplugin.audio.vorbis.Bits.ilog;

final class Mdct {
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
