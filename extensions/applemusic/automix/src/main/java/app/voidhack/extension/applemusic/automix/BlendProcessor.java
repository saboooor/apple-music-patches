package app.voidhack.extension.applemusic.automix;

import com.google.android.exoplayer2.Renderer;
import com.google.android.exoplayer2.audio.AudioProcessor;
import com.google.android.exoplayer2.audio.BaseAudioProcessor;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.WeakHashMap;

/** Added after the host's normal processor chain, separately for integer and float PCM. */
public final class BlendProcessor extends BaseAudioProcessor {
    private static final WeakHashMap<Object, Bus> BUSES = new WeakHashMap<>();

    static final class Bus {
        volatile StereoBlend.Shape shape = StereoBlend.Shape.FLAT;
        final TempoClock clock = new TempoClock();
        volatile int encoding; // Zero until configured, negative for an unsupported layout.
        volatile float speed = 1;

        void clear() {
            speed = 1;
            shape = StereoBlend.Shape.FLAT;
        }
    }

    private final Bus bus;
    private StereoBlend dsp;
    private FloatTempo tempo;
    private boolean stereo;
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

    /** Read the native PCM bytes without changing the decoder's view or moving its position. */
    public static ShortBuffer pcm16View(ByteBuffer input) {
        if (input.order() != ByteOrder.nativeOrder()) input = input.duplicate().order(ByteOrder.nativeOrder());
        return input.asShortBuffer();
    }

    // This player normally skips all processors for decoded float input. Only our
    // pass-through-capable processor accepts it without converting it to 16-bit.
    public static AudioProcessor[] directFloat(AudioProcessor[] chain, int encoding, int channels) {
        if (encoding == StereoBlend.PCM_FLOAT && channels == 2) {
            for (AudioProcessor processor : chain) {
                if (processor instanceof BlendProcessor) return new AudioProcessor[] {processor};
            }
        }
        return null;
    }

    public static synchronized void checkpoint(Object sink, long positionUs) {
        Bus bus = BUSES.get(sink);
        if (bus != null) bus.clock.checkpoint(positionUs);
    }

    public static synchronized long mediaTime(Object sink, long playoutUs) {
        Bus bus = BUSES.get(sink);
        return bus == null ? playoutUs : bus.clock.mediaTime(playoutUs);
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
        // DefaultAudioSink takes its output format from the last processor, including
        // for unsupported channel layouts. Preserve those bytes and the format.
        return format;
    }

    @Override public void onFlush() {
        // ExoPlayer also flushes on tempo changes. Preserve filter history while blending
        // at the same sample rate to avoid reintroducing bass on every parameter update.
        if (bus.shape == StereoBlend.Shape.FLAT || inputAudioFormat == null ||
                dsp != null && dsp.rate != inputAudioFormat.sampleRate) {
            active = false;
            dsp = null;
        }
        tempo = null;
        stereo = inputAudioFormat != null && inputAudioFormat.channelCount == 2
                && inputAudioFormat.sampleRate >= 8000 && inputAudioFormat.sampleRate <= 192000
                && (inputAudioFormat.encoding == StereoBlend.PCM_16 || inputAudioFormat.encoding == StereoBlend.PCM_FLOAT);
        bus.encoding = stereo ? inputAudioFormat.encoding : -1;
    }

    @Override public void onReset() {
        // The same sink owns both chains. A format switch must not inherit the previous cue.
        bus.clear();
        bus.encoding = 0;
        bus.clock.checkpoint(0);
        tempo = null;
        stereo = false;
        dsp = null;
        active = false;
    }

    @Override public void queueInput(ByteBuffer input) {
        int bytes = input.remaining();
        if (bytes == 0) return;
        if (!stereo) {
            replaceOutputBuffer(bytes).put(input).flip();
            return;
        }
        StereoBlend.Shape shape = bus.shape;
        ByteBuffer tail = null;
        if (inputAudioFormat.encoding == StereoBlend.PCM_FLOAT) {
            int rate = inputAudioFormat.sampleRate;
            float speed = bus.speed;
            if (shape != StereoBlend.Shape.FLAT && speed != 1 && (bytes & 7) == 0) {
                if (tempo == null) tempo = new FloatTempo(rate, bus.clock);
                input = tempo.process(input, speed);
                if (!input.hasRemaining()) return;
            } else {
                if (tempo != null) {
                    tail = tempo.finish();
                    tempo = null;
                }
                bus.clock.advance(bytes / 8, bytes / 8, rate);
            }
        }
        writeOutput(tail, input, shape);
    }

    @Override public boolean isEnded() {
        return tempo == null && super.isEnded();
    }

    @Override public ByteBuffer getOutput() {
        // The sink can signal end before AudioTrack finishes a partial write of our
        // previous buffer. Only reuse that buffer when the sink asks for the next one.
        if (tempo != null && super.isEnded()) {
            ByteBuffer tail = tempo.finish();
            tempo = null;
            if (tail.hasRemaining()) writeOutput(null, tail, bus.shape);
        }
        return super.getOutput();
    }

    private void writeOutput(ByteBuffer tail, ByteBuffer input, StereoBlend.Shape shape) {
        ByteBuffer output = replaceOutputBuffer(input.remaining() + (tail == null ? 0 : tail.remaining()));
        if (tail != null) render(tail, output, shape);
        render(input, output, shape);
        output.flip();
    }

    private void render(ByteBuffer input, ByteBuffer output, StereoBlend.Shape shape) {
        if (shape == StereoBlend.Shape.FLAT) {
            if (active) dsp.reset();
            active = false;
            output.put(input);
        } else {
            if (dsp == null) dsp = new StereoBlend(inputAudioFormat.sampleRate);
            active = true;
            dsp.process(input, output, inputAudioFormat.encoding, shape);
        }
    }
}
