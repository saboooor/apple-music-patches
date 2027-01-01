package app.voidhack.extension.applemusic.automix;

import android.content.Context;

import app.voidhack.extension.applemusic.shared.VocalSeparation;
import ca.saboor.discs.audio.mix.StemMix;
import com.google.android.exoplayer2.audio.AudioProcessor;
import com.google.android.exoplayer2.audio.AudioProcessor.AudioFormat;
import org.junit.After;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class StemProcessingTest {
    static final class Source implements VocalSeparation {
        boolean manual, fail;
        int calls;
        @Override public boolean installed(Context context) { return true; }
        @Override public void prepare(Context context, Consumer<String> callback) { callback.accept(null); }
        @Override public boolean ready() { return true; }
        @Override public boolean manual() { return manual; }
        @Override public void execute(Runnable task) { task.run(); }
        @Override public void separate(float[] pcm, float[] voices) {
            calls++;
            if (fail) throw new IllegalStateException();
            for (int i = 0; i < pcm.length; i += 2)
                voices[i] = voices[i+1] = (pcm[i] + pcm[i+1]) * .5f;
        }
    }

    @After public void clear() {
        Settings.stemMode = StemMix.Mode.OFF;
        Settings.separation = null;
    }

    private static BlendProcessor create(int rate, int encoding) {
        BlendProcessor p = (BlendProcessor) BlendProcessor.append(new Object(), new AudioProcessor[0])[0];
        p.startForTest(new AudioFormat(rate, 2, encoding));
        return p;
    }

    @Test public void armedIntegerAndFloatPreserveAllFramesAcrossOddInputBoundaries() {
        Source model = new Source();
        Settings.separation = model;
        Settings.stemMode = StemMix.Mode.VOCALS_FIRST;
        for (int encoding : new int[]{2,4}) {
            for (int rate : new int[]{44100,48000,96000,192000}) {
                int frames = rate * 8 + 177, bytes = frames * (encoding == 2 ? 4 : 8);
                BlendProcessor p = create(rate,encoding);
                ByteBuffer source = ByteBuffer.allocate(bytes).order(ByteOrder.nativeOrder());
                for (int i = 0; i < frames; i++) {
                    if (encoding == 2) source.putShort((short) (i * 4099)).putShort((short) (i * -29));
                    else source.putFloat(i * 0.00000007f).putFloat(-i * .000000003f);
                }
                source.flip();
                ByteBuffer gold = source.asReadOnlyBuffer();
                ByteBuffer result = ByteBuffer.allocate(bytes);
                for (int offset = 0; offset < bytes; offset += 5231) {
                    source.limit(Math.min(offset + 5231,bytes));
                    ByteBuffer slice = source.slice().order(ByteOrder.BIG_ENDIAN);
                    p.queueInput(slice);
                    assertFalse(slice.hasRemaining());
                    assertEquals(ByteOrder.BIG_ENDIAN,slice.order());
                    source.position(source.limit());
                    result.put(p.getOutput());
                }
                assertEquals((frames - rate * 15 / 2) * (encoding == 2 ? 4 : 8),result.position());
                p.endForTest();
                for (int iteration = 0; !p.isEnded(); iteration++) {
                    assertTrue(iteration < 1024);
                    ByteBuffer queued = p.getOutput();
                    assertTrue(queued.hasRemaining());
                    result.put(queued);
                }
                result.flip();
                assertEquals(gold,result);
                p.onReset();
            }
        }
        assertEquals(0,model.calls);
    }

    @Test public void disabledMissingOrManualSkipsTheQueueAndSeekDiscardsIt() {
        Source model = new Source();
        Settings.stemMode = StemMix.Mode.VOCALS_FIRST;
        for (int pass = 0; pass < 3; pass++) {
            Settings.separation = pass == 0 ? null : model;
            model.manual = pass == 1;
            if (pass == 2) Settings.stemMode = StemMix.Mode.OFF;
            BlendProcessor p = create(44100,2);
            p.queueInput(ByteBuffer.allocate(888));
            assertEquals(888,p.getOutput().remaining());
        }
        Settings.stemMode = StemMix.Mode.BEAT_FIRST;
        BlendProcessor p = create(44100,2);
        p.queueInput(ByteBuffer.allocate(888));
        assertFalse(p.getOutput().hasRemaining());
        p.startForTest(new AudioFormat(44100,2,2));
        p.queueInput(ByteBuffer.allocate(116));
        p.endForTest();
        assertEquals(116,p.getOutput().remaining());
        assertTrue(p.isEnded());
        assertEquals(0,model.calls);
    }

    @Test public void exactPcmConversionHandlesFullScale() {
        assertEquals(32767,StereoBlend.pcm(1.3f));
        assertEquals(-32768,StereoBlend.pcm(-1.3f));
        for (int i = -32768; i <= 32767; i++) assertEquals(i,StereoBlend.pcm(i / 32768f));
    }
}
