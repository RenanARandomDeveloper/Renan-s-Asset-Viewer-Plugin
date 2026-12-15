package net.renan.assetviewerplugin.audio;

import module java.base;
import module java.desktop;
import net.renan.assetviewerplugin.audio.vorbis.OggVorbis;
import net.renan.assetviewerplugin.util.Log;

public final class SoundPlayer implements AutoCloseable {

    private final Controls controls;
    private final AtomicInteger seek = new AtomicInteger(-1);
    private volatile Pcm pcm;
    private volatile boolean paused, closed;
    private volatile double position;
    private volatile String error;
    private double cursor;

    public SoundPlayer(Path file, Controls controls) {
        this.controls = controls;
        Thread.ofPlatform().daemon().name("viewer-sound").start(() -> run(file));
    }

    public void toggle() {
        paused = !paused;
    }

    public void stop() {
        paused = true;
        seek(0);
    }

    public void seek(double fraction) {
        var sound = pcm;
        if (sound != null)
            seek.set((int) (Math.clamp(fraction, 0, 1) * sound.length()));
    }

    public Status status() {
        var sound = pcm;
        if (sound == null)
            return new Status(!paused && error == null, 0, 0, 0, 0, 0, error);
        int length = sound.length();
        double decoded = sound.complete() ? 1 : sound.frames() / (double) Math.max(1, length);
        return new Status(!paused && error == null, position / sound.rate, length / (double) sound.rate, decoded, sound.rate,
                sound.channels, error != null ? error : sound.error());
    }

    public float[] peaks(int slices) {
        var sound = pcm;
        return sound == null ? new float[0] : sound.peaks(slices);
    }

    @Override
    public void close() {
        closed = true;
    }

    private void run(Path file) {
        try {
            var sound = new Pcm(new OggVorbis(Files.readAllBytes(file)));
            var format = new AudioFormat(sound.rate, 16, sound.channels, true, false);
            try (var line = AudioSystem.getSourceDataLine(format)) {
                line.open(format, sound.rate / 10 * format.getFrameSize());
                pcm = sound;
                Thread.ofPlatform().daemon().name("viewer-decoder").start(() -> sound.decode(() -> closed));
                play(sound, line);
            }
        } catch (Exception | LinkageError e) {
            Log.warn("Could not play {}", file, e);
            error = Objects.requireNonNullElse(e.getMessage(), e.toString());
        }
    }

    private void play(Pcm sound, SourceDataLine line) throws InterruptedException {
        int frameSize = line.getFormat().getFrameSize();
        var buffer = new byte[line.getBufferSize() / frameSize * frameSize];
        while (!closed) {
            int target = seek.getAndSet(-1);
            if (target >= 0) {
                line.flush();
                cursor = target;
            }
            if (paused)
                line.stop();
            else {
                line.start();
                int room = Math.min(line.available(), buffer.length) / frameSize;
                boolean complete = sound.complete();
                int decoded = sound.frames();
                line.write(buffer, 0, render(sound, decoded, complete, buffer, room) * frameSize);
                if (complete && cursor >= decoded) {
                    if (controls.loop)
                        cursor = 0;
                    else {
                        line.drain();
                        paused = true;
                        cursor = 0;
                    }
                }
            }
            double queued = (line.getBufferSize() - line.available()) / frameSize * (controls.pitch / 100d);
            double heard = cursor - queued;
            position = heard >= 0 ? heard : controls.loop ? Math.max(0, heard + sound.length()) : 0;
            Thread.sleep(5);
        }
    }

    private int render(Pcm sound, int decoded, boolean complete, byte[] buffer, int room) {
        var samples = sound.samples();
        int channels = sound.channels, count = 0;
        float gain = controls.gain();
        double step = controls.pitch / 100d;
        var out = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN);
        for (; count < room; count++, cursor += step) {
            int i = (int) cursor;
            if (i >= decoded || i + 1 == decoded && !complete)
                break;
            int j = Math.min(i + 1, decoded - 1);
            float t = (float) (cursor - i);
            for (int c = 0; c < channels; c++) {
                int a = samples[i * channels + c], b = samples[j * channels + c];
                out.putShort((short) Math.round((a + (b - a) * t) * gain));
            }
        }
        return count;
    }

    public record Status(boolean playing, double position, double length, double decoded, int rate, int channels,
                         String error) {
    }
}
