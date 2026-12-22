"""Deterministic regression tests validating outputs, errors, versions, and security invariants
against actual user intent (catching silent bad downloads and non-deterministic failures)."""

from __future__ import annotations

import importlib.util
import json
import re
import shutil
import struct
import subprocess
from pathlib import Path

import pytest

from siphon import __version__, jobs, media
from siphon.models import Candidate
from siphon.validate import inspect_media_bytes, validate_error_message, validate_output_against_intent

ROOT = Path(__file__).resolve().parents[1]


def _box(box_type: bytes, payload: bytes) -> bytes:
    return struct.pack(">I4s", 8 + len(payload), box_type) + payload


# ------------------------------------------------------------------ real byte/container failures

def test_rejects_cmaf_init_only_mp4_segment(tmp_path: Path):
    """Regression: 786 B X/Twitter CMAF init.mp4 (ftypiso5 + moov, zero mdat) must never pass."""
    init_mp4 = tmp_path / "VK5woDafVv4YbVQf.mp4"
    ftyp = _box(b"ftyp", b"iso5\x00\x00\x00\x00iso6iso5cmf2dash")
    moov = _box(b"moov", b"\x00" * 64)
    init_mp4.write_bytes(ftyp + moov)

    res = inspect_media_bytes(init_mp4)
    assert not res.ok
    assert res.detected_kind == "mp4-init"
    assert "no mdat" in res.reasons[0]


@pytest.mark.parametrize("filename,content,expected_kind", [
    ("video.mp4", b"<!DOCTYPE html><html><body>Log in to X</body></html>", "html"),
    ("clip.webm", b'{"error": "rate limited"}', "json"),
    ("stream.mp4", b"#EXTM3U\n#EXT-X-VERSION:3\n", "hls"),
    ("stream.mp4", b'<?xml version="1.0"?><MPD></MPD>', "dash"),
    ("empty.mp4", b"", "empty"),
    ("fake.png", b"not a png at all", "corrupt"),
    ("fake.pdf", b"<html>404</html>", "html"),
    ("fake.mp3", b"plain error text", "corrupt"),
])
def test_rejects_disguised_errors_and_corrupt_media(tmp_path: Path, filename: str, content: bytes, expected_kind: str):
    p = tmp_path / filename
    p.write_bytes(content)
    res = inspect_media_bytes(p)
    assert not res.ok
    assert res.detected_kind == expected_kind


def test_accepts_valid_minimal_mp4_and_png(tmp_path: Path):
    good_mp4 = tmp_path / "real.mp4"
    good_mp4.write_bytes(
        _box(b"ftyp", b"isom\x00\x00\x02\x00isomiso2mp41")
        + _box(b"moov", b"\x00" * 32)
        + _box(b"mdat", b"\x01" * 128)
    )
    res = inspect_media_bytes(good_mp4)
    assert res.ok and res.detected_kind == "mp4"

    good_png = tmp_path / "real.png"
    good_png.write_bytes(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR" + b"\x00" * 16)
    assert inspect_media_bytes(good_png).ok


@pytest.mark.skipif(not shutil.which("ffmpeg"), reason="ffmpeg not installed")
def test_ffmpeg_generated_real_mp4_passes_compat_intent(tmp_path: Path):
    out = tmp_path / "sample.mp4"
    subprocess.run(
        [
            "ffmpeg", "-y", "-loglevel", "error",
            "-f", "lavfi", "-i", "color=c=blue:s=64x64:d=0.5",
            "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono",
            "-shortest", "-c:v", "libx264", "-c:a", "aac", str(out),
        ],
        check=True,
    )
    assert inspect_media_bytes(out).ok
    probe = {
        "streams": [
            {"codec_type": "video", "codec_name": "h264"},
            {"codec_type": "audio", "codec_name": "aac"},
        ],
        "format": {"duration": "0.5"},
    }
    assert validate_output_against_intent([out], preset="compat", min_duration=0.4, probe_streams=probe).ok


# ------------------------------------------------------------------ intent parity checks

def test_intent_validation_catches_semantic_mismatches(tmp_path: Path):
    good_mp4 = tmp_path / "loop.mp4"
    good_mp4.write_bytes(_box(b"ftyp", b"isom\x00\x00\x02\x00") + _box(b"moov", b"0" * 16) + _box(b"mdat", b"1" * 64))

    # Image post must not quietly resolve to a lone UI animation loop video
    img_res = validate_output_against_intent([good_mp4], expect_images=True)
    assert not img_res.ok
    assert "image post" in img_res.reasons[0]

    # Audio-only must contain audio and must not keep video
    aud_res = validate_output_against_intent(
        [good_mp4],
        audio_only=True,
        probe_streams={"streams": [{"codec_type": "video", "codec_name": "h264"}], "format": {"duration": "10"}},
    )
    assert not aud_res.ok
    assert len(aud_res.reasons) == 2

    # Audio-only with embedded cover art (a still "video" stream) is still audio-only
    art = validate_output_against_intent(
        [good_mp4],
        audio_only=True,
        probe_streams={"streams": [{"codec_type": "audio", "codec_name": "aac"},
                                   {"codec_type": "video", "codec_name": "mjpeg", "disposition": {"attached_pic": 1}}],
                       "format": {"duration": "10"}},
    )
    assert art.ok, art.reasons

    # Compat preset with a VP9/Opus MKV: good media, so kept, but the miss is reported
    mkv = tmp_path / "clip.mkv"
    mkv.write_bytes(b"\x1a\x45\xdf\xa3" + b"\x00" * 64)
    compat_res = validate_output_against_intent(
        [mkv],
        preset="compat",
        probe_streams={
            "streams": [
                {"codec_type": "video", "codec_name": "vp9"},
                {"codec_type": "audio", "codec_name": "opus"},
            ],
            "format": {"duration": "5"},
        },
    )
    assert compat_res.ok
    assert len(compat_res.warnings) == 3

    # Empty output list never passes
    assert not validate_output_against_intent([]).ok


# ------------------------------------------------------------------ user-facing error quality

@pytest.mark.parametrize("bad_msg", ["", "   ", "pa0", "x", "e", "java.lang.NullPointerException", "Traceback (most recent call last):\n  File x"])
def test_rejects_non_actionable_errors(bad_msg: str):
    assert not validate_error_message(bad_msg).ok


def test_accepts_clear_actionable_errors():
    assert validate_error_message("Sign in required for this private video").ok
    assert validate_error_message("DRM protected (Widevine); siphon does not decrypt DRM").ok


# ------------------------------------------------------------------ cross-surface & security invariants

def test_candidate_json_never_leaks_cookies():
    c = Candidate(
        url="https://cdn.example/v.mp4",
        kind="file",
        source="sniff",
        headers={"Cookie": "auth_token=SECRET", "Referer": "https://x.com/"},
    )
    serialized = json.dumps(c.to_json())
    assert "SECRET" not in serialized
    assert "Cookie" not in serialized
    assert "Referer" in serialized


def test_jobs_build_args_blocks_flag_injection():
    with pytest.raises(jobs.BadRequest):
        jobs.build_args({"url": "https://example.com", "format": "--exec=id"})
    with pytest.raises(jobs.BadRequest):
        jobs.build_args({"url": "https://example.com", "cookies": "/etc/passwd"})
    with pytest.raises(jobs.BadRequest):
        jobs.build_args({"url": "https://example.com", "preset": "ultra-fake"})


def test_media_filters_segments_but_keeps_real_videos():
    assert media.is_segment("https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/init.mp4")
    assert media.is_segment("https://cdn.example/chunk-12.m4s")
    assert not media.is_segment("https://cdn.example/feature-film.mp4")


def test_versions_in_sync_across_all_manifests():
    pyproject = (ROOT / "pyproject.toml").read_text()
    py_ver = re.search(r'^version\s*=\s*"([^"]+)"', pyproject, re.M).group(1)
    ext_ver = json.loads((ROOT / "extension/manifest.json").read_text())["version"]
    host_ver = re.search(r'^__version__\s*=\s*"([^"]+)"', (ROOT / "extension/host/siphon_host.py").read_text(), re.M).group(1)
    android_ver = re.search(r'versionName\s*=\s*"([^"]+)"', (ROOT / "android/app/build.gradle.kts").read_text()).group(1)

    assert {__version__, py_ver, ext_ver, host_ver, android_ver} == {__version__}


def test_set_version_changes_every_place_or_none(tmp_path):
    spec = importlib.util.spec_from_file_location("set_version", ROOT / "scripts/set-version.py")
    tool = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(tool)
    for name in tool.PLACES:
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy(ROOT / name, tmp_path / name)

    tool.write("9.12.3", tmp_path)
    assert set(tool.read(tmp_path).values()) == {"9.12.3"}
    assert "versionCode = 91203" in (tmp_path / "android/app/build.gradle.kts").read_text()
    with pytest.raises(SystemExit):  # Android refuses an app older than the one it has
        tool.write("9.12.2", tmp_path)

    (tmp_path / "uv.lock").write_text("")
    with pytest.raises(SystemExit):
        tool.write("9.13.0", tmp_path)
    assert '"9.12.3"' in (tmp_path / "pyproject.toml").read_text()


def test_android_release_keeps_what_is_read_by_name():
    """R8 renames and drops what nothing calls. The saved queue is read back by class name."""
    rules = (ROOT / "android/app/proguard-rules.pro").read_text()
    assert "-keep class com.antharmaya.siphon.model.** { *; }" in rules


def test_android_app_links_only_permissive_libraries():
    """Siphon is MIT. What is compiled into the app has to come from one of these families."""
    gradle = (ROOT / "android/app/build.gradle.kts").read_text()
    linked = re.findall(r'^\s*implementation\((?:platform\()?"([^":]+):', gradle, re.M)
    assert linked, "no dependencies found: has the file changed shape?"
    permissive = ("androidx.", "org.jetbrains.kotlinx", "com.squareup.okhttp3", "io.coil-kt.coil3", "org.libtorrent4j")
    assert [g for g in linked if not g.startswith(permissive)] == []


def test_hub_config_never_ships_dev_no_access_enabled():
    cfg = (ROOT / "workers/siphon-hub/cloudflare.config.ts").read_text()
    assert 'DEV_NO_ACCESS: bindings.text("")' in cfg
    assert 'DEV_NO_ACCESS: bindings.text("yes")' not in cfg
