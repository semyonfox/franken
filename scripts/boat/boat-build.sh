#!/usr/bin/env bash
# syncs the android project to the build boat, builds the bench apk there and copies it back
#   boat-build.sh OUT.apk [variant=Bench] [abi=x86_64]
set -euo pipefail
B=${BOAT:?set BOAT to the build boat id}
out="$1"; variant="${2:-Bench}"; abi="${3:-x86_64}"
src="${SRC:-$(cd "$(dirname "$0")/../../android" && pwd)}"
tar czf /tmp/claude-1000/fbsrc.tgz -C "$src" --exclude=build --exclude=.gradle --exclude=local.properties --exclude=tools/bench/results .
boat scp /tmp/claude-1000/fbsrc.tgz $B:/home/user/fbsrc.tgz > /dev/null
v=$(echo "$variant" | tr 'A-Z' 'a-z')
# the old apk goes first, so a failed build can't hand back the previous one. the daemons stop afterwards, the
# emulator shares the boat's 16 GB and android's system server died once with them left running
boat exec $B --timeout 900 -- bash -lc "rm -rf ~/fb/app/src ~/fb/blocker ~/fb/app/build/outputs/apk && mkdir -p ~/fb && tar xzf ~/fbsrc.tgz -C ~/fb && cd ~/fb && echo sdk.dir=/home/user/Android/Sdk > local.properties && export JAVA_HOME=~/Android/jdk && ./gradlew :app:assemble$variant -Pabi=$abi -q > ~/build.log 2>&1; grep -E '^e:|FAILURE|What went wrong' -A3 ~/build.log | head -40 > ~/build.err; ./gradlew --stop -q; pkill -f '[K]otlinCompileDaemon'; true" > /dev/null || echo "boat exec failed"
boat scp $B:/home/user/build.err /tmp/claude-1000/fbbuild.err > /dev/null
cat /tmp/claude-1000/fbbuild.err
boat scp $B:/home/user/fb/app/build/outputs/apk/$v/app-$v.apk "$out" > /dev/null || { echo "build failed, no apk"; exit 1; }
ls -la "$out"
