"""Where downloads go: asked once, kept for the command line, the app and the browser button, and never guessed around."""

import json
import os
import subprocess
import sys
from pathlib import Path

import pytest

from siphon import cli, paths, queue, setup


@pytest.fixture
def fresh(tmp_path, monkeypatch):
    """A computer where nobody was asked yet."""
    home = tmp_path / "home"
    (home / "Downloads").mkdir(parents=True)
    monkeypatch.setenv("HOME", str(home))
    monkeypatch.delenv("SIPHON_DOWNLOAD_DIR", raising=False)
    monkeypatch.delenv("XDG_CONFIG_HOME", raising=False)
    monkeypatch.setattr(paths, "CONFIG", tmp_path / "state/config.json")
    return home


def answers(monkeypatch, *said):
    said = list(said)
    monkeypatch.setattr("builtins.input", lambda *_: said.pop(0))
    for s in (sys.stdin, sys.stderr):
        monkeypatch.setattr(s, "isatty", lambda: True, raising=False)
    return said


def args(**k):
    return cli.build_parser().parse_args(["https://example.com/v", *[x for a, b in k.items() for x in (f"--{a}", b)]])


def test_a_person_is_asked_once(fresh, monkeypatch):
    left = answers(monkeypatch, "")
    assert cli._outdir(args()) == fresh / "Downloads" and not left
    assert cli._outdir(args()) == fresh / "Downloads", "the second time nobody is asked"
    assert cli._outdir(args(output="/tmp/x")) == Path("/tmp/x")
    assert paths.chosen_downloads() == str(fresh / "Downloads"), "one time elsewhere doesn't change the answer"


def test_a_wrong_folder_is_said_and_asked_again(fresh, monkeypatch):
    (fresh / "a-file").write_text("x")
    answers(monkeypatch, "3", "Videos", "3", "~/no/such/place", "3", "~/a-file", "3", "~/Films")
    assert setup.ask_folder() == str(fresh / "Films") and (fresh / "Films").is_dir()


def test_the_folder_one_is_in(fresh, monkeypatch):
    answers(monkeypatch, "2")
    assert cli._outdir(args()) == Path(".")
    assert queue.default_outdir() == fresh / "Downloads", "the engine is in no folder of its own"


def test_enter_keeps_the_answer_there_is(fresh, monkeypatch):
    for kept in ("~/Films", ".", "~/Downloads"):
        now = paths.choose_downloads(kept)
        answers(monkeypatch, "")
        assert setup.ask_folder() == now == paths.chosen_downloads()


def test_a_script_is_never_asked(fresh, monkeypatch):
    monkeypatch.setattr("builtins.input", lambda *_: pytest.fail("asked a script"))
    monkeypatch.setattr(sys.stdin, "isatty", lambda: False, raising=False)
    assert cli._outdir(args()) == Path(".") and paths.chosen_downloads() is None
    r = subprocess.run([sys.executable, "-m", "siphon", "setup", "folder"], stdin=subprocess.DEVNULL, capture_output=True, text=True,
                       env={**os.environ, "SIPHON_STATE": str(fresh / "s")}, timeout=60)
    assert r.returncode == 0 and "~/Downloads" in r.stderr


def test_a_missing_folder_is_never_replaced_by_another(fresh, monkeypatch):
    gone = fresh / "disk"
    gone.mkdir()
    paths.choose_downloads(gone)
    gone.rmdir()
    assert cli._outdir(args()) is None and not gone.exists()
    assert queue.default_outdir() == gone, "the job says so; it doesn't go somewhere else"


def test_the_computers_own_name_for_downloads(fresh):
    (fresh / ".config").mkdir()
    (fresh / "Téléchargements").mkdir()
    (fresh / ".config/user-dirs.dirs").write_text('XDG_DOWNLOAD_DIR="$HOME/Téléchargements"\n')
    assert paths.suggested_downloads() == fresh / "Téléchargements"


def test_files_from_the_folder_before_are_still_handed_out(fresh):
    from siphon.serve import App

    (fresh / "A").mkdir()
    (fresh / "B").mkdir()
    paths.choose_downloads(fresh / "A")
    app = App(queue.default_outdir)
    paths.choose_downloads(fresh / "B")
    assert app.outdir == fresh / "B" and app.roots() == [fresh / "B", fresh / "A"]
    assert App(fresh / "A").roots() == [fresh / "A"], "named on the command line, only that one"
    assert json.loads(paths.CONFIG.read_text())["downloads"] == str(fresh / "B")
