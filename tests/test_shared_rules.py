"""The engine against tests/shared/link_rules.json; android's SharedRulesTest.kt reads the same file."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from siphon import intake, media, netcheck

RULES = json.loads((Path(__file__).parent / "shared" / "link_rules.json").read_text(encoding="utf-8"))


@pytest.mark.parametrize("r", RULES["responses"], ids=lambda r: r["why"])
def test_what_a_response_is(r):
    head, disp = r["head"].encode(), r.get("disposition")
    saved = media.is_attachment(disp)
    what = None if saved else media.stream_or_listing(head)
    if what:
        got = "listing" if what == "listing" else "stream"
    else:
        got = "page" if media.is_page(r["type"], head) and not saved else "file"
    assert got == r["is"]
    if got == "file":
        name = media.file_name(disp, r["type"], r["url"])
        want = r["name"]
        assert name.endswith(want[1:]) if want.startswith("*") else name == want


@pytest.mark.parametrize("ip,scope", RULES["network_scopes"].items())
def test_network_scopes(ip, scope):
    assert netcheck.scope(ip) == scope


@pytest.mark.parametrize("r", RULES["intake"], ids=lambda r: r["why"])
def test_start_or_ask(r):
    link = intake.Link(r["kind"], live=r.get("live", False), truncated=r.get("truncated", False))
    assert intake.decide(link, {"always_ask": r.get("always_ask", False), "kinds": r.get("kinds", {})}) == r["do"]


def test_default_rules():
    assert intake.DEFAULTS == RULES["defaults"]
