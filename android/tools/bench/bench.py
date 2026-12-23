#!/usr/bin/env python3
"""franken bench: drives a bench-build apk on an emulator or phone over adb and prints one json result.

needs a rooted adb target (the google_apis emulator images allow `adb root`) for /proc reads of every
franken process and for dropping the page cache before cold starts
"""
import argparse
import http.server
import json
import os
import platform
import random
import re
import socketserver
import statistics
import struct
import subprocess
import threading
import time
import zlib

PKG = "ie.semyon.franken"
ACT = f"{PKG}/.MainActivity"
HERE = os.path.dirname(os.path.abspath(__file__))
PORT = 8765
BASE = f"http://127.0.0.1:{PORT}"

ADB = [os.environ.get("ADB", "adb")]


def sh(cmd, timeout=120, check=False):
    r = subprocess.run(ADB + ["shell", cmd], capture_output=True, text=True, timeout=timeout)
    if check and r.returncode != 0:
        raise RuntimeError(f"{cmd}: {r.stderr}")
    return r.stdout


def adb(*args, timeout=300):
    return subprocess.run(ADB + list(args), capture_output=True, text=True, timeout=timeout).stdout


def log(*a):
    print(*a, file=os.sys.stderr, flush=True)


# ---- marks -------------------------------------------------------------------

def clear_log():
    adb("logcat", "-c")


def marks():
    out = adb("logcat", "-d", "-v", "raw", "-s", "FB:I")
    res = []
    for line in out.splitlines():
        p = line.split(" ", 2)
        if len(p) >= 2 and p[1].isdigit():
            res.append((p[0], int(p[1]), p[2] if len(p) > 2 else ""))
    return res


def wait_mark(event, pred=lambda d: True, timeout=60, after=0):
    end = time.time() + timeout
    while time.time() < end:
        for e, t, d in marks():
            if e == event and t >= after and pred(d):
                return t, d
        time.sleep(0.15)
    raise TimeoutError(event)


def cmd(c, arg="", timeout=30):
    clear_log()
    sh(f"am broadcast -a {PKG}.BENCH --es cmd {c} --es arg '{arg}' >/dev/null")
    _, d = wait_mark("cmd_done", lambda d: d.split(" ", 1)[0] == c, timeout)
    return d.split(" ", 1)[1] if " " in d else ""


def uptime_ms():
    return int(float(sh("cat /proc/uptime").split()[0]) * 1000)


# ---- processes ---------------------------------------------------------------

def pids():
    out = sh("ps -A -o PID,NAME")
    res = {}
    for line in out.splitlines()[1:]:
        p = line.split()
        if len(p) == 2 and p[1].startswith(PKG):
            res[int(p[0])] = p[1]
    return res


def main_pid():
    for p, n in pids().items():
        if n == PKG:
            return p
    return None


def pss_kb():
    """total pss of every franken process (main, gecko content, gpu, extensions)"""
    ps = pids()
    if not ps:
        return 0, 0
    script = "; ".join(f"grep -m1 '^Pss:' /proc/{p}/smaps_rollup 2>/dev/null" for p in ps)
    total = sum(int(m) for m in re.findall(r"Pss:\s+(\d+)", sh(script)))
    return total, len(ps)


def pss_split():
    """pss per kind of process, and the main process split the way dumpsys meminfo reports it"""
    ps = pids()
    script = "; ".join(f"echo {p} $(grep -m1 '^Pss:' /proc/{p}/smaps_rollup 2>/dev/null)" for p in ps)
    sizes = {}
    for line in sh(script).splitlines():
        f = line.split()
        if len(f) >= 3:
            sizes[int(f[0])] = int(f[2])
    out, tabs = {}, []
    for p, n in ps.items():
        kind = n[len(PKG):].lstrip(":").split("_disable")[0] or "main"
        if kind.startswith("zygoteTab") or kind.startswith("tab"):
            tabs.append(sizes.get(p, 0))
        else:
            out[f"{kind}_kb"] = out.get(f"{kind}_kb", 0) + sizes.get(p, 0)
    # the extension process and the spare prelaunched one are both tab processes, so list them by size
    out["tab_procs_kb"] = sorted(tabs, reverse=True)
    mi = sh(f"dumpsys meminfo {PKG}")
    for label, key in (("Java Heap", "main_java_kb"), ("Native Heap", "main_native_kb"), ("Code", "main_code_kb"),
                       ("Graphics", "main_graphics_kb"), ("Private Other", "main_other_kb")):
        m = re.search(rf"^\s*{label}:\s+(\d+)", mi, re.M)
        if m:
            out[key] = int(m.group(1))
    return out


def cpu_ticks():
    """utime+stime ticks summed over every franken process, keyed per pid so new processes count from zero"""
    ps = pids()
    script = "; ".join(f"echo {p} $(cut -d' ' -f14,15 /proc/{p}/stat 2>/dev/null)" for p in ps)
    res = {}
    for line in sh(script).splitlines():
        p = line.split()
        if len(p) == 3:
            res[int(p[0])] = int(p[1]) + int(p[2])
    return res


def ctxt_switches():
    ps = pids()
    script = "; ".join(f"cat /proc/{p}/task/*/status 2>/dev/null | grep ctxt_switches" for p in ps)
    return sum(int(x) for x in re.findall(r":\s+(\d+)", sh(script)))


def write_bytes(pid):
    m = re.search(r"write_bytes:\s+(\d+)", sh(f"cat /proc/{pid}/io"))
    return int(m.group(1)) if m else 0


def threads_fds(pid):
    t = re.search(r"Threads:\s+(\d+)", sh(f"cat /proc/{pid}/status"))
    fds = sh(f"ls /proc/{pid}/fd | wc -l").strip()
    return int(t.group(1)) if t else 0, int(fds or 0)


def tick_hz():
    return 100


def measure_cpu(seconds):
    a = cpu_ticks()
    c0 = ctxt_switches()
    time.sleep(seconds)
    b = cpu_ticks()
    c1 = ctxt_switches()
    ticks = sum(v - a.get(p, 0) for p, v in b.items())
    names = pids()
    by = {}
    for p, v in b.items():
        kind = names.get(p, "?")[len(PKG):].lstrip(":").split("_disable")[0] or "main"
        kind = "tab" if kind.startswith("zygoteTab") else kind
        by[kind] = by.get(kind, 0) + round((v - a.get(p, 0)) * 1000 / tick_hz() * 60 / seconds)
    LAST["cpu_by"] = by
    return ticks * 1000 / tick_hz() * 60 / seconds, (c1 - c0) * 60 / seconds


# ---- gfxinfo -----------------------------------------------------------------

def gfx_reset():
    sh(f"dumpsys gfxinfo {PKG} reset >/dev/null")


def gfx():
    out = sh(f"dumpsys gfxinfo {PKG}")
    def num(pat):
        m = re.search(pat, out)
        return float(m.group(1)) if m else None
    return {
        "frames": num(r"Total frames rendered:\s+(\d+)"),
        "janky_pct": num(r"Janky frames:\s+\d+ \(([\d.]+)%\)"),
        "p50_frame_ms": num(r"50th percentile:\s+(\d+)ms"),
        "p90_frame_ms": num(r"90th percentile:\s+(\d+)ms"),
        "p99_frame_ms": num(r"99th percentile:\s+(\d+)ms"),
    }


# ---- pages -------------------------------------------------------------------

def png(w, h, seed):
    rows = b"".join(
        b"\0" + bytes(v for x in range(w) for v in ((x * 7 + y * 3 + seed * 40) % 256, (x + seed * 13) % 256, (y * 2 + seed) % 256))
        for y in range(h))
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows, 6)) + chunk(b"IEND", b""))


LOREM = ("Galway bay lies under a low sky while the ferry waits at the pier and gulls argue over chips. "
         "The browser should render this paragraph quickly and keep scrolling smooth even when the page is long. ")

HEAD = '<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">'


def build_pages(d):
    os.makedirs(f"{d}/img", exist_ok=True)
    for i in range(24):
        p = f"{d}/img/{i}.png"
        if not os.path.exists(p):
            open(p, "wb").write(png(320, 200, i))
    css = "body{font:17px/1.5 system-ui;margin:0 auto;max-width:720px;padding:12px} .card{border:1px solid #ccc;border-radius:12px;padding:12px;margin:12px 0;box-shadow:0 2px 6px #0002} img{width:100%;height:auto;border-radius:8px}"
    open(f"{d}/site.css", "w").write(css + "".join(f".c{i}{{color:hsl({i * 7 % 360},50%,30%)}}" for i in range(400)))
    for i in range(8):
        open(f"{d}/lib{i}.js", "w").write(
            f"window.lib{i}=(function(){{var t=[];for(var k=0;k<20000;k++)t.push(Math.sqrt(k*{i + 1}));return t.length}})();\n" + "//" + "x" * 20000)
    article = "".join(f"<h2>Section {s}</h2>" + "".join(f"<p class=c{(s * 9 + p) % 400}>{LOREM * 3}</p>" for p in range(8)) for s in range(30))
    open(f"{d}/article.html", "w").write(f"{HEAD}<title>Article</title><link rel=stylesheet href=site.css><h1>Long article</h1>{article}")
    cards = "".join(f"<div class='card c{i % 400}'><img src=img/{i % 24}.png alt='photo {i}'><h3>Story {i}</h3><p>{LOREM}</p><button>Share</button></div>" for i in range(120))
    scripts = "".join(f"<script src=lib{i}.js></script>" for i in range(8))
    open(f"{d}/heavy.html", "w").write(f"{HEAD}<title>Heavy</title><link rel=stylesheet href=site.css>{scripts}<h1>News front page</h1>{cards}")
    trackers = [
        "https://www.googletagmanager.com/gtag/js?id=G-XXXX", "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
        "https://connect.facebook.net/en_US/fbevents.js", "https://static.ads-twitter.com/uwt.js", "https://cdn.taboola.com/libtrc/loader.js",
        "https://securepubads.g.doubleclick.net/tag/js/gpt.js", "https://www.google-analytics.com/analytics.js", "https://script.hotjar.com/modules.js",
    ]
    ads = "".join(f"<script async src='{u}'></script>" for u in trackers)
    ads += "".join(f"<div class=card><iframe src='https://tpc.googlesyndication.com/simgad/{i}' width=300 height=250></iframe><img src='https://ad.doubleclick.net/ddm/ad/{i}.gif'><p>{LOREM}</p></div>" for i in range(12))
    open(f"{d}/ads.html", "w").write(f"{HEAD}<title>Ads</title><link rel=stylesheet href=site.css><h1>Ad heavy</h1>{ads}{cards[:20000]}")
    # requests that generic easylist rules block on any host, so the server can see whether ads got through
    # every path here matches a generic easylist rule (e.g. /pogoadkit.js, /aclib.js$script)
    bait = ["/bait/jquery.popunder.js", "/bait/pogoadkit.js", "/bait/revopush_v2.js", "/bait/js/flyad.js",
            "/bait/aclib.js", "/bait/ad-scroll.js", "/bait/ad_728.js", "/bait/ad_bottom.js"]
    open(f"{d}/bait.html", "w").write(f"{HEAD}<title>Bait</title><link rel=stylesheet href=site.css><h1>Bait</h1>"
                                       + "".join(f"<script src='http://localhost:{PORT}{u}'></script>" for u in bait) + f"<p>{LOREM * 4}</p>")
    # timers, animation frames and a css animation, the kind of page that burns cpu when it shouldn't
    open(f"{d}/busy.html", "w").write(f"""{HEAD}<title>Busy</title><style>@keyframes s{{to{{transform:rotate(360deg)}}}} .spin{{width:80px;height:80px;background:#1f8a5b;animation:s 1s linear infinite}}</style>
<div class=spin></div><p id=n></p><canvas id=c width=300 height=150></canvas><script>
var n=0;setInterval(function(){{document.getElementById('n').textContent=++n}},16);
var c=document.getElementById('c').getContext('2d');(function f(t){{c.fillStyle='hsl('+(t/10%360)+',60%,50%)';c.fillRect(0,0,300,150);requestAnimationFrame(f)}})(0);
setInterval(function(){{fetch('article.html',{{cache:'no-store'}})}},2000);
</script>""")
    # pushState heavy, like a single page app changing routes
    open(f"{d}/spa.html", "w").write(f"""{HEAD}<title>SPA</title><div id=v></div><script>
var i=0;var t=setInterval(function(){{i++;history.pushState({{i:i}},'','#r'+i);document.title='Route '+i;document.getElementById('v').innerHTML='<h1>Route '+i+'</h1>'+'<p>{LOREM}</p>'.repeat(20);if(i>=30){{clearInterval(t)}}}},50);
</script>""")


BAIT_HITS = []
RUN_HITS = []
LAST = {}


class Quiet(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_GET(self):
        if "/bait/" in self.path:
            BAIT_HITS.append(self.path)
            self.send_response(200)
            self.send_header("Content-Type", "application/javascript")
            self.end_headers()
            self.wfile.write(b"//")
            return
        if "ttfb=" in self.path:  # stands in for a real network's wait before the page arrives
            time.sleep(int(self.path.split("ttfb=")[1].split("&")[0]) / 1000)
        if "run=" in self.path:  # only first_filter's urls carry one
            RUN_HITS.append(self.path)
        super().do_GET()


def serve(d):
    handler = lambda *a, **k: Quiet(*a, directory=d, **k)
    socketserver.ThreadingTCPServer.allow_reuse_address = True
    srv = socketserver.ThreadingTCPServer(("127.0.0.1", PORT), handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    r = subprocess.run(ADB + ["reverse", f"tcp:{PORT}", f"tcp:{PORT}"], capture_output=True, text=True, timeout=60)
    if r.returncode != 0:
        raise RuntimeError(f"adb reverse failed, the device can't reach the bench pages: {r.stderr.strip()}")
    return srv


# ---- app control -------------------------------------------------------------

def stop_app():
    sh(f"am force-stop {PKG}")
    time.sleep(0.5)


def home():
    sh("input keyevent KEYCODE_HOME")


def start_app(url=None):
    clear_log()
    extra = f"-a android.intent.action.VIEW -d '{url}'" if url else ""
    out = sh(f"am start -W -n {ACT} {extra}", timeout=120)
    m = re.search(r"TotalTime:\s+(\d+)", out)
    return int(m.group(1)) if m else None


def wait_ready(timeout=60):
    """the activity has drawn. ublock's background only starts with the first page load, so it isn't waited for"""
    wait_mark("first_draw", timeout=timeout)


def wait_load(pred, timeout=60, after=0):
    """waits for a real (not about:blank) page start matching pred, then its stop. returns (tid, start, fcp, stop)"""
    def real(d):
        p = d.split(" ")
        return len(p) > 1 and not p[1].startswith("about:") and pred(d)
    t0, d = wait_mark("page_start", real, timeout, after)
    tid = d.split(" ")[0]
    # the previous document's stop can land in the same millisecond as the new start, so it has to come after
    ts, _ = wait_mark("page_stop", lambda dd: dd.split(" ")[0] == tid, timeout, t0 + 1)
    fcp = next((t for e, t, dd in marks() if e == "page_fcp" and dd.split(" ")[0] == tid and t >= t0), None)
    return tid, t0, fcp, ts


def load_and_wait(url, timeout=60, private=False, group=None):
    """opens url in a new tab, returns (fcp_ms, stop_ms) from page start"""
    clear_log()
    c, arg = ("open_in", f"{group}|{url}") if group else ("open_private" if private else "open", url)
    sh(f"am broadcast -a {PKG}.BENCH --es cmd {c} --es arg '{arg}' >/dev/null")
    _, t0, fcp, ts = wait_load(lambda d: url in d, timeout)
    LAST["cmd_to_fcp"] = None
    for e, t, d in marks():
        if e == "cmd_done" and fcp:
            LAST["cmd_to_fcp"] = fcp - t
            break
    return (fcp - t0 if fcp else None), ts - t0


def reinstall(apk):
    stop_app()
    adb("uninstall", PKG)
    out = adb("install", "-r", apk, timeout=600)
    if "Success" not in out:
        raise RuntimeError(out)


def fresh_install(apk):
    reinstall(apk)
    first_launch()


PREFS = []


def push_prefs():
    """the bench build appends files/bench-prefs.yaml to its gecko config, so pref experiments need no rebuild"""
    body = "".join(f"  {p}\n" for p in PREFS)
    uid = sh(f"stat -c %u /data/data/{PKG}").strip()
    f = f"/data/data/{PKG}/files/bench-prefs.yaml"
    sh(f"mkdir -p /data/data/{PKG}/files && printf '{body}' > {f} && chown -R {uid}:{uid} /data/data/{PKG}/files && restorecon -R /data/data/{PKG}/files")
    log("prefs", sh(f"cat {f}").strip() or "(none)")


def first_launch():
    """first launch lays down gecko's profile and ublock's filter lists, which is a one-off. bench the steady state"""
    push_prefs()
    start_app()
    cmd("setup")
    load_and_wait(f"{BASE}/article.html?first", timeout=180)
    # ublock compiles its lists, then writes a snapshot of the engine (a "selfie") that later starts load instead.
    # stock ublock writes it 53s after the lists settle, so wait past that for every build
    time.sleep(75)
    cmd("flush")
    stop_app()


def reset_tabs():
    """back to one blank tab, through the app so state.json stays valid"""
    cmd("close_all")
    cmd("flush")


# ---- stats -------------------------------------------------------------------

def stats(xs):
    xs = sorted(x for x in xs if x is not None)
    if not xs:
        return {}
    def pct(p):
        return xs[min(len(xs) - 1, int(round(p / 100 * (len(xs) - 1))))]
    return {"min_ms": xs[0], "p50_ms": statistics.median(xs), "p95_ms": pct(95), "max_ms": xs[-1],
            "mean_ms": round(statistics.mean(xs), 1), "n": len(xs)}


def steal():
    try:
        f = open("/proc/stat").readline().split()
        return int(f[8])
    except Exception:
        return 0


# ---- scenarios -----------------------------------------------------------------

def sc_apk(apk, R):
    import zipfile
    z = zipfile.ZipFile(apk)
    dex = sum(i.file_size for i in z.infolist() if i.filename.endswith(".dex"))
    lib = sum(i.compress_size for i in z.infolist() if i.filename.startswith("lib/"))
    assets = sum(i.compress_size for i in z.infolist() if i.filename.startswith("assets/"))
    R["apk"] = {"apk_bytes": os.path.getsize(apk), "dex_bytes": dex, "lib_bytes_packed": lib, "assets_bytes_packed": assets}


def sc_cold_start(n, R, raw, key="cold_start"):
    """process start to first frame and runtime, with the page cache dropped"""
    rows = []
    for i in range(n):
        stop_app()
        sh("sync; echo 3 > /proc/sys/vm/drop_caches")
        time.sleep(1)
        total = start_app()
        wait_ready(90)
        m = {}
        for e, t, _ in marks():
            m.setdefault(e, t)  # first of each, the main process starts before gecko's children
        p0 = m.get("process_start")
        row = {"am_total_ms": total}
        for k in ("activity_create", "runtime_created", "first_draw"):
            if p0 and k in m:
                row[f"to_{k}_ms"] = m[k] - p0
        rows.append(row)
        log("cold", row)
    raw[key] = rows
    R[key] = {k: statistics.median([r[k] for r in rows if k in r]) for k in rows[0]}
    R[key].update({"am_total_" + k: v for k, v in stats([r["am_total_ms"] for r in rows]).items() if k != "n"})


def sc_compiled(n, R, raw):
    """what the phone's idle maintenance job does with the app's profile, then cold start again"""
    stop_app()
    out = sh(f"cmd package compile -m speed-profile -f {PKG}", timeout=600)
    log("compile", out.strip())
    sc_cold_start(n, R, raw, key="cold_start_compiled")


def sc_warm_start(n, R, raw):
    rows = []
    for i in range(n):
        home()
        time.sleep(2)
        total = start_app()
        rows.append(total)
    raw["warm_start"] = [{"am_total_ms": x} for x in rows]
    R["warm_start"] = stats(rows)


def sc_cold_url(n, R, raw):
    """tapping a link in another app with franken not running: process start to page fcp and load"""
    rows = []
    for i in range(n):
        # a real user has a tab open from last time. it should stay cold while the link loads
        reset_tabs()
        load_and_wait(f"{BASE}/article.html?prev={i}")
        cmd("flush")
        stop_app()
        url = f"{BASE}/bait.html?cold={i}"
        BAIT_HITS.clear()
        start_app(url)
        tid, t0, fcp, ts = wait_load(lambda d: "bait.html" in d, 90)
        time.sleep(4)  # catch a late blocker_ready
        m = {}
        for e, t, dd in marks():
            if e in ("process_start", "blocker_ready") and e not in m:
                m[e] = t
            if e == "blocker_ready":
                m["ub_selfie"] = "selfie" in dd
        p0 = m["process_start"]
        starts = [dd for e, t, dd in marks() if e == "page_start"]
        log("cold_url starts", starts)
        other = sum(1 for dd in starts if "article.html" in dd)
        blocked = int(re.search(r"blocked=(-?\d+)", cmd("stats")).group(1))
        rows.append({"to_fcp_ms": fcp - p0 if fcp else None, "to_load_ms": ts - p0, "ublock_counted": blocked,
                     "to_blocker_ready_ms": m["blocker_ready"] - p0 if "blocker_ready" in m else None,
                     "ads_leaked": len(BAIT_HITS),
                     "other_loads": other, "ub_selfie": m.get("ub_selfie")})
        log("cold_url", rows[-1])
    raw["cold_url"] = rows
    # the same page warm, with ublock up, says which bait requests the lists actually block
    reset_tabs()
    BAIT_HITS.clear()
    load_and_wait(f"{BASE}/bait.html?warm")
    time.sleep(2)
    warm_leaks = len(BAIT_HITS)
    warm_counted = int(re.search(r"blocked=(-?\d+)", cmd("stats")).group(1))
    R["cold_url"] = {"fcp_p50_ms": statistics.median([r["to_fcp_ms"] for r in rows if r["to_fcp_ms"]] or [0]),
                     "ads_leaked_cold_max": max(r["ads_leaked"] for r in rows), "ads_leaked_warm": warm_leaks,
                     "ublock_counted_cold_min": min(r["ublock_counted"] for r in rows), "ublock_counted_warm": warm_counted,
                     "other_loads_max": max(r["other_loads"] for r in rows),
                     "load_p50_ms": statistics.median([r["to_load_ms"] for r in rows]),
                     "load_min_ms": min(r["to_load_ms"] for r in rows),
                     "blocker_ready_p50_ms": statistics.median([r["to_blocker_ready_ms"] for r in rows if r["to_blocker_ready_ms"]] or [0])}
    reset_tabs()


def sc_first_filter(n, R, raw, apk, pages):
    """the very first page after an install, opened from another app: is it filtered? every other scenario warms
    the profile first, so they can't see an ad that only gets through while ublock is setting itself up"""
    ad = "pagead/1p-user-list/0.png"  # easylist blocks this path on any host
    os.makedirs(os.path.dirname(f"{pages}/{ad}"), exist_ok=True)
    open(f"{pages}/{ad}", "wb").write(png(320, 200, 0))
    rows = raw["first_filter"] = []
    for i in range(n):
        reinstall(apk)
        if sh(f"ls -A /data/data/{PKG}/files 2>/dev/null").strip():
            raise RuntimeError("data from an earlier install is still there")
        if PREFS:
            push_prefs()
        run = f"run={time.time_ns()}"  # new urls every time, so nothing can come from a cache
        page, control, check = f"/first_filter.html?{run}", f"/img/0.png?control&{run}", f"/{ad}?check&{run}"
        # the ad comes first, so by the time the control arrives the ad has had its turn
        open(f"{pages}/first_filter.html", "w").write(
            f"{HEAD}<title>First filter</title>" + "".join(f"<img src='{u.replace('&', '&amp;')}'>" for u in (check, control)))
        RUN_HITS.clear()
        start_app(BASE + page)
        # welcome covers the page on a new install, but it loads behind it. ublock may hold it while it gets ready
        tid, t0, _, _ = wait_load(lambda d: run in d, 180)
        ts, stop = wait_mark("page_stop", lambda d: d.split(" ")[0] == tid, after=t0 + 1)
        if stop != f"{tid} true":
            raise RuntimeError(f"install {i + 1}: the page failed to load, so this says nothing about filtering. "
                               f"the server saw {RUN_HITS}")
        time.sleep(3)  # catch a late request
        if page not in RUN_HITS or control not in RUN_HITS:
            raise RuntimeError(f"install {i + 1}: the page or its control image never reached the server, so this says "
                               f"nothing about filtering. it saw {RUN_HITS}")
        p0 = next((t for e, t, _ in marks() if e == "process_start"), None)
        rows.append({"filtered": check not in RUN_HITS, "to_load_ms": ts - p0 if p0 else None})
        log("first_filter", rows[-1])
    leaked = sum(1 for r in rows if not r["filtered"])
    R["first_filter"] = {"first_page_filtered": "no" if leaked else "yes", "installs": n, "installs_leaked": leaked}


def sc_cold_online(n, R, raw):
    """a link to a real https site with franken closed: dns, tcp and tls are part of the wait, unlike localhost"""
    rows = []
    for i in range(n):
        reset_tabs()
        stop_app()
        start_app(f"https://en.wikipedia.org/wiki/Galway?cold={i}{random.randint(0, 1 << 30)}")
        try:
            tid, t0, fcp, ts = wait_load(lambda d: "wikipedia.org" in d, 90)
        except TimeoutError:
            continue
        p0 = next(t for e, t, dd in marks() if e == "process_start")
        rows.append({"to_fcp_ms": fcp - p0 if fcp else None, "to_load_ms": ts - p0})
        log("cold_online", rows[-1])
        time.sleep(2)
    raw["cold_online"] = rows
    R["cold_online"] = {"fcp_p50_ms": statistics.median([r["to_fcp_ms"] for r in rows if r["to_fcp_ms"]] or [0]),
                        "load_p50_ms": statistics.median([r["to_load_ms"] for r in rows] or [0]), "n": len(rows)}


def sc_page_load(n, R, raw, pages=("article", "heavy", "ads", "spa")):
    for page in pages:
        fcps, loads, taps = [], [], []
        for i in range(n):
            reset_tabs()
            fcp, stop = load_and_wait(f"{BASE}/{page}.html?n={i}")
            fcps.append(fcp)
            loads.append(stop)
            taps.append(LAST.get("cmd_to_fcp"))
        raw[f"load_{page}"] = [{"fcp_ms": a, "load_ms": b} for a, b in zip(fcps, loads)]
        s = stats(loads)
        R[f"load_{page}"] = {"fcp_p50_ms": statistics.median([x for x in fcps if x is not None]) if any(fcps) else None,
                             "open_to_fcp_p50_ms": statistics.median([x for x in taps if x is not None]) if any(taps) else None,
                             **{"load_" + k: v for k, v in s.items()}}
        log(page, R[f"load_{page}"])
    reset_tabs()


def sc_online(n, R, raw):
    """real sites over the sandbox's network, noisy, reported apart from the local pages"""
    sites = ["https://en.wikipedia.org/wiki/Galway", "https://www.bbc.com/news", "https://www.theguardian.com/international"]
    for s in sites:
        loads = []
        for i in range(n):
            reset_tabs()
            try:
                _, stop = load_and_wait(s, timeout=90)
                loads.append(stop)
            except TimeoutError:
                loads.append(None)
        key = "online_" + re.sub(r"\W+", "_", s.split("//")[1].split("/")[0])
        R[key] = {"load_" + k: v for k, v in stats(loads).items()}
        log(key, R[key])
    reset_tabs()


def open_tabs(k, page="heavy"):
    for i in range(k):
        load_and_wait(f"{BASE}/{page}.html?t={i}&r={time.time()}")


def sc_tabs(n, R, raw):
    """switching to a tab with a live session vs one whose session was trimmed and must restore"""
    reset_tabs()
    open_tabs(6)
    live, cold, mains = [], [], []
    for i in range(n):
        # select the previous tab, which is live (within KEEP_SESSIONS)
        clear_log()
        sh(f"am broadcast -a {PKG}.BENCH --es cmd select --es arg {4 - i % 2} >/dev/null")
        t0, d = wait_mark("tab_select")
        t1, _ = wait_mark("cmd_done")
        (live if d.endswith("live") else cold).append(None)
        mains.append(t1 - t0)
    # a trimmed tab: index 0 has been dropped by now
    restores = []
    for i in range(n):
        cmd("select", "5")
        cmd("trim", "0")
        clear_log()
        sh(f"am broadcast -a {PKG}.BENCH --es cmd select --es arg {i % 3} >/dev/null")
        t0, d = wait_mark("tab_select")
        tid = d.split(" ")[0]
        try:
            _, _, _, ts = wait_load(lambda dd: dd.split(" ")[0] == tid, 60, t0)
            restores.append(ts - t0)
        except TimeoutError:
            restores.append(None)
    raw["tabs"] = [{"select_main_ms": a} for a in mains] + [{"restore_ms": r} for r in restores]
    R["tab_switch"] = {"select_main_p50_ms": statistics.median(mains), "select_main_max_ms": max(mains),
                       **{"restore_" + k: v for k, v in stats(restores).items()}}
    log("tabs", R["tab_switch"])


def sc_memory(R, raw):
    """idle footprint, ten heavy tabs, then close them all and check what is left behind"""
    reset_tabs()
    cmd("gc")
    time.sleep(8)
    idle, nproc = pss_kb()
    split = pss_split()
    log("idle split", split)
    raw["memory_split"] = split
    open_tabs(10)
    time.sleep(5)
    ten, nproc10 = pss_kb()
    st10 = cmd("stats")
    reset_tabs()
    cmd("gc")
    time.sleep(10)
    after, _ = pss_kb()
    rounds = []
    mp = main_pid()
    for r in range(4):
        open_tabs(6, "article")
        reset_tabs()
        cmd("gc")
        time.sleep(6)
        p, _ = pss_kb()
        st = cmd("stats")
        heap = int(re.search(r"heapKb=(\d+)", st).group(1))
        th, fds = threads_fds(mp)
        rounds.append({"pss_kb": p, "heap_kb": heap, "threads": th, "fds": fds})
        log("round", rounds[-1])
    raw["memory_rounds"] = rounds
    def slope(k):
        ys = [r[k] for r in rounds]
        xs = list(range(len(ys)))
        mx, my = statistics.mean(xs), statistics.mean(ys)
        return round(sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / sum((x - mx) ** 2 for x in xs), 1)
    R["memory_split"] = {k: v for k, v in split.items() if k != "tab_procs_kb"}
    R["memory"] = {"idle_pss_kb": idle, "idle_processes": nproc, "ten_tabs_pss_kb": ten, "ten_tabs_processes": nproc10,
                   "after_close_pss_kb": after, "leak_after_close_kb": after - idle,
                   "round_pss_slope_kb": slope("pss_kb"), "round_heap_slope_kb": slope("heap_kb"),
                   "round_thread_slope": slope("threads"), "round_fd_slope": slope("fds"),
                   "ten_tabs_live_sessions": int(re.search(r"live=(\d+)", st10).group(1))}
    log("memory", R["memory"])


def sc_containers(R, raw):
    """the memory scenario's ten heavy tabs, spread over three groups, each its own container"""
    reset_tabs()
    cmd("gc")
    time.sleep(8)
    idle, _ = pss_kb()
    loads = []
    for i in range(10):
        loads.append(load_and_wait(f"{BASE}/heavy.html?t={i}&r={time.time()}", group=f"g{i % 3}")[1])
    time.sleep(5)
    ten, n = pss_kb()
    reset_tabs()
    cmd("gc")
    time.sleep(10)
    after, _ = pss_kb()
    R["containers"] = {"idle_pss_kb": idle, "ten_tabs_pss_kb": ten, "ten_tabs_processes": n, "after_close_pss_kb": after,
                       "leak_after_close_kb": after - idle, "load_ms": stats(loads)}
    log("containers", R["containers"])


def sc_cpu(R, raw):
    """cpu and wakeups: idle on a static page, a busy page in a background tab, and the whole app in the background"""
    reset_tabs()
    load_and_wait(f"{BASE}/article.html?idle")
    time.sleep(3)
    fg_idle, fg_ctx = measure_cpu(30)
    fg_by = LAST["cpu_by"]
    load_and_wait(f"{BASE}/busy.html")
    time.sleep(2)
    busy_fg, _ = measure_cpu(15)
    # the switcher covers the page completely, so the page behind it shouldn't keep burning cpu
    cmd("overlay", "TABS")
    time.sleep(2)
    busy_covered, _ = measure_cpu(15)
    cmd("overlay", "NONE")
    load_and_wait(f"{BASE}/article.html?after-busy")
    time.sleep(3)
    bg_tab, bg_tab_ctx = measure_cpu(30)
    home()
    time.sleep(5)
    bg_app, bg_app_ctx = measure_cpu(60)
    bg_by = LAST["cpu_by"]
    raw["cpu_split"] = {"fg_idle": fg_by, "app_background": bg_by}
    log("cpu split", raw["cpu_split"])
    start_app()
    R["cpu"] = {"fg_idle_cpu_ms_per_min": fg_idle, "fg_idle_ctxsw_per_min": fg_ctx,
                "busy_page_fg_cpu_ms_per_min": busy_fg, "busy_page_covered_cpu_ms_per_min": busy_covered,
                "busy_tab_hidden_cpu_ms_per_min": bg_tab, "busy_tab_hidden_ctxsw_per_min": bg_tab_ctx,
                "app_background_cpu_ms_per_min": bg_app, "app_background_ctxsw_per_min": bg_app_ctx}
    log("cpu", R["cpu"])
    reset_tabs()


def swipe_up(dur=250):
    sh(f"input swipe 540 1800 540 600 {dur}")


def sc_scroll(R, raw):
    """scrolling a long page: frame times of franken's own ui, main thread cpu, and state saves to disk"""
    reset_tabs()
    load_and_wait(f"{BASE}/article.html?scroll")
    time.sleep(2)
    mp = main_pid()
    a = cpu_ticks().get(mp, 0)
    w0 = write_bytes(mp)
    clear_log()
    gfx_reset()
    for i in range(16):
        swipe_up()
        time.sleep(0.4)
    for i in range(4):
        sh("input swipe 540 600 540 1800 250")
        time.sleep(0.4)
    time.sleep(3)  # let the debounced save land
    g = gfx()
    b = cpu_ticks().get(mp, 0)
    saves = [d for e, t, d in marks() if e == "store_save"]
    R["scroll"] = {"main_cpu_ms": (b - a) * 10, "disk_write_kb": (write_bytes(mp) - w0) // 1024,
                   "state_saves": len(saves), "state_save_ms_total": sum(int(s.split()[0]) for s in saves),
                   "state_bytes": int(saves[-1].split()[1]) if saves else 0, **{"ui_" + k: v for k, v in g.items()}}
    log("scroll", R["scroll"])


def sc_ui(R, raw):
    """franken's own surfaces: tab switcher with ten tabs, the menu, and the address editor"""
    reset_tabs()
    open_tabs(10, "article")
    out = {}
    for name, on, off in (("switcher", ("overlay", "TABS"), ("overlay", "NONE")),
                          ("menu", ("overlay", "MENU"), ("overlay", "NONE")),
                          ("address", ("edit", "1"), ("edit", "0"))):
        gfx_reset()
        mp = main_pid()
        a = cpu_ticks().get(mp, 0)
        for i in range(6):
            cmd(*on)
            time.sleep(0.8)
            cmd(*off)
            time.sleep(0.8)
        if name == "switcher":
            cmd("overlay", "TABS")
            time.sleep(0.8)
            for i in range(4):
                swipe_up(300)
                time.sleep(0.4)
            cmd("overlay", "NONE")
        g = gfx()
        out.update({f"{name}_{k}": v for k, v in g.items() if k != "frames"})
        out[f"{name}_main_cpu_ms"] = (cpu_ticks().get(mp, 0) - a) * 10
    R["ui"] = out
    log("ui", out)
    reset_tabs()


def sc_storage(R, raw):
    st = cmd("stats")
    du = sh(f"du -sk /data/data/{PKG} /data/data/{PKG}/files /data/data/{PKG}/cache 2>/dev/null")
    sizes = [int(l.split()[0]) for l in du.splitlines() if l.strip()]
    R["storage"] = {"state_bytes": int(re.search(r"stateBytes=(\d+)", st).group(1)),
                    "data_dir_kb": sizes[0] if sizes else None, "cache_kb": sizes[2] if len(sizes) > 2 else None}


SCENARIOS = ["apk", "cold_start", "compiled", "warm_start", "cold_url", "cold_online", "page_load", "tabs", "memory", "containers", "cpu", "scroll", "ui", "storage", "online", "first_filter"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True)
    ap.add_argument("--tag", default="")
    ap.add_argument("--n", type=int, default=6)
    ap.add_argument("--only", default=",".join(s for s in SCENARIOS if s not in ("online", "cold_online", "first_filter")),
                    help="comma separated scenarios. first_filter reinstalls franken --n times, so it runs on its own")
    ap.add_argument("--no-install", action="store_true")
    ap.add_argument("--prefs", default="", help="extra gecko prefs for bench builds, a.b=1,c.d=false")
    a = ap.parse_args()
    only = a.only.split(",")
    first_filter = "first_filter" in only
    if first_filter and only != ["first_filter"]:
        ap.error("first_filter wipes franken before each page, so it can't share a run: --only first_filter")
    if first_filter and a.no_install:
        ap.error("first_filter needs a new install each time and would delete the data --no-install keeps")
    if first_filter and a.n < 1:
        ap.error("first_filter needs --n 1 or more")
    pages = os.path.join(os.environ.get("BENCH_PAGES", "/tmp/franken-bench-pages"))
    build_pages(pages)
    # adb root restarts adbd, which drops any reverse, so the pages are served after it
    adb("root")
    adb("wait-for-device")
    serve(pages)
    host = {"cores": os.cpu_count(), "load1_start": os.getloadavg()[0], "kernel": platform.release(),
            "device": sh("getprop ro.product.model").strip(), "android": sh("getprop ro.build.version.release").strip()}
    steal0 = steal()
    R, raw = {}, {}
    if "apk" in only:
        sc_apk(a.apk, R)
    PREFS[:] = [p.strip().replace("=", ": ", 1) for p in a.prefs.split(",") if p.strip()]
    host["prefs"] = PREFS
    if not first_filter:
        if not a.no_install:
            fresh_install(a.apk)
        stop_app()
        start_app()
        wait_ready(120)
    t_start = time.time()
    for name in only:
        if name == "apk":
            continue
        try:
            fn = {"cold_start": lambda: sc_cold_start(a.n, R, raw), "compiled": lambda: sc_compiled(a.n, R, raw), "warm_start": lambda: sc_warm_start(a.n, R, raw),
                  "cold_url": lambda: sc_cold_url(max(3, a.n // 2), R, raw), "cold_online": lambda: sc_cold_online(a.n, R, raw), "page_load": lambda: sc_page_load(a.n, R, raw),
                  "tabs": lambda: sc_tabs(a.n, R, raw), "memory": lambda: sc_memory(R, raw), "containers": lambda: sc_containers(R, raw), "cpu": lambda: sc_cpu(R, raw),
                  "scroll": lambda: sc_scroll(R, raw), "ui": lambda: sc_ui(R, raw), "storage": lambda: sc_storage(R, raw),
                  "online": lambda: sc_online(3, R, raw), "first_filter": lambda: sc_first_filter(a.n, R, raw, a.apk, pages)}[name]
            if name not in ("cold_start", "cold_url", "cold_online", "compiled", "first_filter"):
                if not main_pid():
                    start_app()
                    wait_ready(120)
            fn()
        except Exception as e:
            log(f"scenario {name} failed: {e!r}")
            R[name] = {"error": repr(e)}
    host["load1_end"] = os.getloadavg()[0]
    host["steal_ticks"] = steal() - steal0
    host["runtime_s"] = round(time.time() - t_start)
    print(json.dumps({"tag": a.tag, "apk": os.path.basename(a.apk), "timestamp": time.strftime("%Y-%m-%dT%H:%M:%S"),
                      "host": host, "scenarios": R, "raw": raw}, indent=1))
    if first_filter and R["first_filter"].get("first_page_filtered") != "yes":
        raise SystemExit(1)


if __name__ == "__main__":
    main()
