#!/usr/bin/env bash
# runs the franken bench on the boat sandbox that hosts the emulator and copies the json back
#   tools/bench/run.sh BOAT_ID APK TAG [bench.py args...]
# results land in tools/bench/results/TAG.json, compare two with tools/bench/compare.sh
# exits with bench.py's own status, or 1 when it finished but a scenario in the json has an error
set -euo pipefail
boat_id="$1"; apk="$2"; tag="$3"; shift 3
# the tag becomes part of paths on the boat
[[ "$tag" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "TAG can only have letters, digits, dots, dashes and underscores" >&2; exit 2; }
here="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$here/results"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
# new names every time, so an earlier run with the same tag can't be copied back as this one
remote="/home/user/$tag-$(date +%s)-$$"
# the arguments travel as a file, so the boat's shell never parses them
printf '%s\0' --apk "/home/user/$tag.apk" "--tag=$tag" "$@" > "$work/args"
boat scp "$apk" "$boat_id:/home/user/$tag.apk" > /dev/null
boat scp "$here/bench.py" "$boat_id:/home/user/bench.py" > /dev/null
boat scp "$work/args" "$boat_id:$remote.args" > /dev/null
sent=0
boat exec "$boat_id" --timeout 3600 -- bash -lc \
  "export ADB=\$HOME/sdk/platform-tools/adb; mapfile -d '' args < $remote.args; python3 ~/bench.py \"\${args[@]}\" > $remote.json 2> $remote.log; echo \$? > $remote.exit" > /dev/null || sent=$?
# bench.py's status comes from this file, it's only there once the bench has ended
if ! boat scp "$boat_id:$remote.exit" "$work/exit" > /dev/null; then
  echo "no result: the bench didn't finish or the boat can't be reached (boat exec returned $sent). nothing was copied, look for $remote.log on the boat" >&2
  exit $(( sent ? sent : 1 ))
fi
status="$(< "$work/exit")"
[[ "$status" =~ ^[0-9]+$ ]] || { echo "no result: the bench left no exit status in $remote.exit" >&2; exit 1; }
boat scp "$boat_id:$remote.json" "$work/json" > /dev/null
boat scp "$boat_id:$remote.log" "$work/log" > /dev/null
mv "$work/json" "$here/results/$tag.json"
mv "$work/log" "$here/results/$tag.log"
echo "exit=$status"
echo "$here/results/$tag.json"
if (( status )); then
  echo "bench.py failed with $status, see the json and $here/results/$tag.log" >&2
  exit "$status"
fi
# bench.py carries on past a broken scenario and still exits 0
if ! failed="$(jq -er '[.scenarios | to_entries[] | select(.value.error) | .key] | join(", ")' "$here/results/$tag.json")"; then
  echo "the bench wrote no usable json, see $here/results/$tag.log" >&2
  exit 1
elif [[ -n "$failed" ]]; then
  echo "failed scenarios: $failed, see $here/results/$tag.log" >&2
  exit 1
fi
