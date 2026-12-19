#!/usr/bin/env bash
set -uo pipefail
sudo apt-get update -qq
sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-21-jdk-headless unzip rsync >/dev/null
export ANDROID_HOME=$HOME/sdk
mkdir -p $ANDROID_HOME/cmdline-tools; cd /tmp
curl -sSfL -o clt.zip https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
unzip -q -o clt.zip -d $ANDROID_HOME/cmdline-tools; mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest
(yes || true) | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses >/dev/null 2>&1
echo SETUP_DONE
