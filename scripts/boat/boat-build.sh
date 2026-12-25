#!/usr/bin/env bash
# syncs the android project to the build boat, builds an apk there and copies it back
#   BOAT=<id> boat-build.sh OUT.apk [variant=Bench] [abi=x86_64]
set -euo pipefail
boat_id=${BOAT:?set BOAT to the build boat id}
out=${1:?usage: boat-build.sh OUT.apk [variant] [abi]}
variant=${2:-Bench}
abi=${3:-x86_64}
src=${SRC:-$(cd "$(dirname "$0")/../../android" && pwd)}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

tar czf "$tmp/src.tgz" -C "$src" --exclude=build --exclude=.gradle --exclude=local.properties --exclude=tools/bench/results .
boat scp "$tmp/src.tgz" "$boat_id:/home/user/fbsrc.tgz" > /dev/null
# the old apk goes first, so a failed build can't hand back the previous one. the daemons stop afterwards, the
# emulator shares the boat's 16 GB and android's system server died once with them left running
boat exec "$boat_id" --timeout 900 -- bash -lc "rm -rf ~/fb/app/src ~/fb/blocker ~/fb/app/build/outputs/apk && mkdir -p ~/fb && tar xzf ~/fbsrc.tgz -C ~/fb && cd ~/fb && echo sdk.dir=/home/user/Android/Sdk > local.properties && export JAVA_HOME=~/Android/jdk && ./gradlew :app:assemble$variant -Pabi=$abi -q > ~/build.log 2>&1; grep -E '^(e|w):|FAILURE|What went wrong' -A3 ~/build.log | head -80 > ~/build.err; ./gradlew --stop -q; pkill -f '[K]otlinCompileDaemon'; true" > /dev/null || echo "boat exec failed"
boat scp "$boat_id:/home/user/build.err" "$tmp/build.err" > /dev/null
cat "$tmp/build.err"
name=${variant,,}
boat scp "$boat_id:/home/user/fb/app/build/outputs/apk/$name/app-$name.apk" "$out" > /dev/null || { echo "build failed, no apk"; exit 1; }
ls -la "$out"
