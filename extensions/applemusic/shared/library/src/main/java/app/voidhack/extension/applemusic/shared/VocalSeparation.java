package app.voidhack.extension.applemusic.shared;

import android.content.Context;

import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Optional interface between independently selectable audio extensions. */
public interface VocalSeparation extends Executor {
    boolean installed(Context context);
    void prepare(Context context, Consumer<String> completion);
    boolean ready();
    boolean manual();

    /** Called only on this provider's worker with one stereo 44.1 kHz MDX window. */
    void separate(float[] pcm, float[] vocals) throws Exception;

    static VocalSeparation find() {
        try {
            return (VocalSeparation) MusicReflection.create("app.voidhack.extension.applemusic.sing.SingStemProvider");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }
}
