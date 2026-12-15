package net.renan.assetviewerplugin.audio.vorbis;

final class Bits {

    private final byte[] data;
    boolean overrun;
    private long position;

    Bits(byte[] data) {
        this.data = data;
    }

    static int ilog(int value) {
        return 32 - Integer.numberOfLeadingZeros(value);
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
