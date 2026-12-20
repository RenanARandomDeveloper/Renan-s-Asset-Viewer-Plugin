package net.renan.assetviewerplugin.audio.vorbis;

import java.io.IOException;

public final class OggVorbis {

    public final int channels, rate;

    private final Ogg ogg;
    private final PacketDecoder decoder;
    private int next = 3;
    private long produced;

    public OggVorbis(byte[] file) throws IOException {
        ogg = Ogg.read(file);
        if (ogg.packets().size() < 4)
            throw new IOException("Not an Ogg Vorbis file");
        var setup = Setup.read(ogg.packets());
        channels = setup.channels();
        rate = setup.rate();
        decoder = new PacketDecoder(setup);
    }

    public long length() {
        return ogg.length();
    }

    public short[] next() throws IOException {
        long length = ogg.length();
        while (next < ogg.packets().size() && (length < 0 || produced < length)) {
            var block = decoder.decode(ogg.packets().get(next++));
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
}
