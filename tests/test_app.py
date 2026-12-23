"""The desktop app against a real engine, rendered offscreen. Skipped without the [app] extra."""

import os
import time

import pytest

pytest.importorskip("PySide6")
os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

from PySide6.QtWidgets import QApplication  # noqa: E402

from siphon import client  # noqa: E402
from siphon.app.model import PROGRESS, SIZE, STATUS, JobsFilter, JobsModel, display_name, human_eta  # noqa: E402


@pytest.fixture(scope="module")
def qapp():
    return QApplication.instance() or QApplication([])


def wait_for(qapp, cond, timeout=10):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        qapp.processEvents()
        if cond():
            return True
        time.sleep(0.02)
    return False


def test_model_updates_rows_in_place_and_filters(qapp):
    m, f = JobsModel(), JobsFilter()
    f.setSourceModel(m)
    m.reset([{"id": "a1", "url": "https://x.com/a/status/1", "status": "done", "files": ["/d/clip.mp4"], "size": 2048,
              "category": "disc"},
             {"id": "b2", "url": "https://cdn.example.org/big.iso", "status": "active", "stage": "downloading"}])
    assert m.data(m.index(0, 0)) == "clip.mp4" and m.data(m.index(0, SIZE)) == "2.00 KiB"
    changed = []
    m.dataChanged.connect(lambda a, b: changed.append(a.row()))
    m.upsert({"id": "b2", "status": "active", "progress": {"percent": 40.0, "done": 400, "total": 1000, "speed": 100}},
             live_only=True)
    assert changed == [1] and m.data(m.index(1, PROGRESS)) == 40.0 and m.rows[1]["url"]  # url kept on a live tick
    assert m.data(m.index(1, STATUS)) == "Downloading"
    f.set(status="done")
    assert f.rowCount() == 1
    f.set(status=None, category="disc")
    assert f.rowCount() == 1
    f.set(category=None, text="big.iso")
    assert f.rowCount() == 1
    m.remove("a1")
    assert m.index_of == {"b2": 0}
    assert display_name({"url": "https://cdn.example.org/big.iso"}) == "cdn.example.org/big.iso"
    assert human_eta(3725) == "1h 02m" and human_eta(None) == ""


def test_window_follows_the_engine_and_sends_commands(qapp, box, monkeypatch):
    app, base, _ = box
    app.runner.stop()  # jobs stay queued: we are testing the window, not downloads
    from siphon import serve
    from siphon.app.window import MainWindow
    eng = client.Engine(base, serve.api_token())
    eng.status = eng.call("GET", "/status")
    win = MainWindow(eng)
    try:
        assert wait_for(qapp, lambda: "connected" in win.conn_label.text())
        job = eng.call("POST", "/jobs", {"url": "https://a.example/one", "category": "talks"})
        assert wait_for(qapp, lambda: job["id"] in win.model.index_of)  # arrived as a live event
        assert wait_for(qapp, lambda: any(win.cat_root.child(i).text(0) == "talks" for i in range(win.cat_root.childCount())))
        win.table.selectRow(0)
        win._each("pause")
        assert wait_for(qapp, lambda: win.model.rows[win.model.index_of[job["id"]]]["status"] == "paused")
        # A failed job: the General tab offers Retry and explains; the Log tab asks the engine for the log.
        from siphon import queue
        queue.db().update(job["id"], status="error", error="HTTP 403", tried=[["ytdlp", "no: 403 (0.4s)"]])
        win.table.selectRow(0)
        assert wait_for(qapp, lambda: not win.retry_btn.isHidden() and "ytdlp: no: 403" in win.general.text())
        win.details.setCurrentWidget(win.log)
        assert wait_for(qapp, lambda: win.log.toPlainText() == "(no log yet)")
        # Settings changed elsewhere (the CLI, another window) show up here; changed here, they reach the engine.
        eng.call("PATCH", "/settings", {"concurrency": 3, "rate_limit": 2 << 20})
        assert wait_for(qapp, lambda: win.at_once.value() == 3 and win.limit.currentData() == 2 << 20)
        win.at_once.setValue(5)
        assert wait_for(qapp, lambda: eng.call("GET", "/settings")["concurrency"] == 5)
        eng.call("DELETE", f"/jobs/{job['id']}")
        assert wait_for(qapp, lambda: job["id"] not in win.model.index_of)
    finally:
        win.stream.stop()


def test_launcher_entry_and_autostart(tmp_path, monkeypatch):
    from siphon.app import desktop
    monkeypatch.setenv("HOME", str(tmp_path))
    made = desktop.install("/opt/my tools/siphon", autostart=True)
    entry = desktop.launcher_path().read_text()
    assert "Exec='/opt/my tools/siphon' app\n" in entry and "Icon=siphon" in entry
    assert "--hidden" in desktop.autostart_path().read_text()  # at login: tray only
    assert desktop.icon_path().read_text().lstrip().startswith("<")
    desktop.install("/usr/bin/siphon", autostart=False)
    assert not desktop.autostart_path().exists()  # turning autostart off removes it
    assert set(desktop.remove()) == {desktop.launcher_path(), desktop.icon_path()} and len(made) == 3


def test_review_before_download(qapp, box, site):
    """Added with review: the engine inspects the link, the Review tab shows it, Start downloads it."""
    from siphon import serve
    from siphon.app.window import MainWindow
    app, base, out = box
    eng = client.Engine(base, serve.api_token())
    eng.status = eng.call("GET", "/status")
    win = MainWindow(eng)
    try:
        job = eng.call("POST", "/jobs", {"url": site["base"] + "/media/clip.mp4", "hold": True, "dest": "device"})
        assert wait_for(qapp, lambda: job["id"] in win.model.index_of)
        row = lambda: win.model.rows[win.model.index_of[job["id"]]]  # noqa: E731
        assert wait_for(qapp, lambda: row().get("stage") == "ready", timeout=60), row()
        assert row()["status"] == "held"  # inspected, nothing downloaded
        win.table.selectRow(win.proxy.mapFromSource(win.model.index(win.model.index_of[job["id"]], 0)).row())
        assert wait_for(qapp, lambda: win.details.currentWidget() is win.review and win.review.start.isEnabled())
        win.review.start.click()
        assert wait_for(qapp, lambda: row().get("status") == "done", timeout=60), row()
        assert row()["files"] and os.path.exists(row()["files"][0])
    finally:
        win.stream.stop()


def test_the_first_window_asks_where_downloads_go(qapp, tmp_path, monkeypatch):
    from PySide6.QtWidgets import QFileDialog

    from siphon import paths
    from siphon.app.folder import FolderDialog, ask_once
    home = tmp_path / "home"
    (home / "Downloads").mkdir(parents=True)
    (home / "Films").mkdir()
    monkeypatch.setenv("HOME", str(home))
    monkeypatch.delenv("SIPHON_DOWNLOAD_DIR", raising=False)
    monkeypatch.delenv("XDG_CONFIG_HOME", raising=False)
    monkeypatch.setattr(paths, "CONFIG", tmp_path / "state/config.json")
    d = FolderDialog()
    assert d.usual.isChecked() and d.usual.text() == "~/Downloads"
    if to := os.environ.get("SIPHON_SHOT"):
        d.show()
        qapp.processEvents()
        d.grab().save(to)
    monkeypatch.setattr(QFileDialog, "getExistingDirectory", lambda *a, **k: "")
    d.another.setChecked(True)
    assert d.usual.isChecked(), "the folder window was closed: back to the usual one"
    monkeypatch.setattr(QFileDialog, "getExistingDirectory", lambda *a, **k: str(home / "Films"))
    d.browse.click()
    assert d.another.isChecked() and d.another.text() == "~/Films"
    (home / "Films").rmdir()
    home.chmod(0o500)
    d.ok.click()
    assert paths.chosen_downloads() is None and "can't be made" in d.problem.text()
    home.chmod(0o700)
    d.ok.click()
    assert d.result() and paths.chosen_downloads() == str(home / "Films")
    monkeypatch.setattr(FolderDialog, "exec", lambda self: pytest.fail("asked twice"))
    ask_once()
