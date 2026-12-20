package net.renan.assetviewerplugin.audio;

final class Stretcher {

    private final Pcm sound;
    private final Controls controls;
    private final int channels, hop, size, reach;
    private final float[] window, grain, block, tail, ref, source, mono;
    private short[] samples = new short[0];
    private int length, used;
    private boolean done, fresh = true, ended;
    private double cursor, follow;

    Stretcher(Pcm sound, Controls controls) {
        this.sound = sound;
        this.controls = controls;
        channels = sound.channels;
        hop = Math.max(2, sound.rate / 50);
        size = 2 * hop;
        reach = sound.rate / 100;
        int span = 2 * reach + 2 * size + 4;
        window = new float[size];
        for (int i = 0; i < size; i++)
            window[i] = (float) (.5 - .5 * Math.cos(2 * Math.PI * i / size));
        grain = new float[size * channels];
        block = new float[hop * channels];
        tail = new float[hop * channels];
        ref = new float[hop];
        source = new float[span * channels];
        mono = new float[span];
        used = hop;
    }

    void seek(int frame) {
        cursor = frame;
        used = hop;
        fresh = true;
        ended = false;
    }

    double position() {
        return cursor;
    }

    boolean ended() {
        return ended;
    }

    int read(float[] out, int frames) {
        double step = controls.speed / 100d;
        int count = 0;
        while (count < frames) {
            if (cursor >= length && !wrap())
                break;
            if (used == hop && !refill())
                break;
            System.arraycopy(block, used++ * channels, out, count++ * channels, channels);
            cursor += step;
        }
        return count;
    }

    private boolean wrap() {
        if (!done)
            snapshot();
        if (cursor < length)
            return true;
        if (!done)
            return false;
        if (!controls.loop || length == 0) {
            ended = true;
            return false;
        }
        cursor %= length;
        return true;
    }

    private void snapshot() {
        done = sound.complete();
        length = sound.frames();
        samples = sound.samples();
    }

    private boolean refill() {
        snapshot();
        double pitch = Math.clamp(controls.pitch / 100d, .5, 2), speed = Math.clamp(controls.speed / 100d, .5, 2);
        boolean straight = !fresh && Math.abs(speed - pitch) < .001;
        double centre = straight ? follow : cursor;
        int base = (int) Math.floor(centre), low = base - reach, count = 2 * reach + (int) Math.ceil(size * pitch) + 3;
        if (!done && low + count > length)
            return false;
        load(low, count, done && controls.loop);
        if (straight)
            cursor = follow;
        double at = fresh || straight ? reach + centre - base : align(pitch, count);

        for (int n = 0; n < size; n++) {
            double x = at + n * pitch;
            int i = (int) x;
            float f = (float) (x - i);
            for (int c = 0; c < channels; c++) {
                float a = source[i * channels + c];
                grain[n * channels + c] = a + (source[(i + 1) * channels + c] - a) * f;
            }
        }
        for (int n = 0; n < hop; n++) {
            float sum = 0;
            for (int c = 0; c < channels; c++) {
                int k = n * channels + c;
                block[k] = fresh ? grain[k] : tail[k] + grain[k] * window[n];
                float late = grain[k + hop * channels];
                tail[k] = late * window[hop + n];
                sum += late;
            }
            ref[n] = sum;
        }
        fresh = false;
        used = 0;
        follow = low + at + hop * pitch;
        return true;
    }

    private void load(int low, int count, boolean wrap) {
        for (int i = 0; i < count; i++) {
            int frame = wrap ? Math.floorMod(low + i, length) : low + i;
            boolean inside = frame >= 0 && frame < length;
            for (int c = 0; c < channels; c++)
                source[i * channels + c] = inside ? samples[frame * channels + c] : 0;
        }
    }

    private int align(double pitch, int count) {
        for (int i = 0; i < count; i++) {
            float sum = 0;
            for (int c = 0; c < channels; c++)
                sum += source[i * channels + c];
            mono[i] = sum;
        }
        int best = reach;
        double top = similarity(best, 4, pitch);
        for (int d = 0; d <= 2 * reach; d += 4) {
            double score = similarity(d, 4, pitch);
            if (score > top) {
                top = score;
                best = d;
            }
        }
        int from = Math.max(0, best - 3), to = Math.min(2 * reach, best + 3);
        top = similarity(best, 1, pitch);
        for (int d = from; d <= to; d++) {
            double score = similarity(d, 1, pitch);
            if (score > top) {
                top = score;
                best = d;
            }
        }
        return best;
    }

    private double similarity(int offset, int stride, double pitch) {
        double dot = 0, energy = 1e-9;
        for (int n = 0; n < hop; n += stride) {
            double x = offset + n * pitch;
            int i = (int) x;
            float v = mono[i] + (mono[i + 1] - mono[i]) * (float) (x - i);
            dot += ref[n] * v;
            energy += v * v;
        }
        return dot / Math.sqrt(energy);
    }
}
