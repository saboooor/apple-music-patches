package app.voidhack.extension.applemusic.sing;

import android.content.Context;

import app.voidhack.extension.applemusic.shared.VocalSeparation;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** AutoMix and the lyrics slider share one model, backend selection and serial worker. */
public final class SingStemProvider implements VocalSeparation {
    private final AtomicInteger queued = new AtomicInteger();

    @Override public boolean installed(Context context) { return SingPlayback.hasInstalledModel(context); }
    @Override public void prepare(Context context, Consumer<String> completion) {
        SingPlayback.prepare(context, completion);
    }
    @Override public boolean ready() { return SingPlayback.isReady(); }
    @Override public boolean manual() { return SingPlayback.mix() != 0; }
    @Override public void execute(Runnable command) {
        // One request per deck. Rapid skips must never queue unbounded PCM histories.
        if (queued.incrementAndGet() > 2) {
            queued.decrementAndGet();
            throw new RejectedExecutionException("Both stem slots are occupied");
        }
        try {
            SingPlayback.executeStemTask(() -> {
                try { command.run(); } finally { queued.decrementAndGet(); }
            });
        } catch (RuntimeException | Error failure) {
            queued.decrementAndGet();
            throw failure;
        }
    }
    @Override public void separate(float[] pcm, float[] vocals) throws Exception {
        SingPlayback.separateStem(pcm, vocals);
    }
}
