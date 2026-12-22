"""A site is called out of reach only when it is (2026-12-22: Instagram was, for an IPv6 address the network didn't carry)."""

from siphon import netcheck as n


def test_any_address_that_answers_is_enough(monkeypatch):
    monkeypatch.setattr(n, "system_resolve", lambda h, p=443: ["2a03:2880::1", "57.144.122.34"])
    monkeypatch.setattr(n, "tcp_ok", lambda ip, port=443, timeout=3: ":" not in ip)
    monkeypatch.setattr(n, "doh_resolve", lambda *a, **k: 1 / 0)
    assert n.check("https://www.instagram.com/p/x/").ok


def test_a_site_that_answers_is_never_called_blocked(monkeypatch):
    monkeypatch.setattr(n, "system_resolve", lambda h, p=443: [])
    monkeypatch.setattr(n, "tcp_ok", lambda *a, **k: False)
    monkeypatch.setattr(n, "_answers", lambda url: True)
    assert n.check("https://site.example/x").ok


def test_one_that_does_not_is(monkeypatch):
    monkeypatch.setattr(n, "system_resolve", lambda h, p=443: ["10.10.34.36"])
    monkeypatch.setattr(n, "doh_resolve", lambda h, timeout=5: ["93.184.216.34"])
    monkeypatch.setattr(n, "tcp_ok", lambda ip, port=443, timeout=3: ip.startswith("93."))
    monkeypatch.setattr(n, "_answers", lambda url: False)
    r = n.check("https://site.example/x")
    assert not r.ok and r.layer == "dns"
