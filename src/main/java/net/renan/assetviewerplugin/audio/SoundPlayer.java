package net.renan.assetviewerplugin.audio;

import net.renan.assetviewerplugin.audio.vorbis.OggVorbis;
import net.renan.assetviewerplugin.util.Log;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

public final class SoundPlayer implements AutoCloseable {

    private final Controls controls;
    private final AtomicInteger seek = new AtomicInteger(-1);
    private volatile Pcm pcm;
    private volatile boolean paused, closed;
    private volatile double position;
    private volatile String error;

    public SoundPlayer(Path file, Controls controls) {
        this.controls = controls;
        Thread.ofPlatform().daemon().name("viewer-sound").start(() -> run(file));
    }

    private static int queued(SourceDataLine line, int frameSize) {
        return (line.getBufferSize() - line.available()) / frameSize;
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
            pcm = sound;
            Thread.ofPlatform().daemon().name("viewer-decoder").start(() -> sound.decode(() -> closed));
            var format = new AudioFormat(sound.rate, 16, sound.channels, true, false);
            try (var line = AudioSystem.getSourceDataLine(format)) {
                line.open(format, sound.rate / 10 * format.getFrameSize());
                play(sound, line);
            }
        } catch (Exception | LinkageError e) {
            Log.warn("Could not play {}", file, e);
            error = Objects.requireNonNullElse(e.getMessage(), e.toString());
        }
    }

    private void play(Pcm sound, SourceDataLine line) throws InterruptedException {
        int channels = sound.channels, frameSize = line.getFormat().getFrameSize(), lead = sound.rate / 20;
        var stretcher = new Stretcher(sound, controls);
        var chunk = new float[lead * channels];
        var buffer = new byte[lead * frameSize];
        var out = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN);
        float ramp = 200f / sound.rate, level = 0;
        while (!closed) {
            int target = seek.getAndSet(-1);
            if (target >= 0) {
                line.flush();
                stretcher.seek(target);
                level = 0;
            }
            if (paused)
                line.stop();
            else {
                line.start();
                int room = Math.min(lead - queued(line, frameSize), line.available() / frameSize);
                int frames = room > 0 ? stretcher.read(chunk, room) : 0;
                float gain = controls.gain();
                out.clear();
                for (int i = 0; i < frames * channels; ) {
                    level += Math.clamp(gain - level, -ramp, ramp);
                    for (int c = 0; c < channels; c++, i++)
                        out.putShort((short) Math.clamp(Math.round(chunk[i] * level), -32768, 32767));
                }
                line.write(buffer, 0, frames * frameSize);
                if (stretcher.ended()) {
                    line.drain();
                    paused = true;
                    stretcher.seek(0);
                    level = 0;
                }
            }
            double heard = stretcher.position() - queued(line, frameSize) * controls.speed / 100d;
            position = heard >= 0 ? heard : controls.loop ? Math.max(0, heard + sound.length()) : 0;
            Thread.sleep(5);
        }
    }

    public record Status(boolean playing, double position, double length, double decoded, int rate, int channels,
                         String error) {
    }
}
