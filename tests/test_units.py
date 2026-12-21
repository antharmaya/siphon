import asyncio
import base64
import hashlib

import pytest

from siphon.download.segmented import SegmentedDownloader
from siphon.media import canonical, classify, is_ad, is_segment, manifest_drm, safe_filename
from siphon.resolve.capture import CaptureSink


@pytest.mark.parametrize("url,ct,kind", [
    ("https://x.com/a/master.m3u8?tok=1", None, "hls"),
    ("https://x.com/play", "application/vnd.apple.mpegurl", "hls"),
    ("https://x.com/manifest.mpd", None, "dash"),
    ("https://x.com/v.mp4", None, "file"),
    ("https://x.com/stream", "video/mp4", "file"),
    ("https://x.com/seg_001.ts", "video/mp2t", None),
    ("https://x.com/chunk.m4s", None, None),
    ("https://x.com/page.html", "text/html", None),
    ("blob:https://x.com/uuid", None, None),
])
def test_classify(url, ct, kind):
    assert classify(url, ct) == kind


def test_segments_ads_canonical():
    assert is_segment("https://cdn/x/segment-12.mp4")
    assert is_segment("https://cdn/x/init.mp4")
    assert not is_segment("https://cdn/x/movie.mp4")
    assert is_ad("https://pubads.g.doubleclick.net/x.mp4")
    assert canonical("https://v.fbcdn.net/v.mp4?bytestart=0&byteend=999&oh=abc") == "https://v.fbcdn.net/v.mp4?oh=abc"


def test_drm_detection_distinguishes_aes128():
    clear = '#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI="k.key"\n'
    fairplay = '#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://abc",KEYFORMAT="com.apple.streamingkeydelivery"\n'
    widevine = '<MPD><ContentProtection schemeIdUri="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"/></MPD>'
    assert manifest_drm(clear, "hls") is None
    assert manifest_drm(fairplay, "hls") == "fairplay"
    assert manifest_drm(widevine, "dash") == "widevine"


def test_safe_filename():
    assert safe_filename('a/b:c*?"<>|d') == "a b c d"
    assert len(safe_filename("é" * 500).encode()) <= 180


def test_capture_sink_reorders(tmp_path):
    s = CaptureSink(tmp_path)
    for seq, piece in [(1, b"BB"), (0, b"AA"), (3, b"DD"), (2, b"CC")]:
        s.chunk("t1", "video/mp4", "mse", seq, base64.b64encode(piece).decode())
    t = s.tracks["t1"]
    assert t.path.read_bytes() == b"AABBCCDD" and t.bytes == 8 and t.path.suffix == ".mp4"


def _sha(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()


def test_segmented_download_matches(site, tmp_path):
    dest = tmp_path / "big.bin"
    SegmentedDownloader(connections=8).download(f"{site['base']}/big.bin", dest)
    assert _sha(dest) == _sha(site["root"] / "big.bin")
    assert not (tmp_path / "big.bin.part").exists() and not (tmp_path / "big.bin.part.json").exists()


def test_segmented_resume_after_interrupt(site, tmp_path):
    dest = tmp_path / "big.bin"

    class Stop(Exception):
        pass

    def bail(done, total):
        if done > 6 << 20:
            raise Stop()

    with pytest.raises(Stop):
        SegmentedDownloader(connections=4, progress=bail).download(f"{site['base']}/big.bin", dest)
    state = tmp_path / "big.bin.part.json"
    assert state.exists(), "checkpoint must survive an interrupt"
    seen = []
    SegmentedDownloader(connections=4, progress=lambda d, t: seen.append(d)).download(f"{site['base']}/big.bin", dest)
    assert _sha(dest) == _sha(site["root"] / "big.bin")
    assert seen[0] > 0, "resume must start from the checkpoint, not zero"


def test_work_stealing_splits_slow_segment(site, tmp_path):
    handler = site["server"].RequestHandlerClass
    handler.slow_first_range = True
    try:
        dl = SegmentedDownloader(connections=4, min_split=256 << 10, adaptive=False)
        seen_segments = []
        orig = dl._save_state
        dl._save_state = lambda part, probe, segs: (seen_segments.append(len(segs)), orig(part, probe, segs))
        dest = tmp_path / "big.bin"
        dl.download(f"{site['base']}/big.bin", dest)
    finally:
        handler.slow_first_range = False
    assert _sha(dest) == _sha(site["root"] / "big.bin")
    assert max(seen_segments) > 4, "idle workers should have stolen the slow segment's tail"


def test_adaptive_grows_when_each_connection_is_capped(site, tmp_path):
    handler = site["server"].RequestHandlerClass
    handler.throttle_all = True  # every connection capped (~1.3 MB/s): parallelism should pay
    try:
        dl = SegmentedDownloader(connections=8, min_split=256 << 10, window=0.5)
        dest = tmp_path / "big.bin"
        dl.download(f"{site['base']}/big.bin", dest)
    finally:
        handler.throttle_all = False
    assert _sha(dest) == _sha(site["root"] / "big.bin")
    # Starts at 1; growth is bounded by the steal floor (~3s of transfer per steal), so on a
    # 24 MB file it tops out around 4. The point is that it grew; the never-grow mutant stays at 1.
    assert dl.peak_workers >= 3, dl.peak_workers


def test_console_output_keeps_brackets(capsys):
    from siphon.cli import err, esc

    with err.capture() as cap:
        err.print(f"[green]✓[/] {esc('/x/Me at the zoo [jNQXAC9IVRw].mkv')}")
    assert "[jNQXAC9IVRw]" in cap.get()


def test_iab_banner_paths_are_ads():
    assert is_ad("https://static.a-ads.com/a-ads-video-banners/162/300x250")
    assert is_ad("https://cdn.example.com/creative/banner_728x90.mp4")
    assert not is_ad("https://cdn.example.com/videos/1300x2500/clip.mp4")
    assert is_ad("https://cdn.secrets.ai/ads/creatives/06c0726d.mp4")
    assert not is_ad("https://cdn.example.com/uploads/adsorption-lecture.mp4")
    assert not is_ad("https://cdn.example.com/roads/drive.mp4")


def test_geofence_signatures():
    from siphon.netcheck import geofence_reason

    assert geofence_reason("https://www.tiktok.com/in/about")
    assert geofence_reason("https://example.com/geo-blocked?from=IN")
    assert geofence_reason("https://www.tiktok.com/@khaby.lame") is None


def test_proxy_routing_per_domain():
    from siphon.cli import proxy_for

    p = "socks5h://127.0.0.1:1080"
    assert proxy_for("https://www.tiktok.com/@x", p, "tiktok.com") == p
    assert proxy_for("https://youtube.com/watch?v=1", p, "tiktok.com") is None
    assert proxy_for("https://youtube.com/watch?v=1", p, "") == p
    assert proxy_for("https://nottiktok.com/", p, "tiktok.com") is None
    assert proxy_for("https://x.com/", None, "") is None


def test_netcheck_respects_port_and_skips_local(site):
    from siphon.netcheck import check

    # Fixture server: plain http on a random port. Hard-coding 443 made this "unreachable".
    assert check(f"{site['base']}/late.html").ok
    assert check("http://192.168.1.20:8096/web/").ok  # LAN media server: never judged by public DNS


def test_pick_richest_prefers_higher_bitrate_response():
    from siphon.ytdlp import pick_richest

    lo = {"requested_formats": [{"format_id": "398", "tbr": 374}, {"format_id": "251", "tbr": 123}]}
    hi = {"requested_formats": [{"format_id": "398", "tbr": 711}, {"format_id": "251", "tbr": 123}]}
    assert pick_richest([lo, hi, lo]) is hi
    assert pick_richest([{"tbr": 500}]) == {"tbr": 500}  # single progressive format


def test_sweep_stale_captures(tmp_path):
    import os
    import time

    from siphon.cli import sweep_stale_captures

    old, new, bf = tmp_path / ".siphon-capture-1", tmp_path / ".siphon-capture-2", tmp_path / ".siphon-bf-x"
    old.mkdir()
    new.mkdir()
    bf.mkdir()
    for d in (old, bf):
        os.utime(d, (time.time() - 7200, time.time() - 7200))
    sweep_stale_captures(tmp_path)
    assert not old.exists() and not bf.exists() and new.exists(), "only work dirs older than an hour are swept"


def test_hls_parsing_and_aes128():
    from Cryptodome.Cipher import AES

    from siphon.download.browserfetch import aes128_decrypt, parse_media, pick_variant

    master = ('#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="en",DEFAULT=YES,URI="audio/en.m3u8"\n'
              '#EXT-X-STREAM-INF:BANDWIDTH=300000,AUDIO="a"\nlo.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=900000,AUDIO="a"\nhi.m3u8\n')
    assert pick_variant(master, "https://c.dn/v/master.m3u8") == ("https://c.dn/v/hi.m3u8", "https://c.dn/v/audio/en.m3u8")
    media = parse_media('#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:7\n#EXT-X-KEY:METHOD=AES-128,URI="k.key"\n#EXTINF:2,\ns1.ts\n'
                        '#EXT-X-ENDLIST\n', "https://c.dn/v/hi.m3u8")
    assert media["segments"][0] == {"url": "https://c.dn/v/s1.ts", "seq": 7, "key": ("https://c.dn/v/k.key", None),
                                    "range": None}
    assert not media["live"]
    key, plain = bytes(range(16)), b"segment-bytes" + b"\x03" * 3  # PKCS7-padded to 16
    data = AES.new(key, AES.MODE_CBC, (7).to_bytes(16, "big")).encrypt(plain)
    assert aes128_decrypt(data, key, None, 7) == b"segment-bytes"  # IV defaults to the sequence number
    # Single-file HLS: an offset-less BYTERANGE continues where the previous range of that URI ended.
    br = parse_media('#EXTM3U\n#EXT-X-MAP:URI="v.mp4",BYTERANGE="800@0"\n#EXT-X-BYTERANGE:1000@800\nv.mp4\n'
                     '#EXT-X-BYTERANGE:500\nv.mp4\n#EXT-X-ENDLIST\n', "https://c.dn/v/x.m3u8")
    assert br["init"] == {"url": "https://c.dn/v/v.mp4", "range": (0, 799)}
    assert [s["range"] for s in br["segments"]] == [(800, 1799), (1800, 2299)]


def test_local_network_scope():
    from siphon import netcheck

    assert [netcheck.scope(h) for h in ("127.0.0.1", "::1", "::ffff:127.0.0.1", "0.0.0.0", "169.254.169.254",
                                        "localhost")] == [2] * 6
    assert [netcheck.scope(h) for h in ("192.168.1.10", "10.0.0.2", "100.100.1.1", "fd00::1")] == [1] * 4
    assert netcheck.scope("8.8.8.8") == 0
    assert netcheck.inward("http://169.254.169.254/latest/meta-data/x.mp4", "https://8.8.8.8/page")
    assert netcheck.inward("http://192.168.1.1/admin.mp4", "https://8.8.8.8/page")
    assert not netcheck.inward("http://192.168.1.5/a.mp4", "http://192.168.1.2/nas")  # a LAN page's own LAN media
    assert not netcheck.inward("https://8.8.8.8/a.mp4", "http://127.0.0.1:8080/dev")


def test_media_on_a_more_local_network_than_its_page_is_refused(tmp_path, monkeypatch):
    # A public page embedding <video src="http://169.254.169.254/..."> must not get the reply saved
    # where `siphon serve` would hand it to the phone — by the plain downloader or the Chrome fallback.
    from siphon.download import LocalNetworkRefused, browserfetch, download
    from siphon.models import Candidate

    monkeypatch.setattr(browserfetch, "find_chrome", lambda: pytest.fail("launched Chrome for a refused URL"))
    for kind in ("file", "hls"):
        c = Candidate(url=f"http://169.254.169.254/latest/meta-data/v.{'mp4' if kind == 'file' else 'm3u8'}",
                      kind=kind, source="sniff", page_url="https://8.8.8.8/watch")
        with pytest.raises(LocalNetworkRefused):
            download(c, tmp_path / "out", None, 4, None, browser_fallback=lambda *a: pytest.fail("fell back"))
        with pytest.raises(browserfetch.BrowserFetchError, match="more local"):
            browserfetch.browser_fetch(c, tmp_path / "x.mp4")
    assert not (tmp_path / "out").exists() and list(tmp_path.iterdir()) == [], "nothing may be written"
    seg = browserfetch._Fetcher(None, None, "https://8.8.8.8/watch")  # an HLS segment or key pointing inward
    with pytest.raises(browserfetch.BrowserFetchError, match="more local"):
        asyncio.run(seg.get("http://127.0.0.1:9/s1.ts", None))


def test_gallery_supported_classification():
    from siphon.resolve import gallery

    assert gallery.available()
    assert gallery.supported("https://x.com/NASA/status/123") == "tweet"
    assert gallery.supported("https://www.instagram.com/p/abc/") in ("post", "image")
    assert gallery.supported("https://www.youtube.com/watch?v=x") is None  # yt-dlp's job, not gallery's
    assert gallery.supported("https://example.com/random/page") is None


def test_gallery_bulk_subcategories_cover_timelines():
    from siphon.resolve import gallery

    # A profile/feed must be flagged so siphon doesn't silently fetch thousands of items.
    assert gallery.supported("https://x.com/NASA") in gallery.BULK_SUBCATEGORIES
    assert gallery.supported("https://x.com/NASA/media") in gallery.BULK_SUBCATEGORIES


@pytest.mark.parametrize("url", [
    "https://x.com/NASA/status/123", "https://www.instagram.com/p/abc/", "https://www.instagram.com/nasa/",
    "https://www.reddit.com/r/pics/comments/abc/x/", "https://imgur.com/a/abcde", "https://bsky.app/profile/a.b/post/xyz",
    "https://www.tiktok.com/@user/video/123", "https://www.flickr.com/photos/user/12345", "https://gofile.io/d/abc",
    "https://www.youtube.com/watch?v=aqz-KE-bpKQ", "https://vimeo.com/76979871",
])
def test_gallery_check_narrowed_to_the_site_gives_the_same_answer(url):
    """resolve() narrows gallery-dl's check to modules named like yt-dlp's extractor (a full scan
    imports all of gallery-dl: ~1s on every YouTube link). Same answer as the full check, or a
    gallery-dl/yt-dlp update broke the naming assumption."""
    from siphon.resolve import gallery
    from siphon.ytdlp import dedicated_extractor

    site = dedicated_extractor(url)
    assert site is not None
    assert gallery.supported(url, site) == gallery.supported(url)


def test_gallery_check_on_a_video_site_never_loads_gallery_dl():
    import subprocess
    import sys

    code = ("import sys; from siphon.resolve import gallery; "
            "print(gallery.supported('https://www.youtube.com/watch?v=x', 'Youtube'), gallery.site_modules('Youtube'), "
            "gallery.site_modules('TwitterBroadcast'), 'gallery_dl.extractor' in sys.modules)")
    out = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True, timeout=60)
    assert out.stdout.split() == ["None", "[]", "['twitter']", "False"], out.stderr[-500:]


def test_resolve_goes_straight_to_ytdlp_on_known_video_sites(monkeypatch):
    """No direct GET of a YouTube page (0.4-2.5s) and no gallery-dl scan; pasted media files and
    image posts keep their resolvers."""
    from siphon import resolve as R
    from siphon.models import Candidate
    from siphon.resolve import direct, gallery
    from siphon.resolve.sniff import SniffOptions

    calls = []

    def fake_direct(url, **kw):
        calls.append("direct")
        return Candidate(url=url, kind="file", source="direct", page_url=url) if url.endswith(".mp4") else None

    def fake_gallery(url, *a, **kw):
        calls.append("gallery")
        n = 2 if "/status/" in url else 1
        return Candidate(url=url, kind="gallery", source="gallery", page_url=url, note="post",
                         info={"count": n, "videos": 1})  # a status: 1 image + 1 video; else video-only

    class Ydl:
        class cfg:
            cookies_from_browser = cookies_file = None

        def probe(self, url):
            calls.append("ytdlp")
            return Candidate(url=url, kind="site", source="ytdlp", page_url=url, note="site")

    monkeypatch.setattr(direct, "probe", fake_direct)
    monkeypatch.setattr(gallery, "probe", fake_gallery)
    from gallery_dl import extractor
    monkeypatch.setattr(extractor, "find", lambda url: calls.append("gallery-dl full scan"))

    def run(url):
        calls.clear()
        res = R.resolve(url, "auto", Ydl(), SniffOptions())
        return list(calls), res.best.source

    assert run("https://www.youtube.com/watch?v=aqz-KE-bpKQ") == (["ytdlp"], "ytdlp")
    assert run("https://x.com/NASA/status/123") == (["gallery"], "gallery")  # has images: gallery-dl
    assert run("https://x.com/i/broadcasts/1abc") == (["ytdlp"], "ytdlp")  # no gallery-dl extractor
    assert run("https://www.reddit.com/r/videos/comments/abc/x/") == (["gallery", "ytdlp"], "ytdlp")  # video-only
    assert run("https://cdn.example.org/clip.mp4") == (["direct"], "direct")  # a media URL: one GET, done


def test_a_post_with_no_video_is_not_handed_to_the_browser(monkeypatch):
    """yt-dlp's X extractor says the tweet has no video: stop there. Sniffing it saved one of X's
    own interface animations as "(1) X.mp4" (2026-10-17)."""
    from siphon import resolve as R
    from siphon.resolve import gallery
    from siphon.resolve.sniff import SniffOptions
    from siphon.ytdlp import Unsupported

    class Ydl:
        class cfg:
            cookies_from_browser = cookies_file = None

        def __init__(self, msg):
            self.msg = msg

        def probe(self, url):
            raise Unsupported(self.msg)

    sniffed = []

    async def fake_sniff(url, opts, on_found=None):
        sniffed.append(url)
        return R.SniffResult(page_url=url, title=None, candidates=[], drm=set(), segments_seen=0)

    monkeypatch.setattr(gallery, "probe", lambda *a, **k: None)
    monkeypatch.setattr(R, "sniff", fake_sniff)
    monkeypatch.setattr(R.embed, "discover", lambda *a, **k: [])
    res = R.resolve("https://x.com/NASA/status/1", "auto", Ydl("[twitter] 1: No video could be found in this tweet"), SniffOptions())
    assert res.best is None and not sniffed
    # An extractor that broke (not "no video") still falls back to the browser.
    R.resolve("https://x.com/NASA/status/2", "auto", Ydl("[twitter] 2: Unable to extract guest token"), SniffOptions())
    assert sniffed == ["https://x.com/NASA/status/2"]


VIMEO_LIKE_PAGE = """<html><head>
<link rel="alternate" type="application/json+oembed" href="/api/oembed.json?url=https%3A%2F%2Fvideo.example%2F42">
<meta name="twitter:player" content="https://player.video.example/video/42?h=abc">
<meta property="og:video:url" content="https://player.video.example/video/42?h=abc&amp;x=1">
</head><body>
<iframe src="https://ads.example/banner"></iframe>
<iframe src="https://www.youtube.com/embed/jNQXAC9IVRw"></iframe>
</body></html>"""


def test_embed_finds_the_official_player_a_page_publishes():
    """og:video / twitter:player / oEmbed links are how sites publish their embed player; iframes count
    only when an extractor claims them (an ad iframe is not a player)."""
    from siphon.resolve import embed

    def claims(u):
        return "youtube.com/embed" in u

    embeds, oembeds = embed.parse_page("https://video.example/42", VIMEO_LIKE_PAGE, claims)
    assert embeds == ["https://player.video.example/video/42?h=abc&x=1",  # og:video first
                      "https://player.video.example/video/42?h=abc",
                      "https://www.youtube.com/embed/jNQXAC9IVRw"]
    assert oembeds == ["https://video.example/api/oembed.json?url=https%3A%2F%2Fvideo.example%2F42"]
    assert embed._iframe_src('<iframe src="https://p.example/v/1?a=1&amp;b=2" width=1>') == "https://p.example/v/1?a=1&b=2"


def test_embed_registry_matches_the_providers_url_schemes():
    from siphon.resolve import embed

    providers = [{"provider_name": "Vid", "endpoints": [
        {"schemes": ["https://vid.example/*", "https://*.vid.example/v/*"], "url": "https://vid.example/oembed.{format}"}]},
        {"provider_name": "Other", "endpoints": [{"schemes": ["https://other.example/*"], "url": "https://other.example/o"}]}]
    assert embed.registry_endpoints("https://vid.example/123", providers) == ["https://vid.example/oembed.json"]
    assert embed.registry_endpoints("https://www.vid.example/v/9", providers) == ["https://vid.example/oembed.json"]
    assert embed.registry_endpoints("https://nope.example/1", providers) == []


def test_a_refused_page_falls_back_to_its_embed_player_before_the_browser(monkeypatch):
    """Vimeo (2026-12): the page needs a login, its embed player with the page as Referer does not.
    The chain tries the embed player and only then the browser."""
    from siphon import resolve as R
    from siphon.models import Candidate
    from siphon.resolve.sniff import SniffOptions
    from siphon.ytdlp import Unsupported

    page, player = "https://vimeo.com/1251800528", "https://player.vimeo.com/video/1251800528?h=x"
    calls = []

    class Ydl:
        class cfg:
            cookies_from_browser = cookies_file = None

        def probe(self, url, referer=None):
            calls.append((url, referer))
            if url == page:
                raise Unsupported("The web client only works when logged-in")
            return Candidate(url=url, kind="site", source="ytdlp", page_url=referer, note="Vimeo extractor via the embed player",
                             headers={"Referer": referer})

    async def no_sniff(*a, **k):
        raise AssertionError("went to the browser although the embed player answered")

    monkeypatch.setattr(R, "sniff", no_sniff)
    monkeypatch.setattr(R.embed, "discover", lambda url, **k: [player])
    res = R.resolve(page, "auto", Ydl(), SniffOptions())
    assert calls == [(page, None), (player, page)]
    assert res.best.headers == {"Referer": page} and res.best.page_url == page
    assert [t[0] for t in res.tried] == ["ytdlp", "embed"]


def test_parse_section_and_feature_params():
    from siphon.ytdlp import YtdlpConfig, YtdlpEngine, _parse_section

    assert _parse_section("30-90") == (30.0, 90.0)
    assert _parse_section("1:30-2:00") == (90.0, 120.0)
    assert _parse_section("1:00:00-") == (3600.0, None)
    p = YtdlpEngine(YtdlpConfig(sponsorblock=["sponsor"], rate_limit="500K", archive="/a")).params()
    assert p["sponsorblock_remove"] == {"sponsor"} and p["ratelimit"] == 500 * 1024 and p["download_archive"] == "/a"


def test_ytdlp_plugin_sites_count_as_dedicated(tmp_path):
    """A site supported only by a yt-dlp plugin package must be recognised up front, not left
    to the slow sniffer race. Subprocess: yt-dlp caches plugin loading per process."""
    import subprocess
    import sys

    ext = tmp_path / "yt_dlp_plugins" / "extractor"
    ext.mkdir(parents=True)
    (ext / "siphontest.py").write_text(
        "from yt_dlp.extractor.common import InfoExtractor\n"
        "class SiphonTestIE(InfoExtractor):\n"
        "    _VALID_URL = r'https?://siphon-plugin-test\\.example/v/(?P<id>\\w+)'\n"
        "    def _real_extract(self, url):\n"
        "        return {}\n")
    code = "from siphon.ytdlp import dedicated_extractor as d; print(d('https://siphon-plugin-test.example/v/abc'))"
    out = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True,
                         env={**__import__("os").environ, "PYTHONPATH": str(tmp_path)}, timeout=60)
    assert out.stdout.strip() == "SiphonTest", out.stderr[-500:]


def test_rate_limit_caps_the_whole_file_not_each_connection(site, tmp_path):
    """8 connections at -r R must still average about R in total."""
    import time
    size = (site["root"] / "big.bin").stat().st_size
    rate = size / 1.5  # unthrottled this file takes well under a second locally
    t = time.monotonic()
    SegmentedDownloader(connections=8, rate=rate).download(f"{site['base']}/big.bin", tmp_path / "a.bin")
    took = time.monotonic() - t
    assert (tmp_path / "a.bin").stat().st_size == size
    assert 1.0 <= took <= 4.0, took  # 1.5s at the cap, minus the 0.5s burst allowance


def test_no_chrome_anywhere_is_none_not_a_crash(monkeypatch, tmp_path):
    """find_chrome() used sys without importing it: a machine with no Chrome on PATH crashed."""
    from siphon.resolve import cdp
    monkeypatch.delenv("SIPHON_CHROME", raising=False)
    monkeypatch.setenv("HOME", str(tmp_path))  # no Playwright cache either
    monkeypatch.setattr(cdp.shutil, "which", lambda exe: None)
    assert cdp.find_chrome() is None
