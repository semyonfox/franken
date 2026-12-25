#!/usr/bin/env bash
# puts an android 16 emulator on a boat.dev sandbox and boots it. safe to run again when a step failed
set -euo pipefail
export ANDROID_HOME=$HOME/sdk
image="system-images;android-36;google_apis;x86_64"
tools=$ANDROID_HOME/cmdline-tools/latest/bin
adb=$ANDROID_HOME/platform-tools/adb

sudo apt-get update -qq
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-17-jdk-headless unzip python3 jq \
  libpulse0 libgl1 libnss3 libxcomposite1 libxcursor1 libxdamage1 libxi6 libxtst6 libasound2t64 > /dev/null

if [ ! -x "$tools/sdkmanager" ]; then
  zip=$(mktemp --suffix=.zip)
  curl -sSfL -o "$zip" https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  unzip -q -o "$zip" -d "$ANDROID_HOME/cmdline-tools"
  mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  rm "$zip"
fi

# yes dies of a closed pipe once every licence is accepted, which pipefail would take for a failure
(yes || true) | "$tools/sdkmanager" --licenses > /dev/null 2>&1
"$tools/sdkmanager" platform-tools emulator "$image" > /dev/null
[ -e ~/.android/avd/franken.ini ] || echo no | "$tools/avdmanager" create avd -n franken -k "$image" -d pixel_7

sudo usermod -aG kvm "$USER"
sudo chmod 666 /dev/kvm
if [ "$("$adb" get-state 2> /dev/null || true)" != device ]; then
  nohup "$ANDROID_HOME/emulator/emulator" -avd franken -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu guest -cores 6 -memory 6144 -accel on > ~/emu.log 2>&1 &
fi
for _ in $(seq 1 120); do
  [ "$("$adb" shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] && { echo "emulator ready"; exit 0; }
  sleep 5
done
echo "the emulator didn't boot, see ~/emu.log" >&2
exit 1
