#!/usr/bin/env bash
# prints every metric of two run.sh results side by side, worst regressions first
set -euo pipefail
usage() {
  printf 'Usage: %s [--threshold PCT] [--fail-on-regression] BASE.json NEW.json\n' "$0" >&2
  exit 2
}
threshold=5
fail=0
while (( $# > 2 )); do
  case "$1" in
    --threshold) threshold="$2"; shift 2 ;;
    --fail-on-regression) fail=1; shift ;;
    *) usage ;;
  esac
done
(( $# == 2 )) || usage
base="$1"
new="$2"

# warn and switch to best-of-raw (min for costs, max for rates) when either host was loaded
loaded=0
for label_file in "base:$base" "new:$new"; do
  label="${label_file%%:*}"
  file="${label_file#*:}"
  msg="$(jq -r --arg l "$label" '
    (.host // {}) as $h | ($h.cores // .meta.cpus // 0) as $c |
    if $c > 0 and (($h.load1_start // 0) > $c or ($h.load1_end // 0) > $c) then
      "warning: \($l) host was loaded (load1 \($h.load1_start)/\($h.load1_end) > \($c) cores)"
    else empty end' "$file")"
  if [[ -n "$msg" ]]; then
    printf '%s\n' "$msg" >&2
    loaded=1
  fi
done
if (( loaded )); then
  printf 'warning: comparing best-of-raw (min cost / max rate) due to host load\n' >&2
fi

out="$(jq -rn --slurpfile a "$base" --slurpfile b "$new" --argjson thresh "$threshold" --argjson loaded "$loaded" '
  # rates and counts of work done are better higher, everything else is a cost
  def higher: test("^n$|_processes$|live_sessions$");
  def pick($doc; $s; $m):
    if $loaded == 1 and ($doc.raw[$s] | type) == "array" and ($doc.raw[$s] | length) > 0 then
      ([$doc.raw[$s][][$m] | select(. != null)] | if length == 0 then null elif ($m | higher) then max else min end)
    else $doc.scenarios[$s][$m] end;
  [$a[0].scenarios | to_entries[] | .key as $s | .value | to_entries[] | .key as $m
   | {s: $s, m: $m, a: pick($a[0]; $s; $m), b: pick($b[0]; $s; $m)}
   | select(.a != null and .b != null)
   | .d = (if .a == 0 then 0 else (.b - .a) / .a * 100 end)
   | .better = (if (.m | higher) then .d else -.d end)]
  | sort_by(.better)
  | (["scenario", "metric", "base", "new", "change"] | @tsv),
    (.[] | [.s, .m, (.a * 100 | round / 100), (.b * 100 | round / 100),
      ((.d * 10 | round / 10 | tostring) + "%" + (if .better > $thresh then " better" elif .better < -$thresh then " worse" else "" end))] | @tsv)')"

printf '%s\n' "$out" | column -t -s $'\t'
if (( fail )) && grep -q ' worse$' <<< "$out"; then
  exit 1
fi
