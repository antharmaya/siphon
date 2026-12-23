"""siphon — pull the video out of any page.

    siphon URL [URL...]              resolve + download the best stream
    siphon -F URL                    list what was found, download nothing
    siphon --browse URL              you drive Chrome, siphon catches every stream you play
    siphon 'blob:https://site/uuid'  (blob links are tab-local; opens browse mode at that site)
    siphon queue add URL...          add to the download queue (then: queue run -N 3)
    siphon doctor                    what works on this machine, and the fix for what doesn't
    siphon setup                     fetch missing tools (ffmpeg, deno, rclone, cloudflared), no sudo
    siphon setup browser             connect the browser extension to this siphon
    siphon setup engine              keep the engine (siphon serve) running in the background
    siphon app                       the desktop app (needs the [app] extra)
    siphon setup app [--autostart]   put the app in your launcher (and start it at login)
    siphon serve                     your private download box, reachable from your phone
    siphon cloud add gdrive          send downloads to your own cloud (then: --to gdrive:siphon)
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import signal
import sys
import time
from pathlib import Path
from urllib.parse import urlsplit

from rich.console import Console
from rich.markup import escape as esc
from rich.progress import BarColumn, DownloadColumn, Progress, TextColumn, TimeRemainingColumn, TransferSpeedColumn
from rich.prompt import Prompt
from rich.table import Table

from . import __version__, events, netcheck, paths, validate
from .download import DrmProtected, LocalNetworkRefused, download
from .listing import ITEMS_RE, look
from .models import Candidate, human_size
from .resolve import resolve
from .resolve.sniff import PROFILE_DIR, SniffOptions
from .ytdlp import DEFAULT_TEMPLATE, YtdlpConfig, YtdlpEngine, browser_spec

err = Console(stderr=True, highlight=False)


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="siphon", description="Pull the video out of any page.",
                                formatter_class=argparse.RawDescriptionHelpFormatter, epilog=__doc__)
    p.add_argument("urls", nargs="*", help="page, media, or blob: URLs (or 'doctor')")
    p.add_argument("-a", "--batch-file", help="file with one URL per line ('-' for stdin)")
    p.add_argument("-o", "--output", default=None, help="folder for this download (default: the one you chose, see `siphon setup folder`; else the one you are in)")
    p.add_argument("-t", "--template", default=DEFAULT_TEMPLATE, help="yt-dlp output template for extractor sites")
    p.add_argument("-f", "--format", help="yt-dlp format selector, e.g. 'bv*[height<=1080]+ba/b'")
    p.add_argument("-P", "--preset", choices=["best", "compat", "small", "archive"], default="best",
                   help="best: max quality (AV1/VP9 ok) · compat: H.264+AAC MP4, plays anywhere · "
                        "small: <=720p smallest · archive: best + metadata/chapters/subs/thumbnail/info.json")
    p.add_argument("-F", "--list", action="store_true", help="list candidates (and formats) without downloading")
    p.add_argument("-j", "--json", action="store_true", help="print candidates as JSON, download nothing")
    p.add_argument("-e", "--engine", choices=["auto", "direct", "ytdlp", "sniff"], default="auto",
                   help="resolver: auto tries direct -> yt-dlp -> browser sniff")
    p.add_argument("-s", "--sniff", action="store_true", help="skip yt-dlp, go straight to the browser sniffer")
    p.add_argument("-B", "--browse", action="store_true", help="open a visible Chrome; you play the video, siphon catches it")
    p.add_argument("--capture", choices=["auto", "force", "off"], default="auto",
                   help="record blob:/MediaSource video in-page. auto = only when no fetchable stream is found")
    p.add_argument("--all", action="store_true", help="download every usable candidate, not just the best")
    p.add_argument("-p", "--pick", action="store_true", help="choose which candidate to download")
    p.add_argument("-N", "--connections", type=int, default=8, help="parallel connections / fragments (default 8)")
    p.add_argument("--timeout", type=float, default=25, help="seconds to watch a page for media (default 25)")
    p.add_argument("--cookies-from-browser", metavar="BROWSER[:PROFILE]", help="use your browser's login (chrome, firefox, brave…)")
    p.add_argument("--cookies-optional", action="store_true", help=argparse.SUPPRESS)  # the browser button sets this
    p.add_argument("--cookies", metavar="FILE", help="Netscape cookies.txt")
    p.add_argument("--no-profile", action="store_true", help=f"don't use siphon's persistent browser profile ({PROFILE_DIR})")
    p.add_argument("--proxy", default=os.environ.get("SIPHON_PROXY"),
                   help="http/socks proxy URL, e.g. socks5h://127.0.0.1:1080 (env: SIPHON_PROXY)")
    p.add_argument("--proxy-domains", default=os.environ.get("SIPHON_PROXY_DOMAINS", ""),
                   help="only use the proxy for these comma-separated domains, e.g. one.example,two.example "
                        "(env: SIPHON_PROXY_DOMAINS; default: proxy everything)")
    p.add_argument("--no-netcheck", action="store_true", help="skip the ISP/geo-block diagnosis before resolving")
    p.add_argument("--impersonate", metavar="TARGET", help="yt-dlp TLS impersonation target, e.g. chrome")
    p.add_argument("-x", "--audio", action="store_true", help="audio only")
    p.add_argument("--from", dest="source", metavar="ADDRESS",
                   help="for a song its service plays only in its own app: where to take it from, or 'best' for the likeliest place")
    p.add_argument("--subs", action="store_true", help="download + embed subtitles (extractor sites)")
    p.add_argument("--sponsorblock", nargs="?", const="sponsor", metavar="CATS",
                   help="cut SponsorBlock segments (default: sponsor; or a comma list: sponsor,intro,outro,selfpromo,music_offtopic)")
    p.add_argument("--section", metavar="START-END",
                   help="download only this span, e.g. 1:30-2:45 or 30-90 (seconds); END blank = to the end")
    p.add_argument("-r", "--rate-limit", metavar="RATE", help="cap download speed, e.g. 2M or 500K")
    p.add_argument("--archive", metavar="FILE", help="download-archive file: skip anything already recorded in it")
    p.add_argument("--no-playlist", action="store_true", help="only the video, not the whole playlist")
    p.add_argument("--entries", action="store_true", help="list what's in a playlist, channel or album, without downloading")
    p.add_argument("--items", metavar="LIST", help="from a playlist, only these entries, e.g. 1,3,5-7 (numbers from --entries)")
    p.add_argument("--no-gallery", action="store_true", help="don't look for image posts (tweets, IG, ...): video only")
    p.add_argument("--gallery-all", action="store_true", help="for a profile/feed URL, download the whole thing (can be huge)")
    p.add_argument("--live-duration", type=float, metavar="SECONDS",
                   help="for live streams: record this many seconds (default: until the stream ends or Ctrl+C)")
    p.add_argument("--keep-ads", action="store_true", help="don't block ad/tracker domains while sniffing")
    p.add_argument("--to", metavar="REMOTE[:FOLDER]",
                   help="upload each file to your cloud (rclone remote), e.g. gdrive:siphon; 'cloud' = your default")
    p.add_argument("--keep", action="store_true", help="with --to: keep the local copy too")
    p.add_argument("--no-log", action="store_true", help="don't append provenance to <output>/siphon.jsonl")
    p.add_argument("--no-validate", action="store_true",
                   help="keep outputs that fail the media checks (HTML/JSON/playlist saved as media, empty or "
                        "init-only files, audio/compat mismatches); by default they are moved to .siphon-rejected/")
    p.add_argument("--progress-json", action="store_true",
                   help="write machine-readable events (JSON lines) to stdout; human output stays on stderr")
    p.add_argument("-q", "--quiet", action="store_true")
    p.add_argument("-v", "--verbose", action="store_true")
    p.add_argument("-V", "--version", action="version", version=f"siphon {__version__}")
    return p


def main(argv: list[str] | None = None) -> int:
    raw = list(sys.argv[1:] if argv is None else argv)
    paths.use_managed_bin()  # tools `siphon setup` fetched are found like any other
    if raw[:1] == ["queue"]:  # subcommands with their own flags — dispatch before argparse
        from .queue import main as queue_main
        return queue_main(raw[1:])
    if raw[:1] == ["setup"]:
        from .setup import setup_main
        return setup_main(raw[1:])
    if raw[:1] == ["serve"]:
        from .serve import main as serve_main
        return serve_main(raw[1:])
    if raw[:1] == ["app"]:
        from .app import main as app_main
        return app_main(raw[1:])
    if raw[:1] == ["cloud"]:
        from .cloud import main as cloud_main
        return cloud_main(raw[1:])
    args = build_parser().parse_args(argv)
    if args.urls[:1] == ["doctor"]:
        from .setup import doctor
        return doctor()

    urls = list(args.urls)
    if args.batch_file:
        src = sys.stdin if args.batch_file == "-" else open(args.batch_file)
        urls += [ln.strip() for ln in src if ln.strip() and not ln.lstrip().startswith(("#", ";"))]
    if not urls:
        build_parser().print_help()
        return 2

    if args.items and not ITEMS_RE.fullmatch(args.items):
        err.print("[red]✗ --items must look like 1,3,5-7[/]")
        return 2
    if args.progress_json:
        events.enable()
    if signal.getsignal(signal.SIGTERM) is signal.SIG_DFL:
        # `siphon serve` cancels a job with SIGTERM. Dying on it skips every finally: headless Chrome
        # (its own session) outlives us and temp dirs stay in the download folder. Unwind like Ctrl+C.
        signal.signal(signal.SIGTERM, _interrupt)
    if args.to:
        from .cloud import CloudError, split_target
        try:
            split_target(args.to)
        except CloudError as e:
            err.print(f"[red]✗ {esc(str(e))}[/]", soft_wrap=True)  # never split the fix command
            events.emit("error", message=str(e))
            events.emit("done", ok=False)
            return 2
    outdir = _outdir(args)
    if outdir is None:
        return 2
    sweep_stale_captures(outdir)
    log = (lambda m: None) if args.quiet or args.json else (lambda m: err.print(f"[dim]·[/] {esc(m)}"))
    if not (args.json or args.list or args.entries):
        from .setup import offer_core
        offer_core(sys.stdin.isatty() and not args.quiet and not args.progress_json, log)
    if args.cookies_optional and args.cookies_from_browser:
        # The extension names its browser so logins carry over. If that browser's cookies can't be
        # read (a profile somewhere unusual, a locked keyring), a public video must still download.
        from yt_dlp.cookies import extract_cookies_from_browser
        try:
            b, profile, keyring, container = browser_spec(args.cookies_from_browser)
            extract_cookies_from_browser(b, profile, keyring=keyring, container=container)
        except Exception as e:
            log(f"couldn't read {args.cookies_from_browser.split(':')[0]}'s cookies, continuing without your login: {str(e)[:160]}")
            args.cookies_from_browser = None
    ydl = YtdlpEngine(YtdlpConfig(
        outdir=outdir, template=args.template, format=args.format, connections=args.connections,
        cookies_file=args.cookies, cookies_from_browser=args.cookies_from_browser, proxy=args.proxy,
        impersonate=args.impersonate, no_playlist=args.no_playlist, items=args.items, gallery_all=args.gallery_all, live_duration=args.live_duration, preset=args.preset,
        sponsorblock=[c.strip() for c in (args.sponsorblock or "").split(",") if c.strip()],
        section=args.section, rate_limit=args.rate_limit, archive=args.archive, audio_only=args.audio, subs=args.subs,
        quiet=args.quiet or args.json, verbose=args.verbose,
    ))

    if args.entries:
        return show_entries(urls, args, ydl)

    args.proxy_base = args.proxy
    failures = 0
    all_json = []
    for url in urls:
        try:
            ok, data = run_one(url, args, ydl, outdir, log)
            all_json.extend(data)
            failures += 0 if ok else 1
        except LocalNetworkRefused as e:  # the link itself redirects inward: no other resolver may follow it
            events.emit("error", message=str(e))
            err.print(f"[red]✗ refused:[/] {esc(str(e))}")
            failures += 1
        except KeyboardInterrupt:
            err.print("[yellow]interrupted[/] — rerun the same command to resume")
            events.emit("error", message="interrupted")
            return 130
    if args.json:
        print(json.dumps(all_json, indent=2))
    events.emit("done", ok=not failures)
    return 1 if failures else 0


def _outdir(args) -> Path | None:
    """Where this run saves: what it was told, else the person's answer. Someone at the keyboard who was never asked is asked, once;
    a script never is, and saves where it runs. None when the chosen folder can't be used."""
    if args.output:
        return Path(args.output).expanduser()
    looks_only = args.json or args.list or args.entries
    where = paths.chosen_downloads()
    if where is None and not looks_only and not args.quiet and not args.progress_json and sys.stdin.isatty() and sys.stderr.isatty():
        from .setup import ask_folder
        where = ask_folder()
    if not where or where == paths.HERE:
        return Path(".")
    if looks_only:
        return Path(where)
    try:
        return paths.usable(where)
    except paths.FolderProblem as e:
        err.print(f"[red]✗[/] {esc(str(e))}. Plug it in, name one with [bold]-o[/], or choose another: [bold]siphon setup folder[/]")
        events.emit("error", message=f"{e}. Choose another folder: siphon setup folder")
        events.emit("done", ok=False)
        return None


def show_entries(urls: list[str], args, ydl: YtdlpEngine) -> int:
    """`--entries`: numbered titles and lengths, or the whole listing with --json."""
    looks, failures = [], 0
    for url in urls:
        try:
            d = look(url, ydl)
        except Exception as e:
            failures += 1
            err.print(f"[red]✗ {esc(str(e)[:300])}[/]")
            continue
        looks.append(d)
        if args.json:
            continue
        if d["kind"] == "single":
            print(f"one video: {d['title'] or url}")
            continue
        more = " (more on the site)" if d["truncated"] else ""
        print(f"{d['title'] or url}: {len(d['entries'])} entries{more}")
        for e in d["entries"]:
            s = int(e["duration"] or 0)
            length = f"{s // 3600}:{s // 60 % 60:02}:{s % 60:02}" if s else ""
            print(f"{e['index'] or '-':>5}  {length:>8}  {e['title'] or e['url']}")
    if args.json:
        print(json.dumps(looks, indent=2))
    return 1 if failures else 0


def _interrupt(*_) -> None:
    raise KeyboardInterrupt


def sweep_stale_captures(outdir: Path, max_age: float = 3600) -> None:
    """A killed run (Ctrl+C at the wrong moment, timeout, sleep) never reaches its cleanup;
    its recorded blob tracks and browser-fetch segments are useless after the fact. Drop any older than an hour."""
    try:
        for d in [*outdir.glob(".siphon-capture-*"), *outdir.glob(".siphon-bf-*")]:
            if d.is_dir() and time.time() - d.stat().st_mtime > max_age:
                shutil.rmtree(d, ignore_errors=True)
    except OSError:
        pass


def proxy_for(url: str, base: str | None, domains: str) -> str | None:
    """Route only the listed domains through the proxy, so a tunnel abroad isn't used for everything."""
    if not base:
        return None
    wanted = [d.strip().lower().lstrip(".") for d in domains.split(",") if d.strip()]
    host = (urlsplit(url).hostname or "").lower()
    if not wanted or any(host == d or host.endswith("." + d) for d in wanted):
        return base
    return None


def run_one(url: str, args, ydl: YtdlpEngine, outdir: Path, log) -> tuple[bool, list[dict]]:
    events.emit("resolving", url=url)
    engine = "sniff" if (args.sniff or args.browse) else args.engine
    page_url = url[5:] if url.startswith("blob:") else url
    args.proxy = proxy_for(page_url, args.proxy_base, args.proxy_domains)
    ydl.cfg.proxy = args.proxy
    if args.proxy:
        where = f"{urlsplit(args.proxy).hostname}:{urlsplit(args.proxy).port}"
        if not netcheck.proxy_alive(args.proxy):
            if args.json:
                return False, [{"page": url, "blocked": "proxy", "detail": f"proxy {where} not reachable"}]
            events.emit("error", message=f"proxy {where} isn't accepting connections")
            err.print(f"[red]✗ proxy {esc(where)} isn't accepting connections.[/] Is the tunnel up? "
                      f"(e.g. [bold]ssh -D {urlsplit(args.proxy).port} user@vm[/])")
            return False, []
        log(f"via proxy {urlsplit(args.proxy).scheme}://{where}")
    elif not args.no_netcheck:
        reach = netcheck.check(page_url)
        if not reach.ok:
            msg = f"✗ {reach.detail}\n  → {netcheck.advice(reach)}"
            events.emit("error", message=reach.detail, blocked=reach.layer)
            if args.json:
                return False, [{"page": url, "blocked": reach.layer, "detail": reach.detail}]
            err.print(f"[red]{esc(msg)}[/]")
            return False, []
    headed = args.browse
    if url.startswith("blob:"):
        origin = url[5:]
        parts = urlsplit(origin)
        url = f"{parts.scheme}://{parts.netloc}/"
        err.print("[yellow]blob: links only exist inside the tab that created them[/] — no tool can fetch one from "
                  f"outside. Opening [bold]{esc(url)}[/] in browse mode: go to the video, play it, close the window.")
        engine, headed = "sniff", True

    sopts = SniffOptions(
        timeout=args.timeout, headed=headed, cookies=_sniff_cookies(args, url, log),
        profile=None if args.no_profile else PROFILE_DIR, proxy=args.proxy, block_ads=not args.keep_ads,
        capture=args.capture, workdir=outdir / f".siphon-capture-{int(time.time())}", log=log,
    )
    if not args.json and not args.quiet:
        err.rule(f"[bold]{esc(url)}", style="dim")

    def on_found(c: Candidate) -> None:
        if headed and not args.json:
            err.print(f"  [green]caught[/] {esc(c.label())}  [dim]{esc(c.url[:110])}[/]")

    from .download.browserfetch import browser_fetch

    args.browser_fallback = lambda c, dest, progress: browser_fetch(c, dest, profile=sopts.profile, proxy=args.proxy,
                                                                    cookies=sopts.cookies, log=log, progress=progress)
    sopts.no_gallery = args.no_gallery
    res = resolve(url, engine, ydl, sopts, proxy=args.proxy, on_found=on_found, log=log)
    sniffs = [res]

    def fallback():
        """A matched extractor can still fail (site changed, pointer to nowhere). The browser
        sniffer is strictly more general, so give it one shot before giving up."""
        r = resolve(url, "sniff", ydl, sopts, proxy=args.proxy, on_found=on_found, log=log)
        sniffs.append(r)
        return r

    try:
        return act(url, res, args, ydl, outdir, fallback if engine == "auto" else None)
    finally:
        # Recorded blob tracks exist only to be muxed in this run; every exit path drops them.
        for r in sniffs:
            if r.sniffed and r.sniffed.workdir:
                shutil.rmtree(r.sniffed.workdir, ignore_errors=True)


def act(url: str, res, args, ydl: YtdlpEngine, outdir: Path, fallback=None) -> tuple[bool, list[dict]]:
    log = (lambda m: None) if args.quiet or args.json else (lambda m: err.print(f"[dim]·[/] {esc(m)}"))
    # What each resolver said and what was picked: the app shows this when a download fails.
    best = res.best
    events.emit("resolved", tried=[[n, o] for n, o in res.tried],
                chosen={"source": best.source, "kind": best.kind, "note": best.note} if best else None)
    if not args.json and not args.quiet:
        for name, outcome in res.tried:
            err.print(f"  [dim]{name:>6}[/] {esc(outcome)}")

    if args.json:
        out = []
        for c in res.candidates:
            d = {"page": url, **c.to_json()}
            if c.kind == "site" and (det := YtdlpEngine.details(c.info)):
                d["details"] = det
            elif c.kind == "gallery" and c.info:
                d["details"] = {"title": c.title, "images": c.info.get("count", 0) - c.info.get("videos", 0),
                                "videos": c.info.get("videos", 0)}
            elif c.kind == "album" and c.info:
                d["details"] = {"title": c.title, "items": c.info["count"], "videos": c.info["videos"], "cards": c.info["cards"][:200]}
            elif c.kind == "song" and c.info:
                d["details"] = {"title": c.title, "songs": c.info["count"], "said": c.info["said"]}
            out.append(d)
        return bool(res.candidates), out

    if not res.candidates:
        events.emit("error", message="no media found on the page")
        err.print("[red]✗ no media found.[/] Try [bold]--browse[/] (log in / click through), "
                  "[bold]--cookies-from-browser chrome[/], or a longer [bold]--timeout[/].")
        return False, []

    if not args.quiet or args.list:
        show_table(res.candidates)
    if args.list:
        site = next((c for c in res.candidates if c.kind == "site"), None)
        if site:
            try:
                ydl.list_formats(site)
            except Exception as e:
                err.print(f"[red]✗ couldn't list formats:[/] {esc(str(e)[:300])}")
                return False, []
        return True, []

    drm_only = all(c.drm for c in res.candidates)
    if drm_only:
        return _elsewhere(url, res.candidates[0], args, ydl, outdir, log)

    if (song := next((c for c in res.candidates if c.kind == "song"), None)) and song.info is not None:
        if not args.source:
            return _songs(url, song, args, ydl, outdir, log)
        song.info["from"] = args.source

    targets = choose(res.candidates, args)
    ok = True
    for c in targets:
        try:
            files = do_download(c, args, ydl, outdir, log)
        except DrmProtected as e:
            err.print(f"[red]✗ skipped DRM-protected stream ({esc(str(e))})[/]")
            ok = False
            continue
        except Exception as e:
            if "DRM" in str(e):
                return _elsewhere(url, c, args, ydl, outdir, log)
            if c.kind == "site" and fallback:
                log(f"that way didn't work ({str(e)[:120]}); trying the page in the browser")
                return act(url, fallback(), args, ydl, outdir, None)
            events.emit("error", message=f"{type(e).__name__}: {str(e)[:300]}")
            err.print(f"[red]✗ {type(e).__name__}:[/] {esc(str(e)[:300])}")
            ok = False
            continue
        if not getattr(args, "no_validate", False):
            check = validate.check_outputs(files, audio_only=args.audio or c.kind == "song", preset=args.preset,
                                           expect_images=_expects_images(c))
            if not check.ok:
                why = "; ".join(check.reasons)
                moved = validate.quarantine(files, outdir)
                log(f"only a piece came ({why}); put aside in {validate.REJECTED_DIR}/ ({len(moved)} file(s))")
                if c.kind == "site" and fallback:
                    log("trying the page in the browser")
                    return act(url, fallback(), args, ydl, outdir, None)
                # The page held more than one thing: the next likeliest may be the whole video.
                rest = [x for x in res.candidates if x is not c and not x.drm]
                if rest and len(targets) == 1 and getattr(args, "_tries", 0) < 3:
                    args._tries = getattr(args, "_tries", 0) + 1
                    log("trying the next one the page has")
                    res.candidates = rest
                    return act(url, res, args, ydl, outdir, fallback)
                events.emit("error", message=f"Only a piece of it came. Playing it once with --browse usually gets the whole ({why})")
                err.print("[red]✗[/] Only a piece of it came. [bold]--browse[/] and playing it once usually gets the whole.")
                ok = False
                continue
            for w in check.warnings:
                err.print(f"[yellow]![/] {esc(w)}")
        for f in files:
            err.print(f"[green]✓[/] {esc(str(f))}  [dim]{human_size(f.stat().st_size) if f.exists() else ''}[/]")
            if not f.exists():
                continue
            events.emit("saved", file=str(f.resolve()), bytes=f.stat().st_size)
            remote = None
            if args.to:
                remote = send_to_cloud(f, args)
                if remote is None:
                    ok = False
            if not args.no_log:
                provenance(outdir, url, c, f, uploaded_to=remote)  # hashed while the file is still here
            if remote and not args.keep:
                f.unlink(missing_ok=True)
    return ok, []


def _elsewhere(url: str, c: Candidate, args, ydl: YtdlpEngine, outdir: Path, log) -> tuple[bool, list[dict]]:
    """It only plays on its own site: the same video, pointed at where it is open."""
    from .resolve import elsewhere

    title, seconds = c.title or (c.info or {}).get("title"), (c.info or {}).get("duration")
    log("this one only plays on its own site; looking where else it is")
    twin = None if "youtu" in url else elsewhere.find(title, seconds)
    if not twin:
        events.emit("error", message="This one only plays on its own site, and no open copy turned up")
        err.print("[red]✗[/] This one only plays on its own site, and no open copy turned up.")
        return False, []
    place = {"url": twin["url"], "title": twin.get("title") or title, "by": twin.get("channel"), "seconds": twin.get("duration"), "whole": True, "here": True}
    return _point(url, title, "This one only plays on its own site.", [place], args, ydl, outdir)


def _songs(url: str, c: Candidate, args, ydl: YtdlpEngine, outdir: Path, log) -> tuple[bool, list[dict]]:
    """Songs a service plays only in its own app: why, and where else they are."""
    from .resolve import songs

    info = c.info or {}
    if len(info["songs"]) > 1:
        n = len(info["songs"])
        some = f"These {n} songs only play" if n >= info["said"] else f"These songs (the first {n} of {info['said']} are shown) only play"
        first = songs.offers(info["songs"][0], ydl, args.proxy)
        return _point(url, c.title, f"{some} in their own app.", [{"here": bool(first and first[0]["here"]), "url": "best", "title": f"All {n} songs", "by": "Each from its artist where there is one"}], args, ydl, outdir)
    log("it only plays in its own app; looking where else it is")
    there = songs.offers(info["songs"][0], ydl, args.proxy)
    if not there:
        events.emit("error", message="This one only plays in its own app, and no open copy turned up")
        err.print("[red]✗[/] This one only plays in its own app, and no open copy turned up.")
        return False, []
    return _point(url, c.title, "This song only plays in its own app.", there, args, ydl, outdir)


def _point(url: str, title: str | None, why: str, places: list[dict], args, ydl: YtdlpEngine, outdir: Path) -> tuple[bool, list[dict]]:
    """Says why a link can't give its file and where the same thing is. Nothing comes from there until the person picks it."""
    events.emit("elsewhere", why=why, title=title, places=places)
    events.emit("error", message=f"{why} The same is open elsewhere.")
    err.print(f"{esc(why)} The same is here:")
    for n, p in enumerate(places, 1):
        long = f", {int(p['seconds'] // 60)}:{int(p['seconds'] % 60):02d}" if p.get("seconds") else ""
        err.print(f"  [bold]{n}[/] {esc(p['title'] or '')}  [dim]{esc(p.get('by') or '')}{long}{'  ' + esc(p['url']) if p['url'] != 'best' else ''}[/]")
    if events.enabled() or not sys.stdin.isatty():
        err.print(f"To take one: siphon --from {'best' if places[0]['url'] == 'best' else 'ADDRESS'} {esc(url)}")
        return False, []
    said = Prompt.ask("Which one? (Enter for none)", default="", show_default=False, console=err).strip()
    if not said.isdigit() or not 1 <= int(said) <= len(places):
        return False, []
    args.source = places[int(said) - 1]["url"]
    if places[int(said) - 1].get("whole"):
        url, args.source = args.source, None
    return run_one(url, args, ydl, outdir, lambda m: err.print(f"[dim]·[/] {esc(m)}"))


def _expects_images(c: Candidate) -> bool:
    """An image post: photos were found. (A gallery that is only a video expects none.)"""
    if c.kind != "gallery" or not c.info:
        return False
    return (c.info.get("count", 0) - c.info.get("videos", 0)) > 0


def choose(cands: list[Candidate], args) -> list[Candidate]:
    usable = [c for c in cands if not c.drm]
    if args.all:
        # One per distinct stream: skip renditions when their master is present.
        has_master = any(c.is_master for c in usable)
        return [c for c in usable if not (c.kind == "hls" and has_master and not c.is_master) and c.score >= 20]
    if args.pick and sys.stdin.isatty():
        i = Prompt.ask("download which #", default="1", console=err)
        idx = [int(x) - 1 for x in i.replace(",", " ").split() if x.isdigit()]
        return [cands[j] for j in idx if 0 <= j < len(cands) and not cands[j].drm]
    return [max(usable, key=lambda c: c.score)]


def do_download(c: Candidate, args, ydl: YtdlpEngine, outdir: Path, log) -> list[Path]:
    fb = getattr(args, "browser_fallback", None)
    if c.kind != "file" or args.quiet or events.enabled():
        cb = events.progress if events.enabled() else None
        return download(c, outdir, ydl, args.connections, args.proxy, progress=cb, log=log, browser_fallback=fb)
    with Progress(TextColumn("[bold]{task.description}"), BarColumn(), DownloadColumn(), TransferSpeedColumn(),
                  TimeRemainingColumn(), console=err, transient=True) as prog:
        task = prog.add_task(f"{args.connections}×", total=c.size)

        def update(done: int, total: int | None) -> None:
            prog.update(task, completed=done, total=total)

        return download(c, outdir, ydl, args.connections, args.proxy, progress=update, log=log, browser_fallback=fb)


def show_table(cands: list[Candidate]) -> None:
    # Candidates from one page share a title: print it once instead of on every row.
    titles = {c.title for c in cands if c.title}
    shared = len(titles) == 1
    if shared:
        err.print(f"[bold]{esc(next(iter(titles)))}[/]")
    t = Table(show_header=True, header_style="bold", box=None, pad_edge=False)
    t.add_column("#", no_wrap=True)
    t.add_column("kind", no_wrap=True, min_width=6)
    t.add_column("via", no_wrap=True)
    t.add_column("size", no_wrap=True, justify="right")
    t.add_column("note", overflow="ellipsis", no_wrap=True, max_width=26)
    t.add_column("url", overflow="fold", ratio=1)
    for i, c in enumerate(cands, 1):
        kind = c.kind + (" master" if c.is_master else "")
        if c.drm:
            kind = f"[red]{kind} DRM[/]"
        note = c.note or (c.mime or "")
        if not shared and c.title:
            note = f"{c.title} · {note}"
        t.add_row(str(i), kind, c.source, human_size(c.size) if c.size else "", f"[dim]{esc(note)}[/]",
                  f"[dim]{esc(c.url[:160])}[/]")
    err.print(t)


def send_to_cloud(f: Path, args) -> str | None:
    """Upload one saved file; returns the remote path, or None after reporting the failure."""
    from .cloud import CloudError, upload

    events.emit("uploading", file=str(f.resolve()), to=args.to)
    if not args.quiet and not events.enabled():
        err.print(f"[dim]·[/] uploading to {esc(args.to)}…")
    try:
        dest = upload(f, args.to, keep=True, progress=events.progress if events.enabled() else None)
    except CloudError as e:
        events.emit("error", message=str(e))
        err.print(f"[red]✗ {esc(str(e))}[/] (kept the local copy)", soft_wrap=True)
        return None
    events.emit("uploaded", file=str(f.resolve()), remote=dest, kept=args.keep)
    err.print(f"[green]☁[/] {esc(dest)}")
    return dest


def provenance(outdir: Path, page: str, c: Candidate, f: Path, uploaded_to: str | None = None) -> None:
    """Research-grade record: where every file came from, when, and its hash."""
    h = hashlib.sha256()
    with open(f, "rb") as fh:
        for block in iter(lambda: fh.read(1 << 20), b""):
            h.update(block)
    rec = {"ts": time.strftime("%Y-%m-%dT%H:%M:%S%z"), "page": page, "media": c.url if c.kind != "capture" else None,
           "kind": c.kind, "via": c.source, "title": c.title, "file": f.name, "bytes": f.stat().st_size,
           "sha256": h.hexdigest(), "note": c.note or None}
    if uploaded_to:
        rec["uploaded_to"] = uploaded_to
    with open(outdir / "siphon.jsonl", "a") as fh:
        fh.write(json.dumps(rec, ensure_ascii=False) + "\n")


def _site(host: str) -> str:
    parts = host.split(".")
    if len(parts) >= 3 and len(parts[-2]) <= 3 and len(parts[-1]) == 2:  # example.co.in / bbc.co.uk
        return ".".join(parts[-3:])
    return ".".join(parts[-2:])


def _sniff_cookies(args, url: str, log) -> list[dict]:
    """Load your real browser's cookies for THIS site only into the sniffer's browser."""
    if not args.cookies_from_browser and not args.cookies:
        return []
    from http.cookiejar import MozillaCookieJar

    from yt_dlp.cookies import extract_cookies_from_browser

    try:
        if args.cookies_from_browser:
            b, profile, keyring, container = browser_spec(args.cookies_from_browser)
            jar = extract_cookies_from_browser(b, profile, keyring=keyring, container=container)
        else:
            jar = MozillaCookieJar(args.cookies)
            jar.load(ignore_discard=True, ignore_expires=True)
    except Exception as e:
        log(f"could not read cookies: {e}")
        return []
    site = _site(urlsplit(url).hostname or "")
    out = []
    for ck in jar:
        if not ck.domain.lstrip(".").endswith(site):
            continue
        d = {"name": ck.name, "value": ck.value or "", "domain": ck.domain, "path": ck.path or "/",
             "secure": bool(ck.secure), "httpOnly": bool(ck.has_nonstandard_attr("HttpOnly"))}
        if ck.expires:
            d["expires"] = float(ck.expires)
        out.append(d)
    log(f"loaded {len(out)} cookies for {site}")
    return out
