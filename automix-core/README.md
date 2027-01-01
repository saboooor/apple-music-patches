# Shared AutoMix engine

Both the Apple Music patch and [vc-addon-discs](https://github.com/saboooor/media-vc-addon) use this Java 8 library. It has no runtime dependencies. The two players supply their own analysis, clocks, time stretchers and audio buffers.

- `MixRules` scores transitions, matches tempos including half and double time, and shapes the gain, tempo and bass curves.
- `CentreBand` softens competing sounds in the centre of a stereo mix.
- `BeatLoop` picks a short phrase from the outgoing song. It repeats one beat for an 8 or 12 beat mix, or two beats for a 16 beat mix. Each phrase plays twice more at the bass handover. Low confidence, competing vocals, silence or a late start suppress the loop.

## Integrating a player

Create one cue per transition with `BeatLoop.plan`. Pass elapsed outgoing media time to a `BeatLoop.Gate` on the playback thread. Give its cue to a separate `BeatLoop` on the outgoing audio thread after time stretching and before EQ. Use `process` for planar audio or `select` once per block followed by `sample` for interleaved audio. Calling `discard` on seek drops the captured samples. Clear the cue at the end of the mix.

The loop substitutes samples in place. The player continues advancing normally, including the queue and any video. Five-millisecond crossfades smooth each repeat and the return to live audio.

## Building and testing

From the repository root, use a JDK 21 installation and the checked-in Gradle wrapper. This standalone build needs no Android SDK, app or GitHub Packages credentials.

```sh
./gradlew -p automix-core test jar
```

The Android extension uses this project directly. The voice plugin pins a release of this repository in its Gradle version catalog. For simultaneous development, run the following in the plugin checkout.

```sh
./gradlew -PautoMixCoreDir=/path/to/apple-music-patches/automix-core test assemble
```

Keep the [MIT notice](LICENSE) with distributions of this library.
