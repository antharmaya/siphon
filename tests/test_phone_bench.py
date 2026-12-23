"""The computer's side of measuring a phone: lists in, numbers out. No phone is needed here."""

import importlib.util
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
_spec = importlib.util.spec_from_file_location("phone_bench", ROOT / "scripts/phone_bench.py")
bench = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(bench)


def r(n, outcome="got_it", kind="social", **k):
    return {"n": n, "link": {"url": f"https://a.example/{n}", "kind": kind}, "outcome": outcome, **k}


def test_lists_in_both_forms(tmp_path):
    plain = tmp_path / "mine.txt"
    plain.write_text("this one failed https://a.example/x\n\nmagnet:?xt=urn:btih:abc\nno link\n")
    assert [x["url"] for x in bench.load(plain)] == ["https://a.example/x", "magnet:?xt=urn:btih:abc"]
    public = bench.load(ROOT / "eval/public-corpus.toml") + bench.load(ROOT / "eval/public-phone.toml")
    assert len(public) > 25 and not {k for x in public for k in x} - bench.FIELDS
    assert sum("fails" in x for x in public) >= 3, "links that must be refused belong in the list"


def test_what_was_shared_is_read_with_whatever_is_around_it():
    text = 'Siphon test\n{"phone":"A 1","android":"17","app":"0.7.8"}\n' + json.dumps(r(1)) + "\n{broken\n" + json.dumps(r(0, "failed")) + "\n" + json.dumps(r(1, "app_closed"))
    phone, rs = bench.results(text)
    assert phone["phone"] == "A 1"
    assert [(x["n"], x["outcome"]) for x in rs] == [(0, "failed"), (1, "app_closed")], "the last word on a link counts"


def test_the_numbers():
    rs = [r(i, lookMs=1000 * i, doneMs=9000, stillMs=500, bytes=2_000_000, netBytes=3_000_000) for i in range(1, 11)]
    rs += [r(11, "refused_rightly"), r(12, "asked_sign_in"), r(13, "app_closed"), r(14, untrue=["went back from 9% to 3%"])]
    m = bench.measure(rs)
    assert (m["links"], m["right"], m["door"], m["closed"], m["untrue"]) == (14, 12, 1, 1, 1)
    assert (m["look"], m["look_worst"], m["done"], m["byte"], m["extra"]) == (5.5, 9.0, 9.0, None, 1.5)
    said = bench.table({"phone": "A 1"}, rs)
    assert "12/14" in said and "went back" in said and "asked_sign_in" in said


def test_two_runs_side_by_side():
    old = [r(1), r(2, "failed"), r(3), r(9)]
    new = [r(1, "too_slow", reason="The site took too long"), r(2), r(3)]
    said = bench.against(old, new)
    assert said.startswith("3 links in both")
    assert "lost: got_it -> too_slow" in said and "won: failed -> got_it" in said
