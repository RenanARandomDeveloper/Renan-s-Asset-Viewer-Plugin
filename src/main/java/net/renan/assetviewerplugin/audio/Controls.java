package net.renan.assetviewerplugin.audio;

public final class Controls {

    public volatile int volume = 50;
    public volatile int speed = 100;
    public volatile int pitch = 100;
    public volatile boolean muted, loop, linked;

    float gain() {
        float level = volume / 100f;
        return muted ? 0 : level * level;
    }
}
