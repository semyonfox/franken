#!/usr/bin/env bash
# system-wide cpu profile of one scenario on the emulator, run on the boat next to it
#   trace.sh NAME [cold_url|load|scroll]
# writes ~/traces/NAME.txt (cpu by process and thread and library, plus top symbols) and NAME.html (flame graph)
set -uo pipefail
name="$1"; what="${2:-cold_url}"
# OFFCPU=1 also samples time threads spend blocked, so waits on io, locks and ipc show with their stacks
ev="-e cpu-clock"; [ "${OFFCPU:-0}" = 1 ] && ev="-e cpu-clock --trace-offcpu"
A=$HOME/sdk/platform-tools/adb
SP=$HOME/simpleperf
PKG=ie.semyon.franken
mkdir -p ~/traces
$A root >/dev/null; sleep 1
$A push $SP/bin/android/x86_64/simpleperf /data/local/tmp/ >/dev/null
$A shell chmod +x /data/local/tmp/simpleperf
cd /tmp/franken-bench-pages && (python3 -m http.server 8765 --bind 127.0.0.1 >/dev/null 2>&1 &)
$A reverse tcp:8765 tcp:8765 >/dev/null
sleep 1
case "$what" in
  cold_url)
    $A shell am force-stop $PKG; sleep 1
    $A shell "/data/local/tmp/simpleperf record -a -g $ev -f 2000 --duration 6 -o /data/local/tmp/perf.data" &
    sleep 1
    $A shell am start -n $PKG/.MainActivity -a android.intent.action.VIEW -d "http://127.0.0.1:8765/bait.html?trace=$RANDOM" >/dev/null
    wait ;;
  load)
    $A shell "/data/local/tmp/simpleperf record -a -g $ev -f 2000 --duration 5 -o /data/local/tmp/perf.data" &
    sleep 1
    $A shell "am broadcast -a $PKG.BENCH --es cmd open --es arg 'http://127.0.0.1:8765/heavy.html?trace=$RANDOM'" >/dev/null
    wait ;;
  scroll)
    $A shell "/data/local/tmp/simpleperf record -a -g $ev -f 2000 --duration 6 -o /data/local/tmp/perf.data" &
    sleep 0.5
    for i in 1 2 3 4 5 6 7 8; do $A shell input swipe 540 1800 540 600 250; sleep 0.3; done
    wait ;;
esac
pkill -f "[h]ttp.server 8765"
$A pull /data/local/tmp/perf.data ~/traces/$name.data >/dev/null
cd $SP
{
  echo "== cpu by process"
  ./bin/linux/x86_64/simpleperf report -i ~/traces/$name.data --sort comm --percent-limit 1 2>/dev/null | head -40
  echo "== franken by process, thread"; ./bin/linux/x86_64/simpleperf report -i ~/traces/$name.data --sort pid,tid,comm --percent-limit 0.5 2>/dev/null | grep -v "^#" | head -50
  echo "== by library"; ./bin/linux/x86_64/simpleperf report -i ~/traces/$name.data --sort dso --percent-limit 0.5 2>/dev/null | head -40
  echo "== top symbols"; ./bin/linux/x86_64/simpleperf report -i ~/traces/$name.data --sort comm,dso,symbol --percent-limit 0.4 2>/dev/null | head -80
} > ~/traces/$name.txt
python3 report_html.py -i ~/traces/$name.data -o ~/traces/$name.html --no_browser >/dev/null 2>&1 || true
echo TRACE_DONE
