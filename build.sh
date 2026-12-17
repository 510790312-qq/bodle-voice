#!/usr/bin/env bash
# Build the debug APK (installable by sideloading).
# Toolchain lives in ~/workspace/android-toolchain (JDK 17, Gradle 8.9, SDK 34).
# Java networking is blocked in this environment, so dependencies are
# prefetched with curl into a local Maven repo (fetch_deps.py) and Gradle
# resolves from file:// via an init script. The build also runs in-process
# (--no-daemon, no org.gradle.jvmargs) because the daemon socket is blocked.
set -euo pipefail
TC="$HOME/workspace/android-toolchain"
export JAVA_HOME="$TC/jdk-17.0.21.1+2"
export ANDROID_HOME="$TC/sdk"
export GRADLE_USER_HOME="$TC/gradle-home"
export GRADLE_OPTS="-Xmx1536m -Dfile.encoding=UTF-8"
cd "$(dirname "$0")"
echo "sdk.dir=$ANDROID_HOME" > local.properties
"$TC/gradle-8.9/bin/gradle" --no-daemon \
  -I "$TC/local-maven.init.gradle" assembleDebug "$@"
APK="app/build/outputs/apk/debug/app-debug.apk"
ls -lh "$APK"
