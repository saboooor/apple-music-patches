package app.voidhack.extension.applemusic.automix;

import com.google.android.exoplayer2.Renderer;
import com.google.android.exoplayer2.audio.AudioProcessor;
import com.google.android.exoplayer2.audio.BaseAudioProcessor;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.WeakHashMap;

/** Added after the host's normal processor chain, separately for integer and float PCM. */
public final class BlendProcessor extends BaseAudioProcessor {
    private static final WeakHashMap<Object, Bus> BUSES = new WeakHashMap<>();

    static final class Bus {
        volatile StereoBlend.Shape shape = StereoBlend.Shape.FLAT;
        volatile int encoding;

        void clear() { shape = StereoBlend.Shape.FLAT; }
    }

    private final Bus bus;
    private StereoBlend dsp;
    private boolean active;

    private BlendProcessor(Bus bus) { this.bus = bus; }

    public static synchronized AudioProcessor[] append(Object sink, AudioProcessor[] original) {
        Bus bus = BUSES.get(sink);
        if (bus == null) {
            bus = new Bus();
            BUSES.put(sink, bus);
        }
        AudioProcessor[] result = Arrays.copyOf(original, original.length + 1, AudioProcessor[].class);
        result[original.length] = new BlendProcessor(bus);
        return result;
    }

    static synchronized Bus forRenderer(Renderer renderer) {
        for (Class<?> owner = renderer.getClass(); owner != null; owner = owner.getSuperclass()) {
            try {
                Field field = owner.getDeclaredField("audioSink");
                field.setAccessible(true);
                return BUSES.get(field.get(renderer));
            } catch (NoSuchFieldException ignored) {
                // Codec renderers inherit their sink.
            } catch (IllegalAccessException | RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    @Override public AudioFormat onConfigure(AudioFormat format) {
        boolean supported = (format.encoding == StereoBlend.PCM_16 || format.encoding == StereoBlend.PCM_FLOAT)
                && format.channelCount == 2 && format.sampleRate >= 8000;
        return supported ? format : AudioFormat.NOT_SET;
    }

    @Override public void onFlush() {
        // ExoPlayer also flushes on tempo changes. Preserve filter history while blending
        // at the same sample rate to avoid reintroducing bass on every parameter update.
        if (bus.shape == StereoBlend.Shape.FLAT || inputAudioFormat == null ||
                dsp != null && dsp.rate != inputAudioFormat.sampleRate) {
            active = false;
            dsp = null;
        }
        if (inputAudioFormat != null && inputAudioFormat != AudioFormat.NOT_SET) {
            bus.encoding = inputAudioFormat.encoding;
        }
    }

    @Override public void onReset() {
        // The same sink owns both chains. A format switch must not inherit the previous cue.
        bus.clear();
        bus.encoding = 0;
        dsp = null;
        active = false;
    }

    @Override public void queueInput(ByteBuffer input) {
        int bytes = input.remaining();
        if (bytes == 0) return;
        ByteBuffer output = replaceOutputBuffer(bytes);
        StereoBlend.Shape shape = bus.shape;
        if (shape == StereoBlend.Shape.FLAT) {
            if (active) dsp.reset();
            active = false;
            output.put(input);
        } else {
            if (dsp == null) dsp = new StereoBlend(inputAudioFormat.sampleRate);
            active = true;
            dsp.process(input, output, inputAudioFormat.encoding, shape);
        }
        output.flip();
    }
}
