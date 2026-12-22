"""A saved file's extension must match its container (validate.name_follows_bytes).

The real case: yt-dlp cuts a section of an HLS source with ffmpeg, which always writes MP4,
but names the file .mkv when the merged format resolved to mkv. Players and Android's
MediaStore go by the name, so the name follows the bytes.
"""

import functools
import http.server
import json
import shutil
import subprocess
import threading

import pytest

from siphon.validate import name_follows_bytes, sniff_container

MP4 = b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00isomiso2" + b"\x00" * 64
M4A = b"\x00\x00\x00\x18ftypM4A \x00\x00\x02\x00M4A isom" + b"\x00" * 64
MKV = b"\x1a\x45\xdf\xa3\x9f\x42\x86\x81\x01\x42\x82\x88matroska" + b"\x00" * 64
WEBM = b"\x1a\x45\xdf\xa3\x9f\x42\x86\x81\x01\x42\x82\x84webm" + b"\x00" * 64
TS = (b"\x47" + b"\x00" * 187) * 3


@pytest.mark.parametrize("data, kind", [(MP4, "mp4"), (M4A, "m4a"), (MKV, "mkv"), (WEBM, "webm"), (TS, "ts"),
                                        (b"<html>nope</html>", None)])
def test_sniff_container(tmp_path, data, kind):
    p = tmp_path / "f.bin"
    p.write_bytes(data)
    assert sniff_container(p) == kind


@pytest.mark.parametrize("name, data, want", [
    ("clip.mkv", MP4, "clip.mp4"),      # the HLS section bug
    ("clip.mp4", MKV, "clip.mkv"),
    ("clip.mp4", WEBM, "clip.webm"),
    ("clip.mkv", TS, "clip.ts"),
    ("song.mp4", M4A, "song.mp4"),      # mp4 is a fine name for M4A bytes
    ("podcast.m4a", MP4, "podcast.m4a"),  # isom/dash-brand audio keeps .m4a (not renamed to video)
    ("clip.mkv", WEBM, "clip.mkv"),     # WebM is Matroska; .mkv is right too
    ("clip.mp4", MP4, "clip.mp4"),
    ("page.html", MP4, "page.html"),    # not a media name: leave it
    ("clip.mp4", b"x" * 100, "clip.mp4"),  # can't tell: leave it
])
def test_name_follows_bytes(tmp_path, name, data, want):
    p = tmp_path / name
    p.write_bytes(data)
    out = name_follows_bytes(p)
    assert out.name == want and out.read_bytes() == data
    assert sorted(x.name for x in tmp_path.iterdir()) == [want]


def test_name_follows_bytes_never_overwrites(tmp_path):
    (tmp_path / "clip.mp4").write_bytes(b"other")
    p = tmp_path / "clip.mkv"
    p.write_bytes(MP4)
    out = name_follows_bytes(p)
    assert out.name == "clip (1).mp4"
    assert (tmp_path / "clip.mp4").read_bytes() == b"other"


@pytest.fixture
def hls_site(tmp_path):
    """Separate video and audio HLS renditions behind a master playlist, served locally."""
    if not shutil.which("ffmpeg"):
        pytest.skip("ffmpeg required")
    root = tmp_path / "hls"
    root.mkdir()
    run = functools.partial(subprocess.run, check=True, capture_output=True, cwd=root)
    run(["ffmpeg", "-f", "lavfi", "-i", "testsrc=size=160x120:rate=25", "-t", "8", "-c:v", "libx264", "-g", "25",
         "-an", "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod", "-hls_segment_filename", "v%02d.ts", "v.m3u8"])
    run(["ffmpeg", "-f", "lavfi", "-i", "sine=frequency=440", "-t", "8", "-c:a", "aac", "-f", "hls", "-hls_time", "2",
         "-hls_playlist_type", "vod", "-hls_segment_filename", "a%02d.ts", "a.m3u8"])
    (root / "master.m3u8").write_text(
        "#EXTM3U\n"
        '#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="en",DEFAULT=YES,AUTOSELECT=YES,URI="a.m3u8"\n'
        '#EXT-X-STREAM-INF:BANDWIDTH=300000,RESOLUTION=160x120,CODECS="avc1.64000c,mp4a.40.2",AUDIO="aud"\n'
        "v.m3u8\n")
    handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(root))
    handler.log_message = lambda *a: None
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{srv.server_address[1]}/master.m3u8"
    srv.shutdown()


def test_hls_section_clip_gets_its_real_extension(hls_site, tmp_path):
    from siphon.ytdlp import YtdlpConfig, YtdlpEngine

    out = tmp_path / "out"
    out.mkdir()
    # Any merge that resolves to mkv triggers it; force it so the test doesn't depend on codec picks.
    eng = YtdlpEngine(YtdlpConfig(outdir=out, section="1-4", quiet=True, extra={"merge_output_format": "mkv"}))
    files = eng.download_site(eng.probe(hls_site))
    assert len(files) == 1 and files[0].suffix == ".mp4" and files[0].exists()
    assert sniff_container(files[0]) == "mp4"
    probe = json.loads(subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "stream=codec_type:format=duration", "-of", "json", str(files[0])],
        capture_output=True, text=True, check=True).stdout)
    assert sorted(s["codec_type"] for s in probe["streams"]) == ["audio", "video"]
    assert 2.5 <= float(probe["format"]["duration"]) <= 3.6
    assert [p.name for p in out.iterdir()] == [files[0].name]
