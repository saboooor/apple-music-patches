package app.voidhack.extension.applemusic.automix;

import app.voidhack.extension.applemusic.shared.VocalSeparation;
import ca.saboor.discs.audio.mix.StemMix;
import ca.saboor.discs.audio.mix.StemStream;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Converts native PCM into the shared stereo queue and returns native float frames for tempo processing. */
final class StemPcm {
    private final StemStream stream;
    private final boolean floating;
    private final ByteBuffer partial;
    private ByteBuffer buffer = ByteBuffer.allocateDirect(0);
    private boolean finished;

    StemPcm(int rate, int encoding, VocalSeparation provider) {
        stream = new StemStream(rate, provider, provider::separate);
        floating = encoding == StereoBlend.PCM_FLOAT;
        partial = ByteBuffer.allocate(floating ? 8 : 4).order(ByteOrder.nativeOrder());
    }

    private void reserve(int frames) {
        int bytes = frames * 8;
        if (buffer.capacity() < bytes)
            buffer = ByteBuffer.allocateDirect(Math.max(8192, bytes)).order(ByteOrder.nativeOrder());
        buffer.clear();
    }

    ByteBuffer offer(ByteBuffer input, StemMix.Deck deck) {
        stream.prepare(deck);
        int frameBytes = partial.capacity();
        reserve((input.remaining() + partial.position()) / frameBytes);
        ByteOrder order = input.order();
        input.order(ByteOrder.nativeOrder());
        if (partial.position() != 0) {
            while (partial.hasRemaining() && input.hasRemaining()) partial.put(input.get());
            if (!partial.hasRemaining()) {
                partial.flip();
                frame(partial);
                partial.clear();
            }
        }
        while (input.remaining() >= frameBytes) frame(input);
        while (input.hasRemaining()) partial.put(input.get());
        input.order(order);
        buffer.flip();
        return buffer;
    }

    private void frame(ByteBuffer input) {
        float left = floating ? input.getFloat() : input.getShort() / 32768f;
        float right = floating ? input.getFloat() : input.getShort() / 32768f;
        if (stream.push(left, right)) buffer.putFloat(stream.left()).putFloat(stream.right());
    }

    boolean pending() { return stream.remaining() != 0; }
    boolean failed() { return stream.failed(); }
    double amount() { return stream.amount(); }
    void cancel() { stream.cancel(); }

    ByteBuffer drain(StemMix.Deck deck) {
        stream.prepare(deck);
        if (!finished) {
            stream.finish();
            finished = true;
        }
        int count = Math.min(2048, stream.remaining());
        reserve(count);
        while (count-- > 0 && stream.drain()) buffer.putFloat(stream.left()).putFloat(stream.right());
        buffer.flip();
        return buffer;
    }
}
