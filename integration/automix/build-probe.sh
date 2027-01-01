#!/usr/bin/env bash
# This is a separate instrumentation APK. It is never bundled with AutoMix.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
api="$ANDROID_HOME/platforms/android-35/android.jar"
tools="$ANDROID_HOME/build-tools/36.0.0"
mkdir -p build/classes
javac --release 8 -Xlint:-options -classpath "$api" -d build/classes Probe.java
"$tools/d8" --min-api 30 --lib "$api" --output build build/classes/ca/saboor/test/automix/*.class
"$tools/aapt2" link --manifest AndroidManifest.xml -I "$api" -o build/probe-unsigned.apk
(cd build && zip -q probe-unsigned.apk classes.dex)
printf '%s\n' "Created integration/automix/build/probe-unsigned.apk"
