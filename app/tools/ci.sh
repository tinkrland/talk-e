#!/bin/bash
# provisions a clean linux box and builds the app, native library included.
# written for a throwaway vm: nothing here assumes state from a previous run.
set -e

export DEBIAN_FRONTEND=noninteractive
export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
export ANDROID_SDK_ROOT=$ANDROID_HOME

sudo apt-get update -qq
sudo apt-get install -y -qq openjdk-17-jdk-headless unzip git curl

if [ ! -x "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" ]; then
    mkdir -p "$ANDROID_HOME/cmdline-tools"
    curl -sSL -o /tmp/cmdtools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
    unzip -q -o /tmp/cmdtools.zip -d /tmp/cmdtools
    mv /tmp/cmdtools/cmdline-tools "$ANDROID_HOME/cmdline-tools/latest"
fi

SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
yes | "$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses > /dev/null 2>&1 || true
"$SDKMANAGER" --sdk_root="$ANDROID_HOME" \
    "platforms;android-35" "build-tools;35.0.0" \
    "ndk;27.2.12479018" "cmake;3.31.0"

cd "$(dirname "$0")/.."
git submodule update --init --recursive
echo "sdk.dir=$ANDROID_HOME" > local.properties
chmod +x gradlew
./gradlew :app:assembleDebug
