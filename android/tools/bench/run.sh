#!/usr/bin/env bash
# runs the franken bench on the boat sandbox that hosts the emulator and copies the json back
#   tools/bench/run.sh BOAT_ID APK TAG [bench.py args...]
# results land in tools/bench/results/TAG.json, compare two with tools/bench/compare.sh
set -euo pipefail
boat_id="$1"; apk="$2"; tag="$3"; shift 3
here="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$here/results"
boat scp "$apk" "$boat_id:/home/user/$tag.apk" > /dev/null
boat scp "$here/bench.py" "$boat_id:/home/user/bench.py" > /dev/null
boat exec "$boat_id" --timeout 3600 -- bash -lc \
  "export ADB=\$HOME/sdk/platform-tools/adb; python3 ~/bench.py --apk ~/$tag.apk --tag $tag $* > ~/$tag.json 2> ~/$tag.log; echo exit=\$?" | tail -1
boat scp "$boat_id:/home/user/$tag.json" "$here/results/$tag.json" > /dev/null
boat scp "$boat_id:/home/user/$tag.log" "$here/results/$tag.log" > /dev/null
echo "$here/results/$tag.json"
