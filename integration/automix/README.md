# Android smoke test

The test uses synthetic inputs. This optional test is separate from the patch. It uses an isolated Android emulator with a fresh copy of the patched client and default AutoMix settings. Use English as the emulator display language. Use a disposable test signing key for the client and the instrumentation APK. No music account or songs are needed.

The test constructs two Apple Music analysis objects with synthetic beats at 120 and 128 BPM. It uses the real settings action, ExoPlayer PCM chains, feature preparation and fade controller. The queue, timing and renderer output are controlled fixtures. The harness supplies the pair, simulates a completed analysis job, steps the clock every 20 ms, and checks the gains, phase, tempo and reset. It opens the AutoMix dialog from the shared patch settings and directly exercises the native Audio action, which can be hidden while signed out. It checks the Japanese resources, applied patch list and license asset. It tests two repeats and the return to live audio in both 16-bit and floating-point stereo. It checks saving and cancelling the loop preference, restores the original switches and writes a screenshot of the dialog to the app’s external cache.

Build the unsigned test APK with JDK 21, Android platform 35, build tools 36.0.0 and the zip command. The example assumes the test client is already installed. Replace the emulator serial and keystore path with your test values. Both APKs must be signed by the same key.

```sh
cd integration/automix
./build-probe.sh
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign \
  --ks /path/to/test.keystore --out build/probe.apk build/probe-unsigned.apk
adb -s emulator-5554 install -r build/probe.apk
adb -s emulator-5554 shell am instrument -w ca.saboor.test.automix/.Probe
```

A successful run prints 48 `PASS` lines and `FINISHED`. The test does not exercise catalog requests, license acquisition, real streaming, hardware output latency or listening quality. For the standard build and local unit tests, see the [project instructions](../../README.md#development).
