#!/usr/bin/env python3
"""what franken costs while nobody is looking: cpu, bytes per host, wakeups and wake locks, with the app in front and
then in the background. needs a bench build, a rooted emulator and tshark on the machine next to it.

an emulator can't measure battery, so none of this says anything about charge.

    battery.py --apk franken.apk --tag base --minutes 10 --only fresh,page,live
"""
import argparse
import base64
import hashlib
import json
import os
import re
import socketserver
import subprocess
import tempfile
import threading
import time

import bench
from bench import PKG, adb, cmd, home, log, sh

PORT = int(os.environ.get("BATTERY_PORT", 8766))  # with its own port and ADB, a second emulator can run next to the first
TMP = tempfile.mkdtemp(prefix="franken-battery-")
HOST = f"http://10.0.2.2:{PORT}"  # the emulator's name for this machine, so these bytes cross its network too
PAGES = f"{TMP}/pages"
DOWNLOAD = 67_000_000
UPLOAD_SIZE = 20_000_000
MARK = "0x5f0000/0xff0000"
SAMPLES = "/data/local/tmp/franken-samples"
PCAP = "/data/local/tmp/franken.pcap"

# cpu ticks, priority and freezer state of every franken process, a line each, every two seconds and where a phase starts.
# a line with only the time comes first, so a round that found no process shows too
SAMPLER = f"""#!/system/bin/sh
round() {{
  read up rest < /proc/uptime
  out="$up"
  for p in $(pgrep -f '^{PKG}'); do
    read -r stat < /proc/$p/stat 2>/dev/null || continue
    set -- ${{stat##*) }}
    cg=$(grep '^0::' /proc/$p/cgroup 2>/dev/null)
    fr=$(cat /sys/fs/cgroup${{cg#0::}}/cgroup.freeze 2>/dev/null)
    out="$out
$up $p $((${{12}}+${{13}})) $(cat /proc/$p/oom_score_adj 2>/dev/null) ${{fr:-?}} $(tr '\\0' ' ' < /proc/$p/cmdline 2>/dev/null | cut -d' ' -f1)"
  done
  echo "$out" >> {SAMPLES}
}}
if [ "$1" = once ]; then round; else while :; do round; sleep 2; done; fi
"""

LIVE = f"""{bench.HEAD}<title>Live</title><style>@keyframes s{{to{{transform:rotate(360deg)}}}}
.spin{{width:80px;height:80px;background:#1f8a5b;animation:s 1s linear infinite}}</style><div class=spin></div><p id=n></p>
<canvas id=c width=300 height=150></canvas><script>
var id=location.search,n=0;setInterval(function(){{document.getElementById('n').textContent=++n}},16);
var c=document.getElementById('c').getContext('2d');(function f(t){{c.fillStyle='hsl('+(t/10%360)+',60%,50%)';c.fillRect(0,0,300,150);requestAnimationFrame(f)}})(0);
setInterval(function(){{fetch('/poll'+id,{{cache:'no-store'}})}},2000);
(function open(){{var w=new WebSocket('ws://'+location.host+'/ws'+id);w.onmessage=function(m){{w.send(m.data)}};w.onclose=function(){{setTimeout(open,1000)}}}})();
</script>"""

# ?muted plays by itself the way banner videos do. otherwise a tap anywhere starts the sound, and the next one pauses it.
# the page keeps itself busy with every frame, most with a video on them do
VIDEO = f"""{bench.HEAD}<title>Video</title><video id=v src=clip.webm loop playsinline width=300></video><script>
var v=document.getElementById('v');v.onplay=v.onpause=function(e){{fetch('/said?'+e.type)}};if(location.search=='?muted'){{v.muted=true;v.play()}}
document.onclick=function(){{v.paused?v.play():v.pause();if(location.search=='?full')v.requestFullscreen()}};
if(location.search=='?reporting')setInterval(function(){{navigator.mediaSession.setPositionState({{duration:60,position:v.currentTime,playbackRate:1}})}},250);
</script><p id=n></p><script>var n=0;(function f(){{var e=performance.now()+4;while(performance.now()<e);document.getElementById('n').textContent=++n;requestAnimationFrame(f)}})()
</script><div style="height:60vh;background:#1f8a5b"></div>"""

# a tap asks for the thing named in the address and holds on to it
DEVICE = f"""{bench.HEAD}<title>Device</title><div style="height:80vh;background:#1f8a5b"></div><script>
document.onclick=function(){{var w=location.search.slice(1);
if(w=='location')navigator.geolocation.watchPosition(function(){{}},function(){{}},{{enableHighAccuracy:true}});
else navigator.mediaDevices.getUserMedia({{video:w=='camera',audio:w=='microphone'}}).then(function(s){{window.s=s}})}};
</script>"""

# a tap starts something that isn't a plain video: a synthesised sound, the far end of a call, or a busy worker.
# in muted_call the microphone is on and muted, and nobody speaks for the first 30 seconds. listen_call has no microphone,
# like a webinar, and goes quiet from the third second to the fiftieth
SOUND = f"""{bench.HEAD}<title>Sound</title><div style="height:80vh;background:#1f8a5b"></div><script>
document.onclick=async function(){{var w=location.search.slice(1);
if(w=='worker'){{window.k=new Worker(URL.createObjectURL(new Blob(['setInterval(function(){{var e=Date.now()+20;while(Date.now()<e);}},100)'])));fetch('/said?worker');return}}
var c=new AudioContext(),o=c.createOscillator();
if(w=='webaudio'){{o.connect(c.destination);o.start();return}}
var d=c.createMediaStreamDestination();o.connect(d);o.start();
var a=new RTCPeerConnection(),b=new RTCPeerConnection();window.p=[a,b,c,o];
a.onicecandidate=function(e){{b.addIceCandidate(e.candidate)}};b.onicecandidate=function(e){{a.addIceCandidate(e.candidate)}};
b.ontrack=function(e){{var s=document.createElement('audio');s.srcObject=e.streams[0];document.body.append(s);s.play()}};
a.addTrack(d.stream.getTracks()[0],d.stream);
if(w!='call'){{var g=c.createGain();o.disconnect();o.connect(g);g.connect(d);
if(w=='muted_call'){{g.gain.value=0;window.s=await navigator.mediaDevices.getUserMedia({{audio:true}});window.s.getTracks()[0].enabled=false;fetch('/said?microphone');setTimeout(function(){{g.gain.value=1}},30000)}}
else{{setTimeout(function(){{g.gain.value=0}},3000);setTimeout(function(){{g.gain.value=1}},50000)}}}}
await a.setLocalDescription(await a.createOffer());await b.setRemoteDescription(a.localDescription);
await b.setLocalDescription(await b.createAnswer());await a.setRemoteDescription(b.localDescription)}};
</script>"""

# what many news pages do by themselves: a silent video, something that moves, a live connection, fresh headlines every 15
# seconds and a worker with a little to do
BUSY = LIVE + """<video src=clip.webm muted loop autoplay playsinline width=300></video><script>
setInterval(function(){fetch('/poll?headlines',{cache:'no-store'})},15000);
new Worker(URL.createObjectURL(new Blob(['setInterval(function(){var e=Date.now()+5;while(Date.now()<e);},100)'])));
</script>"""

# a tap sends 20 MB, and the server takes it in at 500 kB a second
UPLOAD = f"""{bench.HEAD}<title>Upload</title><div style="height:80vh;background:#1f8a5b"></div><script>
document.onclick=function(){{document.onclick=null;fetch('/upload',{{method:'POST',body:new Blob([new Uint8Array({UPLOAD_SIZE})])}}).then(function(r){{return r.text()}}).then(function(t){{document.title=t}})}};
</script>"""

HITS = []
UPLOADED = []


class Server(bench.Quiet):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        path = self.path.split("?")[0]
        HITS.append((time.time(), self.path))
        if path in ("/poll", "/said"):
            return self.reply(b"ok" * 200, "text/plain")
        if path == "/ws":
            return self.socket()
        if path.startswith("/big"):
            return self.big()
        super().do_GET()

    def do_POST(self):
        left = int(self.headers["Content-Length"])
        while left > 0 and (got := self.rfile.read(min(50_000, left))):
            left -= len(got)
            time.sleep(0.1)
        UPLOADED.append((time.time(), left))
        self.reply(b"done", "text/plain")

    def reply(self, body, kind):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    # a chat or a live score: one small message a second from the server, and the page answers
    def socket(self):
        key = self.headers["Sec-WebSocket-Key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        self.send_response(101)
        self.send_header("Upgrade", "websocket")
        self.send_header("Connection", "Upgrade")
        self.send_header("Sec-WebSocket-Accept", base64.b64encode(hashlib.sha1(key.encode()).digest()).decode())
        self.end_headers()
        self.close_connection = True
        try:
            while True:
                self.wfile.write(b"\x81\x05hello")
                self.wfile.flush()
                time.sleep(1)
        except OSError:
            pass

    # RATE bytes a second, 0 is as fast as it goes. no ranges, so it arrives as one stream
    def big(self):
        rate = int((re.search(r"rate=(\d+)", self.path) or [0, 0])[1])
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Disposition", f"attachment; filename=big-{int(time.time())}.bin")
        self.send_header("Content-Length", str(DOWNLOAD))
        self.end_headers()
        chunk, sent, t0 = os.urandom(65536), 0, time.time()
        try:
            while sent < DOWNLOAD:
                self.wfile.write(chunk[:DOWNLOAD - sent])
                sent += min(len(chunk), DOWNLOAD - sent)
                if rate:
                    time.sleep(max(0, t0 + sent / rate - time.time()))
        except OSError:
            pass


def serve():
    os.makedirs(PAGES, exist_ok=True)
    bench.build_pages(PAGES)
    for name, page in (("live", LIVE), ("video", VIDEO), ("device", DEVICE), ("sound", SOUND), ("upload", UPLOAD), ("busy", BUSY)):
        open(f"{PAGES}/{name}.html", "w").write(page)
    if not os.path.exists(f"{PAGES}/clip.webm"):
        subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=30", "-f", "lavfi", "-i", "sine=440",
                        "-t", "60", "-c:v", "libvpx", "-b:v", "600k", "-c:a", "libopus", f"{PAGES}/clip.webm"], check=True)
    socketserver.ThreadingTCPServer.allow_reuse_address = True
    socketserver.ThreadingTCPServer.daemon_threads = True
    srv = socketserver.ThreadingTCPServer(("0.0.0.0", PORT), lambda *a, **k: Server(*a, directory=PAGES, **k))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    # the camera, microphone and location are only offered to https and to this phone's own address
    adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")


# ---- measuring ---------------------------------------------------------------

def uptime():
    return float(sh("cat /proc/uptime").split()[0])


def phone_cpu():
    """cpu seconds of the whole phone so far. android's own work on a download or a notification is only in here"""
    f = sh("head -1 /proc/stat").split()[1:]
    return (sum(map(int, f[:8])) - int(f[3]) - int(f[4])) / 100


def network_rules(on):
    """copies every packet of franken's uid, and the answers to it, into two nflog groups: 30 out and 31 in"""
    uid = re.search(r"uid:(\d+)", sh(f"pm list packages -U {PKG}"))
    for ipt in ("iptables", "ip6tables"):
        sh(f"{ipt} -t mangle -F FRANKEN_OUT; {ipt} -t mangle -F FRANKEN_IN; "
           f"{ipt} -t mangle -D OUTPUT -j FRANKEN_OUT; {ipt} -t mangle -D INPUT -j FRANKEN_IN; "
           f"{ipt} -t mangle -X FRANKEN_OUT; {ipt} -t mangle -X FRANKEN_IN")
        if not on:
            continue
        r = sh(f"{ipt} -t mangle -N FRANKEN_OUT && {ipt} -t mangle -N FRANKEN_IN && "
               f"{ipt} -t mangle -A FRANKEN_OUT -o lo -j RETURN && "
               f"{ipt} -t mangle -A FRANKEN_OUT -m owner --uid-owner {uid[1]} -j CONNMARK --set-xmark {MARK} && "
               f"{ipt} -t mangle -A FRANKEN_OUT -m connmark --mark {MARK} -j NFLOG --nflog-group 30 && "
               f"{ipt} -t mangle -A FRANKEN_IN -m connmark --mark {MARK} -j NFLOG --nflog-group 31 && "
               f"{ipt} -t mangle -I OUTPUT 1 -j FRANKEN_OUT && {ipt} -t mangle -I INPUT 1 -j FRANKEN_IN && echo ok")
        if "ok" not in r:
            raise RuntimeError(f"{ipt} rules failed")


def counted(chain):
    """bytes the firewall has seen for franken. the capture misses packets when a page comes in at full speed"""
    return sum(int(n) for i in ("iptables", "ip6tables") for n in re.findall(r"^\s*\d+\s+(\d+)\s+NFLOG", sh(f"{i} -t mangle -L {chain} -nvx"), re.M))


def switches():
    """context switches per thread, the nearest thing to a count of wakeups. a thread that ended took its count with it"""
    out = sh(f"for p in $(pgrep -f '^{PKG}'); do for t in /proc/$p/task/*; do echo $t $(grep ctxt_sw $t/status 2>/dev/null | tr -dc '0-9\\n'); done; done")
    return {t: int(a) + int(b) for t, a, b in re.findall(r"^(\S+) (\d+) (\d+)$", out, re.M)}


class Watch:
    """samples and packets from start to stop. phases are cut out of them afterwards"""

    def __init__(self):
        self.phases, self.ctxt = [], {}

    def __enter__(self):
        sh("pkill -f '[f]ranken-sampler'; pkill -9 tcpdump; rm -f " + f"{PCAP} {SAMPLES}")
        open(f"{TMP}/franken-sampler.sh", "w").write(SAMPLER)
        adb("push", f"{TMP}/franken-sampler.sh", "/data/local/tmp/franken-sampler.sh")
        network_rules(True)
        sh("dumpsys battery unplug; dumpsys batterystats --reset >/dev/null")
        self.procs = [
            subprocess.Popen(bench.ADB + ["shell", f"sh /data/local/tmp/franken-sampler.sh"]),
            subprocess.Popen(bench.ADB + ["shell", f"tcpdump -i nflog:30,31 -U -w {PCAP} 2>/data/local/tmp/tcpdump.err"]),
        ]
        time.sleep(3)
        if self.procs[1].poll() is not None:
            raise RuntimeError("tcpdump: " + sh("cat /data/local/tmp/tcpdump.err"))
        return self

    def phase(self, name):
        sh("sh /data/local/tmp/franken-sampler.sh once")
        now, wall, whole, net = uptime(), float(sh("date +%s.%N")), phone_cpu(), (counted("FRANKEN_IN"), counted("FRANKEN_OUT"))
        sw = switches()
        if self.phases:
            last = self.phases[-1]
            last.update(end=now, wall_end=wall, phone_cpu_s=round(whole - last["whole"], 1),
                        received_kb=round((net[0] - last["net"][0]) / 1000), sent_kb=round((net[1] - last["net"][1]) / 1000),
                        switches=sum(v - last["sw"].get(t, 0) for t, v in sw.items()))
        self.phases.append({"name": name, "start": now, "wall": wall, "whole": whole, "net": net, "sw": sw})
        log("phase", name)

    def __exit__(self, *a):
        self.phase("end")
        # the brackets keep the pattern from matching the shell that runs it
        sh("pkill -f '[f]ranken-sampler'; pkill tcpdump; sleep 2; pkill -9 tcpdump")
        for p in self.procs:
            p.wait(timeout=20)
        self.stats = sh(f"dumpsys batterystats {PKG}")
        self.locks = [l.strip() for l in sh("dumpsys power").splitlines() if "WAKE_LOCK" in l]
        sh("dumpsys battery reset")
        self.samples = sh(f"cat {SAMPLES}")
        if os.path.exists(f"{TMP}/franken.pcap"):
            os.remove(f"{TMP}/franken.pcap")
        adb("pull", PCAP, f"{TMP}/franken.pcap")
        network_rules(False)

    def report(self):
        net = packets(f"{TMP}/franken.pcap")
        return {"phases": {p["name"]: self.cut(p, net) for p in self.phases[:-1]}, "batterystats": power_lines(self.stats),
                "phone_date": sh("date").strip(), "wake_locks_held_at_end": [l for l in self.locks if PKG in l or "AudioMix" in l]}

    def cut(self, p, net):
        last, cpu, frozen, timeline, rounds = {}, {}, {}, {}, 0
        for line in self.samples.splitlines():
            f = line.split()
            rounds += len(f) == 1
            if len(f) < 6:
                continue
            up, pid, ticks, adj, fr, name = float(f[0]), f[1], int(f[2]), int(f[3]), f[4], f[5]
            # what ran before the first round was started earlier, everything else counts from its birth
            spent = ticks - last.get(pid, ticks if rounds == 1 else 0)
            last[pid] = ticks
            if not p["start"] <= up < p["end"]:
                continue
            kind = (name[len(PKG):].lstrip(":") or "main")
            cpu[kind] = cpu.get(kind, 0) + spent / 100
            slot = int((up - p["start"]) // 10) * 10
            timeline[slot] = timeline.get(slot, 0) + spent / 100
            if kind == "main":
                frozen[slot] = f"adj {adj}{ {'1': ' frozen', '0': ''}.get(fr, ' freezer unknown')}"
        hosts = {}
        for t, out, host, size in net:
            if p["wall"] <= t < p["wall_end"]:
                h = hosts.setdefault(host, [0, 0])
                h[0 if out else 1] += size
        return {"seconds": round(p["end"] - p["start"]), "cpu_s": round(sum(cpu.values()), 1),
                "cpu_by_process": {k: round(v, 1) for k, v in sorted(cpu.items(), key=lambda x: -x[1]) if v >= 0.05},
                "phone_cpu_s": p["phone_cpu_s"], "switches": p["switches"],
                "received_kb": p["received_kb"], "sent_kb": p["sent_kb"], "captured_kb": round(sum(h[1] for h in hosts.values()) / 1000),
                "hosts_kb": {k: {"in": round(v[1] / 1000, 1), "out": round(v[0] / 1000, 1)} for k, v in sorted(hosts.items(), key=lambda x: -sum(x[1]))},
                "cpu_per_10s": {k: round(v, 1) for k, v in timeline.items() if v >= 0.05}, "main_state": squash(frozen)}


def squash(states):
    out, before = {}, None
    for k, v in states.items():
        if v != before:
            out[k] = v
        before = v
    return out


def packets(path):
    """(time, outgoing, host, bytes) for every packet it caught, the host from the tls or quic hello, or the http request"""
    fields = ["frame.time_epoch", "nflog.res_id", "ip.len", "ipv6.plen", "ip.src", "ip.dst", "ipv6.src", "ipv6.dst",
              "tcp.stream", "udp.stream", "tls.handshake.extensions_server_name", "http.host"]
    r = subprocess.run(["tshark", "-r", path, "-T", "fields", "-E", "separator=|", "-E", "occurrence=f"] + [a for f in fields for a in ("-e", f)],
                       capture_output=True, text=True)
    # a cut off last packet is normal, tcpdump was stopped in the middle of it
    if r.returncode and "cut short" not in r.stderr:
        raise RuntimeError("tshark: " + r.stderr[-300:])
    rows, names = [], {}
    for line in r.stdout.splitlines():
        f = line.split("|")
        if len(f) != len(fields) or not f[0]:
            continue
        out = f[1] == "30"
        stream = ("t", f[8]) if f[8] else ("u", f[9]) if f[9] else ("x", "")
        if f[10] or f[11]:
            names.setdefault(stream, f[10] or f[11])
        size = int(f[2]) if f[2] else int(f[3] or 0) + 40
        rows.append((float(f[0]), out, stream, size, (f[5] or f[7]) if out else (f[4] or f[6])))
    return [(t, out, names.get(s, ip), size) for t, out, s, size, ip in rows]


def power_lines(text):
    """android's own account of the app since the last reset, the same numbers as the phone's battery page"""
    keep = re.compile(r"Wake lock|Wakeup alarm|Job |Foreground (activities|services)|Total cpu time|Mobile network|Cached for|Background for|Foreground service|Audio|Camera|Sensor|GPS")
    return [l.strip()[:200] for l in text.splitlines() if keep.search(l)][:40]


# ---- scenarios ---------------------------------------------------------------

def seeded(a):
    """an install that has been used: first run done and the block lists settled, kept by --no-install"""
    if a.ready:
        bench.stop_app()
        return
    bench.reinstall(a.apk)
    bench.push_prefs()
    bench.start_app()
    cmd("setup")
    bench.load_and_wait(f"{HOST}/article.html?first", timeout=180)
    time.sleep(a.settle)
    cmd("flush")
    bench.stop_app()
    a.ready = True


def sc_fresh(a, w):
    w.phase("front")
    bench.start_app()
    cmd("setup")
    time.sleep(5)
    home()
    w.phase("background")
    time.sleep(a.minutes * 60)


def sc_reopen(a, w):
    """a quick look: franken was closed, and it's on screen for a few seconds"""
    w.phase("front")
    bench.start_app()
    time.sleep(7)
    home()
    w.phase("background")
    time.sleep(a.minutes * 60)


def sc_offline(a, w):
    """the same quick look while nothing can be reached"""
    uid = re.search(r"uid:(\d+)", sh(f"pm list packages -U {PKG}"))[1]
    rule = f"OUTPUT -m owner --uid-owner {uid} ! -o lo -j REJECT"
    sh(f"iptables -I {rule}; ip6tables -I {rule}")
    try:
        sc_reopen(a, w)
    finally:
        sh(f"iptables -D {rule}; ip6tables -D {rule}")


def sc_killed(a, w):
    """open for a moment, then gone: swiped away, or stopped by android. --kill-at stops it in the middle of a transfer,
    once that many megabytes are in, and after 90 seconds at the latest"""
    w.phase("front")
    bench.start_app()
    if not a.kill_at:
        cmd("setup")
        time.sleep(max(0, 45 - (uptime() - w.phases[-1]["start"])))
        return bench.stop_app()
    sh(f"am broadcast -a {PKG}.BENCH --es cmd setup >/dev/null")
    count = "$(( $(iptables -t mangle -L FRANKEN_IN -nvx | awk '/NFLOG/{print $2}') + $(ip6tables -t mangle -L FRANKEN_IN -nvx | awk '/NFLOG/{print $2}') ))"
    sh(f"i=0; while [ {count} -lt {int(a.kill_at * 1e6)} ] && [ $i -lt 900 ]; do sleep 0.1; i=$((i+1)); done; am force-stop {PKG}", timeout=150)


def sc_hour(a, w):
    """an hour with a minute of use: a busy page opened, then two more looks at it, each followed by 20 minutes away.
    --minutes is the whole time"""
    w.phase("use 1")
    bench.start_app()
    bench.reset_tabs()
    bench.load_and_wait(f"{HOST}/busy.html")
    for i in (1, 2, 3):
        if i > 1:
            w.phase(f"use {i}")
            bench.start_app()
        time.sleep(max(0, 20 - (uptime() - w.phases[-1]["start"])))
        home()
        w.phase(f"away {i}")
        time.sleep(a.minutes * 60 / 3 - 20)


def sc_page(a, w):
    w.phase("front")
    bench.start_app()
    bench.reset_tabs()
    bench.load_and_wait(a.url, timeout=90)
    time.sleep(max(0, 60 - (uptime() - w.phases[-1]["start"])))
    home()
    w.phase("background")
    time.sleep(a.minutes * 60)


def live(a, w, tabs, screen_off=False):
    bench.start_app()
    bench.reset_tabs()
    w.phase("front")
    for i in range(tabs):
        bench.load_and_wait(f"{HOST}/live.html?{i}")
    time.sleep(10)
    if screen_off:
        sh("input keyevent KEYCODE_SLEEP")
    else:
        home()
    w.phase("background")
    HITS.clear()
    time.sleep(a.minutes * 60)
    w.polls = len(HITS)
    sh("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")


def sc_download(a, w):
    bench.start_app()
    bench.reset_tabs()
    time.sleep(a.quiet)  # past ublock's own start-up work, so it isn't counted as the download's
    w.phase("front")
    sh("rm -f /sdcard/Download/big-*; content delete --uri content://media/external/downloads --where \"_display_name like 'big-%'\"")
    sh(f"am broadcast -a {PKG}.BENCH --es cmd open --es arg '{HOST}/big?rate={a.rate}' >/dev/null")
    time.sleep(1.5)
    home()
    w.phase("background")
    w.found = {"finished": finished(f"content query --uri content://media/external/downloads --projection is_pending:_size --where \"owner_package_name='{PKG}'\"",
                                    f"is_pending=0, _size={DOWNLOAD}")}
    w.phase("after")
    time.sleep(a.minutes * 60)


def finished(query, text):
    end = time.time() + 300
    while time.time() < end:
        if text in sh(query):
            return True
        time.sleep(1)
    return False


def sc_upload(a, w):
    bench.start_app()
    bench.reset_tabs()
    UPLOADED.clear()
    w.phase("front")
    bench.load_and_wait(f"{HOST}/upload.html")
    tap()
    time.sleep(3)
    home()
    w.phase("background")
    time.sleep(max(60, a.minutes * 60))
    w.found = {"missing_bytes": UPLOADED[0][1] if UPLOADED else "never finished"}


def sc_app_link(a, w):
    """another app opens a link, and back returns to it. the tab from yesterday has no business loading then"""
    bench.start_app()
    bench.reset_tabs()
    bench.load_and_wait(f"{HOST}/poll?yesterday")
    cmd("flush")
    bench.stop_app()
    w.phase("front")
    bench.start_app(f"{HOST}/live.html")
    time.sleep(10)
    HITS.clear()
    sh("input keyevent KEYCODE_BACK")
    w.phase("background")
    time.sleep(a.minutes * 60)
    w.found = {"old_tab_loaded": any("yesterday" in p for _, p in HITS)}


def tap(x=540, y=1100):
    sh(f"input tap {x} {y}")
    time.sleep(1.5)


def video(a, w, how):
    """muted plays on by itself. paused is paused before leaving, paused_later from the notification. closed has its tab
    closed. playing and full (picture in picture) have to go on without anyone looking, and so does reporting, which
    tells android where it is four times a second"""
    bench.start_app()
    bench.reset_tabs()
    w.phase("front")
    begun = time.time()
    bench.load_and_wait(f"{HOST}/video.html?{how}")
    time.sleep(2)
    if how != "muted":
        tap()
        time.sleep(4)
        if "state=PLAYING" not in media_state():
            raise RuntimeError(f"the video never played: {media_state()}")
    if how == "paused":
        tap()
    if how == "closed":
        cmd("close_all")
    time.sleep(2)
    home()
    if how == "paused_later":
        w.phase("playing")
        time.sleep(20)
        sh("input keyevent KEYCODE_MEDIA_PAUSE")
        time.sleep(1)
    w.phase("background")
    w.found = {}
    if how in ("playing", "full", "reporting"):
        time.sleep(5)
        w.found["small_window"] = "mWindowingMode=pinned" in sh(f"dumpsys activity activities | grep -A30 {PKG}")
        w.found["audible"] = [audible() for _ in range(12) if not time.sleep(a.minutes * 5)]
    else:
        time.sleep(a.minutes * 60)
    w.found["media"] = media_state()
    if how == "muted":
        w.phase("seen again")
        bench.start_app()
        time.sleep(4)
    w.found["page_said"] = said(begun)
    if how in ("paused", "paused_later"):
        w.phase("play again")
        sh("input keyevent KEYCODE_MEDIA_PLAY")
        time.sleep(8)
        w.found["plays_again"] = [media_state(), audible()]


def sound(a, w, what):
    bench.start_app()
    bench.reset_tabs()
    w.phase("front")
    if what == "muted_call":
        sh(f"pm grant {PKG} android.permission.RECORD_AUDIO")
        cmd("allow", "localhost|microphone")
    bench.load_and_wait(f"http://localhost:{PORT}/sound.html?{what}")
    begun = time.time()
    tap()
    time.sleep(5)
    w.found = {"audible_in_front": audible(), "page_said": said(begun)}
    if what in ("worker", "muted_call") and not w.found["page_said"] or what not in ("worker", "muted_call") and not audible():
        raise RuntimeError(f"{what} never started: {w.found}")
    home()
    w.phase("background")
    time.sleep(10)
    w.found["audible_10s_after"] = audible()
    time.sleep(a.minutes * 60)
    w.found["audible_at_end"] = audible()


def said(since):
    """what the page reported, with the seconds since then"""
    return [[round(t - since, 1), p.split("?")[1]] for t, p in HITS if t > since and p.startswith("/said")]


def audible():
    """an audio track of franken's that android is playing right now"""
    uid = re.search(r"uid:(\d+)", sh(f"pm list packages -U {PKG}"))[1]
    return any(f"/{uid}/" in l or f"u/pid:{uid}/" in l for l in sh("dumpsys audio").splitlines() if "AudioPlaybackConfiguration" in l and "state:started" in l)


def media_state():
    m = re.search(rf"package={PKG}.*?state=PlaybackState {{(state=\w+)", sh("dumpsys media_session"), re.S)
    return m[1] if m else "none"


def in_use(what):
    """whether android counts franken as using it right now"""
    op = {"camera": "CAMERA", "microphone": "RECORD_AUDIO", "location": "MONITOR_LOCATION"}[what]
    lines = [l.strip() for l in sh(f"cmd appops get {PKG} {op}").splitlines()]
    log(what, lines)
    return any("running" in l for l in lines)


def device(a, w, what):
    """holds the camera, microphone or location, then checks it's given back: page closed, and app left"""
    perms = {"camera": ["CAMERA"], "microphone": ["RECORD_AUDIO"], "location": ["ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"]}[what]
    for p in perms:
        sh(f"pm grant {PKG} android.permission.{p}")
    bench.start_app()
    cmd("allow", f"localhost|{what}")
    w.found = {}
    w.phase("front")
    for leave in ("close_tab", "other_tab", "home"):
        bench.start_app()
        bench.reset_tabs()
        bench.load_and_wait(f"http://localhost:{PORT}/device.html?{what}")
        tap()
        time.sleep(3)
        held = in_use(what)
        if leave == "close_tab":
            cmd("close_all")
        elif leave == "other_tab":
            bench.load_and_wait(f"{HOST}/article.html")
        else:
            home()
            w.phase("background")
        time.sleep(15)
        w.found[leave] = {"held_before": held, "held_15s_after": in_use(what)}
    time.sleep(a.minutes * 60)
    w.found["home"]["held_at_end"] = in_use(what)


SCENARIOS = {
    "fresh": sc_fresh, "killed": sc_killed, "reopen": sc_reopen, "offline": sc_offline, "page": sc_page, "hour": sc_hour,
    "live": lambda a, w: live(a, w, 1), "live_tabs": lambda a, w: live(a, w, 4), "live_screen_off": lambda a, w: live(a, w, 1, True),
    "app_link": sc_app_link, "upload": sc_upload, "download": sc_download,
    **{f"video_{h}": lambda a, w, h=h: video(a, w, h) for h in ("muted", "paused", "paused_later", "closed", "playing", "full", "reporting")},
    **{s: lambda a, w, s=s: sound(a, w, s) for s in ("webaudio", "call", "muted_call", "listen_call", "worker")},
    **{d: lambda a, w, d=d: device(a, w, d) for d in ("camera", "microphone", "location")},
}


def on_network(wifi):
    """whether android calls the connection metered, once it's on the one this run is about"""
    for _ in range(20):
        time.sleep(2)
        net = sh("dumpsys connectivity")
        default = re.search(r"Active default network: (\d+)", net)
        mine = next((l for l in net.splitlines() if default and f"network{{{default[1]}}}" in l and "Capabilities" in l), "")
        metered = "NOT_METERED" not in mine
        if mine and metered != wifi:
            return metered
    raise SystemExit(f"the phone isn't on the network this run is about: {mine[:300]}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True)
    ap.add_argument("--tag", default="battery")
    ap.add_argument("--out", help="where the results go, TAG.json if left out. written after every scenario")
    ap.add_argument("--only", default=",".join(SCENARIOS),
                    help="comma separated. reopen+13 first moves the phone's clock on 13 hours, so saved lists look that old")
    ap.add_argument("--minutes", type=float, default=10, help="time in the background")
    ap.add_argument("--settle", type=int, default=100, help="seconds the first install gets for its block lists")
    ap.add_argument("--quiet", type=int, default=15)
    ap.add_argument("--rate", type=int, default=1_500_000, help="bytes a second for the download, 0 for no limit")
    ap.add_argument("--url", default="https://en.wikipedia.org/wiki/Galway")
    ap.add_argument("--no-install", action="store_true")
    ap.add_argument("--kill-at", type=float, default=0, help="megabytes, for the killed scenario")
    ap.add_argument("--wifi", action="store_true", help="stay on wi-fi. the default is mobile data, which android calls metered")
    ap.add_argument("--no-freezer", action="store_true", help="stop android freezing cached apps, for phones that don't")
    ap.add_argument("--prefs", default="", help="extra gecko prefs, a.b=1,c.d=false")
    a = ap.parse_args()
    a.ready = a.used = a.no_install
    bench.PREFS[:] = [p.strip().replace("=", ": ", 1) for p in a.prefs.split(",") if p.strip()]
    adb("root")
    time.sleep(2)  # adbd restarts as root, and until it has, wait-for-device sees the old one
    adb("wait-for-device")
    serve()
    sh(f"settings put global cached_apps_freezer {'disabled' if a.no_freezer else 'enabled'}")
    sh("svc wifi enable" if a.wifi else "svc wifi disable; svc data enable")
    metered = on_network(a.wifi)
    R = {}
    for asked in a.only.split(","):
        name, _, hours = asked.partition("+")
        key = asked if asked not in R else f"{asked} again {sum(k.startswith(asked) for k in R)}"
        try:
            if name == "fresh" or name == "killed" and not a.used:
                bench.reinstall(a.apk)
                bench.push_prefs()
                # "fresh,reopen+13" goes on with the same install, however far that got
                a.ready = True
            elif name != "killed":
                seeded(a)
            a.used = True
            if hours:
                sh(f"settings put global auto_time 0; date @$(($(date +%s)+{int(hours) * 3600}))")
            with Watch() as w:
                SCENARIOS[name](a, w)
            R[key] = w.report()
            if hasattr(w, "found"):
                R[key]["found"] = w.found
            if hasattr(w, "polls"):
                R[key]["requests_from_background_page"] = w.polls
            log(key, json.dumps({k: {x: v[x] for x in ("seconds", "cpu_s", "received_kb", "sent_kb", "switches")} for k, v in R[key]["phases"].items()}), R[key].get("found", ""))
        except Exception as e:
            log(f"{key} failed: {e!r}")
            R[key] = {"error": repr(e)}
        with open(a.out or f"{a.tag}.json", "w") as f:
            json.dump({"tag": a.tag, "args": {k: v for k, v in vars(a).items() if k != "apk"}, "metered": metered, "scenarios": R}, f, indent=1)
    sh("svc wifi enable; settings put global cached_apps_freezer enabled; settings put global auto_time 1")


if __name__ == "__main__":
    main()
