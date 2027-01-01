package app.voidhack.extension.applemusic.automix;

/**
 * Maps AudioTrack playout time back to decoded media time. The float chain bypasses
 * the player's normal speed processor. Its buffered output can lead the speakers
 * by hundreds of milliseconds, so the latest requested speed is not a clock.
 * Owned by the sink's playback thread.
 */
final class TempoClock {
    // More than a complete 16 s overlap at one timestamp every 24 ms.
    private static final int CAPACITY = 1024;
    private long[] times, offsets;
    private int size;
    private long originUs, inputFrames, outputFrames;

    /** The sink starts a new media-time checkpoint at this absolute playout position. */
    void checkpoint(long positionUs) {
        if (positionUs == 0) size = 0;
        else if (size != 0) {
            // A gapless format switch can be queued while the old track is still playing.
            // Keep the old correction right up to the boundary, even if the
            // last stretched window ended exactly at this checkpoint.
            long before = positionUs - 1;
            long offset = mediaTime(before) - before;
            while (size > 0 && times[size - 1] >= positionUs) size--;
            point(before, offset);
            point(positionUs, 0);
        }
        originUs = positionUs;
        inputFrames = outputFrames = 0;
    }

    void advance(int input, int output, int rate) {
        if (input != output) {
            if (times == null) {
                times = new long[CAPACITY];
                offsets = new long[CAPACITY];
            }
            point(originUs + outputFrames * 1_000_000L / rate, (inputFrames - outputFrames) * 1_000_000L / rate);
        }
        inputFrames += input;
        outputFrames += output;
        if (input != output) {
            point(originUs + outputFrames * 1_000_000L / rate, (inputFrames - outputFrames) * 1_000_000L / rate);
        }
    }

    private void point(long timeUs, long offsetUs) {
        if (size != 0 && times[size - 1] == timeUs) size--;
        if (size == CAPACITY) {
            size /= 2;
            System.arraycopy(times, size, times, 0, size);
            System.arraycopy(offsets, size, offsets, 0, size);
        }
        times[size] = timeUs;
        offsets[size++] = offsetUs;
    }

    long mediaTime(long playoutUs) {
        if (size == 0 || playoutUs < times[0]) return playoutUs;
        if (playoutUs >= times[size - 1]) return playoutUs + offsets[size - 1];
        int a = 0, b = size - 1;
        while (b - a > 1) {
            int mid = (a + b) >>> 1;
            if (times[mid] <= playoutUs) a = mid;
            else b = mid;
        }
        return playoutUs + offsets[a] + (offsets[b] - offsets[a]) * (playoutUs - times[a]) / (times[b] - times[a]);
    }
}
