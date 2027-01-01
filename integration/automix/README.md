# Android smoke test

Use an isolated emulator with the patched Apple Music client, English display language and default AutoMix preferences. The test uses synthetic PCM and two analysis objects at 120 and 128 BPM. This pair selects a 48-beat, 24-second overlap and a four-beat outgoing loop at ten seconds. The controller checks the bass and sweep on both decks before and after the handoff. It needs no songs or music account. It runs separately from the patch.

- **Audio** checks five repeats, a gradual fade and a return to live audio in the app’s 16-bit and floating-point stereo chains. Two ExoPlayer codec renderers then exercise their own default sinks. The test checks the tempo, outgoing loop, frame counts, disabled switch and return to normal speed. An offset on a test media period supplies the clock position. A 440 Hz tone at two levels goes through Apple’s own 16-bit output buffers at normal, slower and faster speeds. The test checks the level, pitch and original byte order.
- **Lossless** checks the real sink’s packed 24-bit, 32-bit and direct float input paths with a quiet stereo tone. It checks pitch, sub-16-bit detail, duration, the clock, a partial write at the end of the stream and a fresh clock after seeking. Apple’s `SVAudioRendererV2` selects the sink format from a simulated decoder bit depth for transitions between 16, 24 and 32 bits.
- **Settings** opens the AutoMix dialog from the shared patch settings and exercises the native Audio action directly, since it can be hidden while signed out. It checks Japanese resources, the patch list, license assets, saving and cancelling changes, and a live Verbose mode preview with the planned cues. Switching off Filter sweep removes it from the preview while keeping Bass swap and the beat loop setting. It restores preferences and writes a screenshot to the app’s external cache.
- **Playback** exercises the host’s feature preparation and fade controller with a controlled queue, clocks and renderer outputs. It simulates the completed analysis job, advances by 20 ms per step and checks gains, phase, tempo and reset. It checks the status on repeat-one exclusion, preparation, readiness, mix progress and reset. A second pass runs the fade controller with two Apple renderers at 48 and 96 kHz and checks the floating-point tempo label in the live preview.

Build the unsigned test APK with JDK 21, Android platform 35, build tools 36.0.0 and the zip command. The example assumes the test client is already installed. Replace the emulator serial and keystore path with your test values. Sign the client and test APK with the same disposable test key.

```sh
cd integration/automix
./build-probe.sh
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign \
  --ks /path/to/test.keystore --out build/probe.apk build/probe-unsigned.apk
adb -s emulator-5554 install -r build/probe.apk
adb -s emulator-5554 shell am instrument -w ca.saboor.test.automix/.Probe
```

A successful run prints 177 `PASS` lines and `FINISHED`. The test does not exercise catalog requests, license acquisition, real streaming, hardware output latency or listening quality. For the standard build and local unit tests, see the [project instructions](../../README.md#development).
