"""Any downloadable file, not only media: the file kind of link intake.

A page is a page (Content-Type text/html, or HTML bytes); anything else, or a response that
says Content-Disposition: attachment, is the file. Its name comes from the server.
"""

from __future__ import annotations

import tarfile

import pytest

from siphon.cli import main
from siphon.media import disposition_filename, ext_for_mime, is_page
from siphon.resolve import direct, document


def test_disposition_names():
    assert disposition_filename("attachment; filename=tool-1.0.tar.gz") == "tool-1.0.tar.gz"
    assert disposition_filename('inline; filename="42v2.pdf"') == "42v2.pdf"
    # filename* (RFC 5987) wins and keeps "+" as "+".
    assert disposition_filename("attachment; filename=\"r.pdf\"; filename*=UTF-8''r%C3%A9sum%C3%A9%20+%202026.pdf") \
        == "résumé + 2026.pdf"
    assert disposition_filename("attachment; filename*=ISO-8859-1''caf%E9.txt") == "café.txt"
    assert disposition_filename('attachment; filename="..\\\\..\\\\x.exe"') == "x.exe"
    assert disposition_filename('attachment; filename="/etc/passwd"') == "passwd"
    assert disposition_filename("attachment") is None
    assert disposition_filename(None) is None


def test_page_or_file():
    assert is_page("text/html; charset=utf-8")
    assert is_page("application/octet-stream", b"\n  <!DOCTYPE html><html>")
    assert not is_page("application/pdf", b"%PDF-1.4")
    assert not is_page("text/plain", b"plain")
    assert ext_for_mime("application/gzip") == "gz"
    assert ext_for_mime("application/vnd.android.package-archive") == "apk"
    assert ext_for_mime("application/octet-stream") == ""


def test_probe_finds_plain_files(site):
    b = site["base"]
    rel = direct.probe(f"{b}/dl/release")
    assert (rel.kind, rel.filename, rel.url) == ("file", "tool-1.0.tar.gz", f"{b}/dl/release"), rel
    pdf = direct.probe(f"{b}/paper/pdf/42")
    assert (pdf.filename, pdf.mime, pdf.size) == ("42v2.pdf", "application/pdf", len(b"%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n"))
    assert direct.probe(f"{b}/files/app.apk").filename == "app.apk"
    assert direct.probe(f"{b}/files/notes.txt").filename == "notes.txt"
    assert direct.probe(f"{b}/dl/report").filename == "résumé + 2026.pdf"
    assert direct.probe(f"{b}/files/download.php?id=3").filename == "download.pdf"
    # Mislabelled streams are streams, and a feed is left for yt-dlp to list.
    assert direct.probe(f"{b}/files/live").kind == "hls"
    assert direct.probe(f"{b}/files/podcast") is None
    # A login page claiming to be a PDF, and a real page, are not files.
    assert direct.probe(f"{b}/files/locked.pdf") is None
    assert direct.probe(f"{b}/paper.html") is None


def test_document_links_parse():
    html = ('<meta name="citation_pdf_url" content="/pdf/1">'
            '<link rel="alternate" type="application/pdf" href="https://x.org/2.pdf">'
            '<meta name="citation_pdf_url" content="/pdf/1"><link rel="stylesheet" href="/s.css">')
    assert document.links("https://x.org/abs/1", html) == ["https://x.org/pdf/1", "https://x.org/2.pdf"]
    assert document.links("https://x.org/", "<html><video src=a.mp4></html>") == []


def test_document_discover(site):
    c = document.discover(f"{site['base']}/paper.html")
    assert c and (c.kind, c.source, c.filename) == ("file", "document", "42v2.pdf")
    assert c.page_url.endswith("/paper.html")


def test_cli_saves_release_under_its_own_name(site, tmp_path):
    out = tmp_path / "out"
    assert main([f"{site['base']}/dl/release", "-o", str(out), "-q"]) == 0
    saved = out / "tool-1.0.tar.gz"
    assert saved.read_bytes() == (site["root"] / "plain" / "tool.tar.gz").read_bytes()
    with tarfile.open(saved) as tf:
        assert tf.getnames() == ["tool/run.sh"]


def test_cli_saves_pdf_and_apk(site, tmp_path):
    out = tmp_path / "out"
    assert main([f"{site['base']}/paper/pdf/42", "-o", str(out), "-q"]) == 0
    assert (out / "42v2.pdf").read_bytes().startswith(b"%PDF-")
    assert main([f"{site['base']}/files/app.apk", "-o", str(out), "-q"]) == 0
    assert (out / "app.apk").read_bytes()[:2] == b"PK"


def test_cli_landing_page_saves_its_paper(site, tmp_path):
    out = tmp_path / "out"
    assert main([f"{site['base']}/paper.html", "-o", str(out), "-q"]) == 0
    assert (out / "42v2.pdf").read_bytes().startswith(b"%PDF-")


@pytest.fixture
def public_localhost(monkeypatch):
    """Pretend "localhost" is a public host, so the test site's 127.0.0.1 is more local than it."""
    from siphon import netcheck

    real = netcheck.scope
    monkeypatch.setattr(netcheck, "scope", lambda h: 0 if h == "localhost" else real(h))


def test_a_plain_file_redirect_to_a_more_local_network_is_never_requested(site, tmp_path, public_localhost):
    # A plain file keeps the address that was asked for, so comparing the two addresses can't see where
    # the redirect went: every hop has to be checked before it is sent.
    from siphon.download import LocalNetworkRefused, download
    from siphon.models import Candidate
    from siphon.resolve import direct, document

    port, seen = site["base"].rsplit(":", 1)[1], site["server"].RequestHandlerClass.seen
    inner = "/files/notes.txt?probe=inward"
    link = f"http://localhost:{port}/redir?to={site['base']}{inner}"
    with pytest.raises(LocalNetworkRefused, match="more local"):
        direct.probe(link)
    # The same link at download time: refused, and not handed to yt-dlp (ydl=None would fail the test).
    c = Candidate(url=link, kind="file", source="direct", page_url=link, filename="notes.txt")
    with pytest.raises(LocalNetworkRefused, match="more local"):
        download(c, tmp_path, None, 4, None)
    assert document.discover(link) is None
    assert any(s.startswith("/redir") for s in seen), "the first hop should have been made"
    assert inner not in seen
    assert list(tmp_path.iterdir()) == []


def test_the_command_refuses_such_a_link_in_one_line(site, tmp_path, public_localhost, capsys):
    port = site["base"].rsplit(":", 1)[1]
    link = f"http://localhost:{port}/redir?to={site['base']}/files/notes.txt?probe=cli"
    assert main(["-o", str(tmp_path), link]) == 1
    assert "more local network" in " ".join(capsys.readouterr().err.split())
    assert "/files/notes.txt?probe=cli" not in site["server"].RequestHandlerClass.seen


def test_a_redirect_on_the_same_network_still_downloads(site, tmp_path):
    from siphon.download import download
    from siphon.resolve import direct

    c = direct.probe(f"{site['base']}/redir?to={site['base']}/files/notes.txt")
    assert c is not None
    assert download(c, tmp_path, None, 4, None)[0].read_bytes() == (site["root"] / "plain/notes.txt").read_bytes()
