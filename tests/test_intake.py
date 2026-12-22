"""Smart defaults: what starts at once, what asks, and where nobody can be asked."""

from __future__ import annotations

import io
import json
import sys
import textwrap
import time

import pytest
from rich.console import Console

from siphon import cli, intake, jobs, paths, queue
from siphon.models import Candidate


@pytest.fixture(autouse=True)
def state(tmp_path, monkeypatch):
    monkeypatch.setattr(paths, "STATE", tmp_path / "state")
    monkeypatch.setattr(jobs, "LOGS", tmp_path / "state" / "logs")
    monkeypatch.setattr(queue, "QUEUE", tmp_path / "state" / "queue.json")


def site(**info):
    return Candidate(url="https://v.example/x", kind="site", source="ytdlp", title="A talk", score=200, info=info)


@pytest.mark.parametrize("cands,want", [
    ([Candidate(url="u", kind="file", source="direct")], intake.Link("file")),
    ([Candidate(url="u", kind="file", source="document")], intake.Link("file")),
    ([Candidate(url="u", kind="hls", source="direct")], intake.Link("video")),
    ([site()], intake.Link("video")),
    ([site(is_live=True)], intake.Link("video", live=True)),
    ([site(live_status="is_live")], intake.Link("video", live=True)),
    ([site(_type="playlist")], intake.Link("playlist")),
    ([Candidate(url="u", kind="gallery", source="gallery", info={"count": 4, "videos": 1})], intake.Link("gallery")),
    ([Candidate(url="u", kind="gallery", source="gallery", info={"count": 1, "videos": 0})], intake.Link("file")),
    ([Candidate(url="u", kind="gallery", source="gallery", info={"count": 80, "unbounded": True})],
     intake.Link("gallery", truncated=True)),
    # One stream's renditions are one video; two separate files on a page are a choice.
    ([Candidate(url="m", kind="hls", source="sniff", is_master=True, score=90),
      Candidate(url="r", kind="hls", source="sniff", score=60)], intake.Link("video")),
    ([Candidate(url="a", kind="file", source="sniff", score=90), Candidate(url="b", kind="file", source="dom", score=80)],
     intake.Link("other")),
    ([Candidate(url="a", kind="dash", source="sniff", drm="widevine")], intake.Link("other")),
])
def test_what_a_link_is(cands, want):
    assert intake.of(cands) == want


@pytest.fixture
def terminal(monkeypatch):
    """A person at a terminal: `say(...)` queues their answers, `.out` is what they saw."""
    class T:
        out = io.StringIO()

        def say(self, *answers):
            monkeypatch.setattr(sys, "stdin", type("Tty", (io.StringIO,), {"isatty": lambda s: True})("\n".join(answers) + "\n"))
            monkeypatch.setattr("builtins.input", lambda *a: sys.stdin.readline().rstrip("\n"))
    t = T()
    t.out = io.StringIO()
    monkeypatch.setattr(cli, "err", Console(file=t.out, force_terminal=True, width=200, highlight=False, color_system=None))
    return t


def ask(cand, *flags):
    from siphon.ytdlp import YtdlpConfig, YtdlpEngine

    args = cli.build_parser().parse_args(["https://v.example/x", *flags])
    args.asked = False
    ydl = YtdlpEngine(YtdlpConfig(items=args.items))
    return cli.ask_first("https://v.example/x", [cand], args, ydl), ydl.cfg.items


LISTING = {"kind": "collection", "title": "Talks", "truncated": False,
           "entries": [{"index": i, "url": f"https://v.example/{i}", "title": f"Talk {i}", "duration": 60} for i in (1, 2, 4)]}


def test_a_playlist_asks_and_takes_the_numbers_given(terminal, monkeypatch):
    monkeypatch.setattr(cli, "look", lambda url, ydl: LISTING)
    playlist = site(_type="playlist")
    terminal.say("everything!", "1, 4")  # the first answer means nothing, so it asks again
    assert ask(playlist) == (True, "1,4")
    assert "Talks: 3 entries" in terminal.out.getvalue() and "Talk 4" in terminal.out.getvalue()
    terminal.say("")
    assert ask(playlist) == (True, None)
    terminal.say("none")
    assert ask(playlist)[0] is False


def test_one_video_starts_and_a_live_one_asks(terminal):
    terminal.say("n")
    assert ask(site())[0] is True and terminal.out.getvalue() == ""
    assert ask(site(is_live=True))[0] is False
    assert "records until it ends" in terminal.out.getvalue()
    terminal.say("n")
    assert ask(site(is_live=True), "--live-duration", "60")[0] is True


def test_flags_and_remembered_rules(terminal, monkeypatch):
    monkeypatch.setattr(cli, "look", lambda url, ydl: LISTING)
    playlist = site(_type="playlist")
    terminal.say("none")
    assert ask(playlist, "-y")[0] is True
    assert ask(playlist, "--items", "2") == (True, "2")
    assert intake.main(["playlist", "start"]) == 0
    assert ask(playlist)[0] is True
    assert ask(playlist, "--ask")[0] is False
    terminal.say("n")
    assert intake.main(["always-ask", "on"]) == 0
    assert ask(site())[0] is False


def test_nobody_to_ask_means_nothing_changes(monkeypatch, capsys):
    monkeypatch.setattr(cli, "look", lambda *a: pytest.fail("a script must not wait for a listing"))
    assert ask(site(_type="playlist"))[0] is True  # pytest's stdin is not a terminal


def test_the_intake_command(capsys):
    assert intake.main([]) == 0
    assert "playlist  ask" in capsys.readouterr().out
    assert intake.main(["gallery", "start"]) == 0
    assert intake.load()["kinds"] == {**intake.DEFAULTS, "gallery": "start"}
    assert intake.main(["gallery", "maybe"]) == 2


def test_an_auto_job_starts_or_waits_by_the_rules(tmp_path):
    fake = tmp_path / "fake_siphon.py"
    fake.write_text(textwrap.dedent("""\
        import json, sys, time
        if "-j" in sys.argv:
            kind = "playlist" if any("list" in a for a in sys.argv) else "video"
            print(json.dumps([{"kind": "site", "source": "ytdlp", "title": "T",
                               "link": {"kind": kind, "live": False, "truncated": False}}]))
        else:
            time.sleep(30)
        """))
    r = jobs.Runner(tmp_path, 1, siphon_cmd=[sys.executable, str(fake)])

    def settled(url):
        j = r.submit({"url": url, "hold": "auto"}, allow_loopback=True)
        assert (j["status"], j["stage"]) == ("held", "inspecting")
        end = time.monotonic() + 15
        while queue.db().get(j["id"])["stage"] == "inspecting" and time.monotonic() < end:
            time.sleep(0.05)
        time.sleep(0.2)
        return queue.db().get(j["id"])

    assert settled("https://a.example/one")["status"] == "pending"
    held = settled("https://a.example/list")
    assert (held["status"], held["stage"], held["link"]["kind"]) == ("held", "ready", "playlist")
    assert r.set_settings({"intake": {"kinds": {"playlist": "start"}}})["intake"]["kinds"]["playlist"] == "start"
    assert settled("https://a.example/list2")["status"] == "pending"
    assert r.settings()["intake"]["kinds"]["gallery"] == "ask"  # the others keep their rule
    for bad in ({"kinds": {"playlist": "later"}}, {"kinds": {"podcast": "ask"}}, {"always_ask": 1}, {"x": 1}, []):
        with pytest.raises(jobs.BadRequest):
            r.set_settings({"intake": bad})


def test_json_output_names_the_link(monkeypatch, capsys, tmp_path):
    from siphon.resolve import Resolution

    monkeypatch.setattr(cli, "resolve", lambda url, *a, **k: Resolution(url, [site(_type="playlist")]))
    assert cli.main(["https://v.example/x", "-j", "--no-netcheck", "-o", str(tmp_path)]) == 0
    assert json.loads(capsys.readouterr().out)[0]["link"] == {"kind": "playlist", "live": False, "truncated": False}
