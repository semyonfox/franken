#!/usr/bin/env bash
set -euo pipefail
sudo apt-get update -qq
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-17-jdk-headless unzip libpulse0 libgl1 libnss3 libxcomposite1 libxcursor1 libxdamage1 libxi6 libxtst6 libasound2t64 >/dev/null
export ANDROID_HOME=$HOME/sdk
mkdir -p $ANDROID_HOME/cmdline-tools
cd /tmp
curl -sSfL -o clt.zip https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
unzip -q -o clt.zip -d $ANDROID_HOME/cmdline-tools
rm -rf $ANDROID_HOME/cmdline-tools/latest
mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest
SM=$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager
yes | $SM --licenses >/dev/null
$SM "platform-tools" "emulator" "system-images;android-36;google_apis;x86_64" >/dev/null
echo no | $ANDROID_HOME/cmdline-tools/latest/bin/avdmanager create avd -n franken -k "system-images;android-36;google_apis;x86_64" -d pixel_7 --force
sudo usermod -aG kvm "$USER" || true

sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq python3 jq >/dev/null || true
nohup sg kvm -c "$ANDROID_HOME/emulator/emulator -avd franken -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -cores 6 -memory 6144 -accel on" > ~/emu.log 2>&1 &
A=$ANDROID_HOME/platform-tools/adb
for i in $(seq 1 120); do [ "$($A shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 5; done
echo BOOT=$($A shell getprop sys.boot_completed)
echo SETUP_DONE
