"""The base test set runner (scripts/eval_corpus.py): the corpus files load, failures get the
right name, and a real local download is judged by its bytes. No internet."""

from __future__ import annotations

import importlib.util
import shutil
import stat
import sys
from pathlib import Path

import pytest

from siphon.resolve import cdp

ROOT = Path(__file__).resolve().parent.parent
_spec = importlib.util.spec_from_file_location("eval_corpus", ROOT / "scripts" / "eval_corpus.py")
ev = importlib.util.module_from_spec(_spec)
sys.modules["eval_corpus"] = ev  # dataclasses look their module up here
_spec.loader.exec_module(ev)


def test_public_corpus_follows_its_rules():
    links = ev.load_corpus(ev.PUBLIC_CORPUS)
    assert len(links) >= 20
    for link in links:
        assert link.url.startswith("https://"), link.url
        assert link.licence, f"{link.url} has no licence"
        if link.kind == "live":
            assert link.live and link.live <= 30, f"{link.url} needs a short live duration"
        if link.kind == "streaming":
            assert link.section, f"{link.url} needs a section so it stays a short clip"
    kinds = {link.kind for link in links}
    # Kinds that can't have public links stay empty here, on purpose.
    assert not kinds & {"social", "ad-heavy", "file-hosts"}
    assert len(kinds) >= 7


def test_corpus_rejects_mistakes(tmp_path):
    bad = tmp_path / "bad.toml"
    bad.write_text('[[link]]\nkind = "videos"\nurl = "https://example.org/a"\n')
    with pytest.raises(ValueError, match="kind"):
        ev.load_corpus(bad)
    bad.write_text('[[link]]\nkind = "documents"\nurl = "https://example.org/a"\nexpekt = "pdf"\n')
    with pytest.raises(ValueError, match="unknown field"):
        ev.load_corpus(bad)
    bad.write_text('[[link]]\nkind = "documents"\nurl = "ftp://example.org/a"\n')
    with pytest.raises(ValueError, match="url"):
        ev.load_corpus(bad)


@pytest.mark.parametrize("message,outcome", [
    ("DRM-protected (widevine); siphon does not decrypt DRM", "drm_protected"),
    ("ERROR: [youtube] abc: Sign in to confirm your age", "auth_required"),
    ("This video is not available in your country", "geofenced"),
    ("HTTP Error 404: Not Found", "not_found"),
    ("no media found on the page", "extractor_broken"),
])
def test_failures_get_named(message, outcome):
    assert ev.classify_error(message) == outcome


def test_isp_block_wins_over_message():
    assert ev.classify_error("connection reset", blocked="dns") == "isp_blocked"


def test_argv_carries_clip_live_and_audio(tmp_path):
    link = ev.Link(kind="live", url="https://example.org/live.m3u8", live=15, section="0-10", audio=True)
    argv = ev.siphon_argv(link, tmp_path)
    assert argv[argv.index("--live-duration") + 1] == "15"
    assert argv[argv.index("--section") + 1] == "0-10"
    assert "-x" in argv and "--progress-json" in argv


def test_judge_catches_page_saved_as_video(tmp_path):
    page = tmp_path / "clip.mp4"
    page.write_text("<!doctype html><html><body>Sign in</body></html>")
    events = [{"event": "saved", "file": str(page), "bytes": page.stat().st_size}, {"event": "done", "ok": True}]
    r = ev.judge(ev.Link(kind="page-assets", url="https://x.test/", expect="video"), events, "", tmp_path, 1.0, None)
    assert r.outcome == "invalid_output"
    assert "HTML" in r.detail or "html" in r.detail


def test_judge_wants_a_pdf_for_pdf_links(tmp_path):
    f = tmp_path / "paper.pdf"
    f.write_bytes(b"not a pdf at all, just bytes")
    events = [{"event": "saved", "file": str(f)}, {"event": "done", "ok": True}]
    r = ev.judge(ev.Link(kind="documents", url="https://x.test/p", expect="pdf"), events, "", tmp_path, 1.0, None)
    assert r.outcome == "invalid_output" and "PDF" in r.detail
    f.write_bytes(b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n1 0 obj\n<<>>\nendobj\n")
    r = ev.judge(ev.Link(kind="documents", url="https://x.test/p", expect="pdf"), events, "", tmp_path, 1.0, None)
    assert r.outcome == "pass", r.detail


def test_judge_reports_stops(tmp_path):
    link = ev.Link(kind="streaming", url="https://x.test/m.m3u8")
    assert ev.judge(link, [], "", tmp_path, 9.0, "timeout", timeout=9).outcome == "timeout"
    assert ev.judge(link, [], "", tmp_path, 9.0, "too_big", max_mb=5).outcome == "too_big"


@pytest.mark.skipif(not shutil.which("ffprobe"), reason="ffprobe required")
def test_real_local_download_passes(site, tmp_path):
    link = ev.Link(kind="page-assets", url=f"{site['base']}/media/clip.mp4", expect="video")
    r = ev.run_link(link, tmp_path, timeout=120, max_mb=50)
    assert r.outcome == "pass", r.detail
    assert r.files and r.files[0]["bytes"] > 10_000


def test_size_cap_stops_a_big_download(site, tmp_path):
    # crawl=1 makes the fixture server trickle the clip out over ~5 s, so the cap sees it grow.
    link = ev.Link(kind="page-assets", url=f"{site['base']}/media/clip.mp4?crawl=1", expect="video")
    r = ev.run_link(link, tmp_path, timeout=120, max_mb=0.03)
    assert r.outcome == "too_big", (r.outcome, r.detail)


def test_summary_counts_per_kind():
    results = [ev.Result("audio", "a", "pass"), ev.Result("audio", "b", "not_found", "HTTP 404"),
               ev.Result("live", "c", "pass")]
    text = ev.summarize(results)
    assert "Audio, podcasts and music" in text and "1/2 pass  (1 not_found)" in text
    assert "Social and mixed posts" in text and "no links" in text
    assert "Total: 2/3 pass" in text


# siphon doctor: ask the browser about H.264/AAC instead of guessing from its name.

def _fake_browser(path: Path, answer: str | None) -> str:
    body = f"echo '<html><head></head><body>siphon-codecs:{answer}</body></html>'" if answer else "exit 1"
    path.write_text(f"#!/bin/sh\n{body}\n")
    path.chmod(path.stat().st_mode | stat.S_IEXEC)
    return str(path)


def test_codec_probe_trusts_the_browser(tmp_path):
    cdp._codec_cache.clear()
    # A Debian-style Chromium that has the codecs is no longer written off by its name.
    assert cdp.has_proprietary_codecs(_fake_browser(tmp_path / "chromium", "true"), ask=True) is True
    # A Chrome-named build without them is caught.
    assert cdp.has_proprietary_codecs(_fake_browser(tmp_path / "google-chrome", "false"), ask=True) is False
    # Later calls without ask reuse the answer instead of the name.
    assert cdp.has_proprietary_codecs(str(tmp_path / "chromium")) is True


def test_codec_probe_falls_back_to_name_when_it_cant_ask(tmp_path):
    cdp._codec_cache.clear()
    d = tmp_path / "a"
    d.mkdir()
    assert cdp.probe_codecs(_fake_browser(d / "chromium", None)) is None
    assert cdp.has_proprietary_codecs(str(d / "chromium"), ask=True) is False
    e = tmp_path / "b"
    e.mkdir()
    assert cdp.has_proprietary_codecs(_fake_browser(e / "google-chrome", None), ask=True) is True
    assert cdp.has_proprietary_codecs(None, ask=True) is False


def test_status_never_starts_the_browser(tmp_path, monkeypatch):
    cdp._codec_cache.clear()
    calls = []
    monkeypatch.setattr(cdp, "probe_codecs", lambda exe, timeout=20: calls.append(exe))
    assert cdp.has_proprietary_codecs(_fake_browser(tmp_path / "chromium", "true")) is False
    assert calls == []


@pytest.mark.parametrize("exit_code,outcome", [(16, "auth_required"), (4, "extractor_broken"), (0, "extractor_broken")])
def test_a_gallery_that_gave_nothing_is_only_a_sign_in_when_gallery_dl_says_so(tmp_path, monkeypatch, exit_code, outcome):
    # A public Wikimedia page that gave no files once was reported as needing a sign-in.
    from gallery_dl import job

    from siphon.models import Candidate
    from siphon.resolve import gallery

    monkeypatch.setattr(job, "DownloadJob", lambda url: type("J", (), {"run": lambda self: exit_code})())
    with pytest.raises(RuntimeError) as e:
        gallery.download(Candidate(url="https://example.org/File:a.jpg", kind="gallery", source="gallery"), tmp_path)
    assert ev.classify_error(str(e.value)) == outcome
