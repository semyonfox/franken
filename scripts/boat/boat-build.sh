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
boat exec $B --timeout 900 -- bash -lc "rm -rf ~/fb/app/src ~/fb/blocker && mkdir -p ~/fb && tar xzf ~/fbsrc.tgz -C ~/fb && cd ~/fb && echo sdk.dir=/home/user/Android/Sdk > local.properties && export JAVA_HOME=~/Android/jdk && ./gradlew :app:assemble$variant -Pabi=$abi -q > ~/build.log 2>&1; echo exit=\$?; grep -E '^e:|FAILURE|What went wrong' -A3 ~/build.log | head -40" | grep -o '"stdout":"[^"]*' | tail -1 | cut -c11- || true
boat scp $B:/home/user/fb/app/build/outputs/apk/$v/app-$v.apk "$out" > /dev/null
ls -la "$out"
