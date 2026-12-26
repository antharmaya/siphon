#!/usr/bin/env python3
"""Measure Siphon on a real phone: a list of links goes in, the app takes each one as a single tap would, numbers come out.

    python scripts/phone_bench.py                                  # the public list, on the phone adb sees
    python scripts/phone_bench.py --corpus ~/links.toml            # your own list, or plain text with a link a line
    python scripts/phone_bench.py --read shared.txt                # results someone shared from the test app
    python scripts/phone_bench.py --against old.jsonl new.jsonl    # what got better, what got worse

Needs the test app (android: ./gradlew assembleDebug), which sits beside Siphon and has a page of its own. The numbers
answer: does it get the thing, how long until something shows, is what the screen says so, does the app stay open.
A corpus is the TOML of eval_corpus.py; besides its fields a link may say fails = "a word from the reason" when it can't be
had, pick = 1 for one file of a torrent, and limit = 300 for more seconds. Private links stay out of the repo.
"""

from __future__ import annotations

import argparse
import json
import statistics
import subprocess
import sys
import time
import tomllib
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = "com.antharmaya.siphon.debug"
PAGE = f"{APP}/com.antharmaya.siphon.bench.BenchActivity"
THERE = f"/sdcard/Android/data/{APP}/files/bench"
APK = ROOT / "android/app/build/outputs/apk/debug/app-arm64-v8a-debug.apk"
GOOD = {"got_it", "refused_rightly"}
FIELDS = {"url", "kind", "expect", "fails", "audio", "section", "live", "pick", "limit", "keep", "leave"}


def load(path: Path) -> list[dict]:
    """The links of a list, TOML or plain text, as the phone reads them."""
    text = path.read_text(encoding="utf-8")
    if path.suffix != ".toml":
        return [{"url": w} for line in text.splitlines() for w in line.split() if w.startswith(("http://", "https://", "magnet:"))]
    return [{k: v for k, v in raw.items() if k in FIELDS} for raw in tomllib.loads(text).get("link", [])]


def results(text: str) -> tuple[dict, list[dict]]:
    """The phone and its results, from lines of JSON with anything else around them."""
    phone, out = {}, {}
    for line in text.splitlines():
        if not line.strip().startswith("{"):
            continue
        try:
            d = json.loads(line)
        except ValueError:
            continue
        if "outcome" in d:
            out[d["n"]] = d
        elif "phone" in d:
            phone = d
    return phone, [out[n] for n in sorted(out)]


def _middle(xs: list[float]) -> float | None:
    return statistics.median(xs) if xs else None


def _worst(xs: list[float]) -> float | None:
    """The time nine in ten stay under."""
    return sorted(xs)[max(0, -(-len(xs) * 9 // 10) - 1)] if xs else None


def measure(rs: list[dict]) -> dict:
    def s(key: str) -> list[float]:
        return [r[key] / 1000 for r in rs if r.get(key) is not None]
    moved = [r["netBytes"] / r["bytes"] for r in rs if r.get("bytes", 0) > 1_000_000 and r.get("netBytes")]
    return {
        "links": len(rs), "right": sum(r["outcome"] in GOOD for r in rs),
        "look": _middle(s("lookMs")), "look_worst": _worst(s("lookMs")),
        "byte": _middle(s("byteMs")), "byte_worst": _worst(s("byteMs")),
        "done": _middle(s("doneMs")), "still": _worst(s("stillMs")),
        "untrue": sum(bool(r.get("untrue")) for r in rs), "closed": sum(r["outcome"] == "app_closed" for r in rs),
        "door": sum(r["outcome"] == "asked_sign_in" for r in rs), "extra": _middle(moved),
    }


def _n(x: float | None) -> str:
    return "-" if x is None else f"{x:.1f}"


def table(phone: dict, rs: list[dict]) -> str:
    kinds = defaultdict(list)
    for r in rs:
        kinds[r["link"].get("kind", "mine")].append(r)
    out = [f"{phone.get('phone', 'a phone')}, Android {phone.get('android', '?')}, Siphon {phone.get('app', '?')}, "
           f"on {', '.join(sorted({r.get('net', '?') for r in rs})) or '?'}", "",
           f"{'':18}{'right':>8}{'look s':>13}{'1st byte s':>13}{'done s':>8}{'still s':>9}{'untrue':>8}{'closed':>8}{'door':>6}"]
    for name, part in [*sorted(kinds.items()), ("all", rs)]:
        m = measure(part)
        out.append(f"{name:18}{str(m['right']) + '/' + str(m['links']):>8}{_n(m['look']) + '/' + _n(m['look_worst']):>13}"
                   f"{_n(m['byte']) + '/' + _n(m['byte_worst']):>13}{_n(m['done']):>8}{_n(m['still']):>9}{m['untrue']:>8}{m['closed']:>8}{m['door']:>6}")
    out += ["", "look and first byte: the middle one / what nine in ten stay under. still: the longest nothing changed on the screen."]
    if bad := [r for r in rs if r["outcome"] not in GOOD or r.get("untrue")]:
        out += ["", "To look at:"]
        for r in bad:
            why = "; ".join(filter(None, [r.get("reason", ""), *r.get("untrue", [])])) or r.get("error", "").splitlines()[0:1]
            out.append(f"  {r['n']:>3} {r['outcome']:16} {r['link'].get('kind', 'mine'):16} {why if isinstance(why, str) else ''.join(why)}"[:200])
    return "\n".join(out)


def against(old: list[dict], new: list[dict]) -> str:
    """Link by link: only what is in both counts."""
    was, now = ({r["link"]["url"]: r for r in rs} for rs in (old, new))
    both = [u for u in now if u in was]
    a, b = measure([was[u] for u in both]), measure([now[u] for u in both])
    out = [f"{len(both)} links in both", f"{'':14}{'before':>9}{'now':>9}"]
    out += [f"{k:14}{_n(a[k]) if isinstance(a[k], float) or a[k] is None else a[k]:>9}{_n(b[k]) if isinstance(b[k], float) or b[k] is None else b[k]:>9}"
            for k in ("right", "look", "look_worst", "byte", "byte_worst", "done", "still", "untrue", "closed", "door", "extra")]
    for word, was_good in (("lost", True), ("won", False)):
        for u in both:
            if (was[u]["outcome"] in GOOD) is was_good and (now[u]["outcome"] in GOOD) is not was_good:
                out.append(f"  {word}: {was[u]['outcome']} -> {now[u]['outcome']}  {now[u].get('reason', '')[:90]}  [{now[u]['link'].get('kind', 'mine')}]")
    return "\n".join(out)


def adb(*args: str, ok: bool = True, wait: int = 120) -> str:
    """One adb command. An emulator can stop answering in the middle of one; then it is the phone, not the app."""
    try:
        r = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=wait)
    except subprocess.TimeoutExpired:
        if ok:
            sys.exit(f"adb {args[0]}: no answer in {wait} s. THE PHONE WENT AWAY; this says nothing about the app")
        return ""
    if ok and r.returncode:
        sys.exit(f"adb {args[0]}: {(r.stderr or r.stdout).strip()}")
    return r.stdout


def phone_here(wait: int = 120) -> bool:
    """Whether the phone still answers. An emulator that drops off is brought back once; a gone phone is not the app closing."""
    def answers() -> bool:
        try:
            return subprocess.run(["adb", "shell", "true"], capture_output=True, timeout=30).returncode == 0
        except subprocess.TimeoutExpired:
            return False

    if answers():
        return True
    print("the phone stopped answering; reaching it again", file=sys.stderr)
    try:
        subprocess.run(["adb", "reconnect", "offline"], capture_output=True, timeout=30)
    except subprocess.TimeoutExpired:
        pass
    try:
        subprocess.run(["adb", "wait-for-device"], capture_output=True, timeout=wait)
    except subprocess.TimeoutExpired:
        return False
    return answers()


def run(links: list[dict], apk: Path | None, within: int | None = None) -> str:
    """
    Runs the list on the phone, starting the app again when it went down, and gives back what it wrote. With [within]
    seconds, it stops there and gives back what came so far, rather than run past a test machine's own limit.
    """
    adb("wait-for-device")
    if apk:
        print("putting the test app on the phone…", file=sys.stderr)
        # The walk before may have put this very app on already; an install that never returns is the emulator's.
        try:
            r = subprocess.run(["adb", "install", "-r", "-g", str(apk)], capture_output=True, text=True, timeout=300)
            if r.returncode:
                sys.exit(f"adb install: {(r.stderr or r.stdout).strip()}")
        except subprocess.TimeoutExpired:
            if not phone_here() or f"package:{APP}" not in adb("shell", "pm", "list", "packages", APP, ok=False):
                sys.exit("adb install: no answer in 300 s, and the app is not on the phone. THE PHONE WENT AWAY")
            print("the install did not answer; the app already on the phone is used", file=sys.stderr)
    adb("shell", "am", "force-stop", APP)
    adb("shell", "mkdir", "-p", THERE)
    tmp = Path.home() / ".cache/siphon-phone-links.txt"
    tmp.parent.mkdir(parents=True, exist_ok=True)
    tmp.write_text("\n".join(json.dumps(x, ensure_ascii=False) for x in links))
    adb("push", str(tmp), f"{THERE}/links.txt")
    adb("shell", "rm", "-f", f"{THERE}/done", f"{THERE}/results.jsonl")
    adb("shell", "chmod", "-R", "777", THERE, ok=False)  # made from here, it belongs to adb, and a freshly put app may not look in
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", ok=False)
    adb("shell", "am", "start", "-W", "-n", PAGE, "--es", "run", "fresh")
    end, said, falls = time.monotonic() + sum(x.get("limit", 240) + 130 for x in links), 0, 0
    if within:
        end = min(end, time.monotonic() + within)
    print(f"0 of {len(links)}", file=sys.stderr)
    while time.monotonic() < end:
        time.sleep(5)
        if not phone_here():
            print("THE PHONE WENT AWAY: what came before is kept, the rest wasn't tried", file=sys.stderr)
            break
        if "done" in adb("shell", "ls", THERE, ok=False).split():
            break
        n = len(results(adb("shell", "cat", f"{THERE}/results.jsonl", ok=False))[1])
        if n != said:
            said = n
            print(f"{n} of {len(links)}", file=sys.stderr)
        if not adb("shell", "pidof", APP, ok=False).strip():
            falls += 1
            if falls > len(links) + 3:
                break
            print("the app closed; starting it again", file=sys.stderr)
            adb("shell", "am", "start", "-W", "-n", PAGE, "--es", "run", "on")
    else:
        print(f"OUT OF TIME after {said} of {len(links)}: what came is kept, the rest wasn't tried", file=sys.stderr)
    return adb("shell", "cat", f"{THERE}/phone.json", ok=False) + "\n" + adb("shell", "cat", f"{THERE}/results.jsonl", ok=False)


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--corpus", type=Path, action="append", help="a list of links; may be given more than once")
    p.add_argument("--read", type=Path, help="show results from a file")
    p.add_argument("--against", type=Path, nargs=2, metavar=("OLD", "NEW"), help="compare two runs")
    p.add_argument("--apk", type=Path, default=APK, help="the test app")
    p.add_argument("--no-install", action="store_true", help="the test app is on the phone already")
    p.add_argument("--within", type=int, help="stop after this many seconds and show what came")
    p.add_argument("--out", type=Path, default=Path.home() / ".cache/siphon-bench", help="folder for the results (not in the repo)")
    a = p.parse_args()
    if a.against:
        print(against(*(results(f.read_text())[1] for f in a.against)))
        return 0
    if a.read:
        print(table(*results(a.read.read_text())))
        return 0
    links = [x for f in (a.corpus or [ROOT / "eval/public-corpus.toml", ROOT / "eval/public-phone.toml"]) for x in load(f)]
    text = run(links, None if a.no_install else a.apk, a.within)
    a.out.mkdir(parents=True, exist_ok=True)
    kept = a.out / f"{time.strftime('%Y-%m-%d-%H%M')}.jsonl"
    kept.write_text(text)
    print(table(*results(text)))
    print(f"\nkept in {kept}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
