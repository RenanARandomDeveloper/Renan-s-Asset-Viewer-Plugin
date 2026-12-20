package net.renan.assetviewerplugin.audio;

import net.renan.assetviewerplugin.audio.vorbis.OggVorbis;
import net.renan.assetviewerplugin.util.Log;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.BooleanSupplier;

final class Pcm {

    final int channels, rate;

    private final OggVorbis source;
    private volatile short[] samples;
    private volatile int frames;
    private volatile boolean complete;
    private volatile String error;

    Pcm(OggVorbis source) {
        this.source = source;
        channels = source.channels;
        rate = source.rate;
        samples = new short[Math.clamp(source.length(), 4096, 1 << 20) * channels];
    }

    void decode(BooleanSupplier cancelled) {
        try {
            int size = 0;
            for (short[] block; !cancelled.getAsBoolean() && (block = source.next()) != null; ) {
                if (size + block.length > samples.length)
                    samples = Arrays.copyOf(samples, Math.max(size + block.length, samples.length * 2));
                System.arraycopy(block, 0, samples, size, block.length);
                size += block.length;
                frames = size / channels;
            }
        } catch (Exception e) {
            Log.warn("Could not decode sound", e);
            error = Objects.requireNonNullElse(e.getMessage(), e.toString());
        } finally {
            complete = true;
        }
    }

    short[] samples() {
        return samples;
    }

    int frames() {
        return frames;
    }

    boolean complete() {
        return complete;
    }

    String error() {
        return error;
    }

    int length() {
        return !complete && source.length() > 0 ? (int) Math.min(source.length(), Integer.MAX_VALUE) : frames;
    }

    float[] peaks(int slices) {
        int length = Math.max(1, length()), decoded = frames;
        var data = samples;
        var peaks = new float[slices];
        for (int s = 0; s < slices; s++) {
            int from = (int) ((long) s * length / slices);
            int to = Math.min(decoded, Math.max(from + 1, (int) ((s + 1L) * length / slices)));
            int peak = 0;
            for (int i = from * channels; i < to * channels; i++)
                peak = Math.max(peak, Math.abs(data[i]));
            peaks[s] = peak / 32768f;
        }
        return peaks;
    }
}
