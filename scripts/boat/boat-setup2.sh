#!/usr/bin/env bash
set -uo pipefail
export ANDROID_HOME=$HOME/sdk
SM=$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager
(yes || true) | $SM --licenses >/dev/null 2>&1
$SM "platform-tools" "emulator" "system-images;android-36;google_apis;x86_64" >/dev/null
echo no | $ANDROID_HOME/cmdline-tools/latest/bin/avdmanager create avd -n franken -k "system-images;android-36;google_apis;x86_64" -d pixel_7 --force
sudo usermod -aG kvm "$USER" || true
sudo chmod 666 /dev/kvm || true
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq python3 jq >/dev/null 2>&1 || true
nohup $ANDROID_HOME/emulator/emulator -avd franken -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -cores 6 -memory 6144 -accel on > ~/emu.log 2>&1 &
A=$ANDROID_HOME/platform-tools/adb
for i in $(seq 1 120); do [ "$($A shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 5; done
echo BOOT=$($A shell getprop sys.boot_completed)
echo SETUP_DONE
