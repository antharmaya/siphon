"""A page with no media that stands for one document: find the document and save that.

Scholarly and archive pages (arXiv, journals, institutional repositories, Zenodo) name their
file in standard markup that Google Scholar reads:

  <meta name="citation_pdf_url" content="https://.../paper.pdf">     Highwire Press tags
  <link rel="alternate" type="application/pdf" href="...">            an alternate format

Only those declared links are followed: guessing at "download" buttons would save the wrong
thing too often. The link must then answer as a file (resolve.direct), not as another page.
Runs only after every media resolver found nothing, so it costs one page fetch on a miss.
"""

from __future__ import annotations

import re
from urllib.parse import urljoin

import httpx

from .. import netcheck
from ..models import Candidate
from . import direct

_META = re.compile(r"<meta\b[^>]*>", re.I)
_LINK = re.compile(r"<link\b[^>]*>", re.I)
_ATTR = re.compile(r"""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
_DOC_META = ("citation_pdf_url", "eprints.document_url", "bepress_citation_pdf_url")
_MAX_PAGE = 2_000_000


def _attrs(tag: str) -> dict[str, str]:
    return {k.lower(): (a if a else b) for k, a, b in _ATTR.findall(tag)}


def links(page_url: str, html: str) -> list[str]:
    """Declared document links on a page, best first, absolute, without repeats."""
    found: list[str] = []
    for tag in _META.findall(html):
        a = _attrs(tag)
        if (a.get("name") or a.get("property") or "").lower() in _DOC_META and a.get("content"):
            found.append(urljoin(page_url, a["content"].strip()))
    for tag in _LINK.findall(html):
        a = _attrs(tag)
        rels = (a.get("rel") or "").lower().split()
        if "alternate" in rels and (a.get("type") or "").lower() == "application/pdf" and a.get("href"):
            found.append(urljoin(page_url, a["href"].strip()))
    seen: set[str] = set()
    return [u for u in found if u.startswith(("http://", "https://")) and not (u in seen or seen.add(u))]


def discover(url: str, proxy: str | None = None, timeout: float = 15) -> Candidate | None:
    """The document a page declares, as a file Candidate, or None. Never raises."""
    try:
        with httpx.Client(follow_redirects=True, timeout=timeout, proxy=proxy,
                          headers={"User-Agent": direct.UA},
                          event_hooks={"request": [netcheck.hop_guard(url)]}) as c:
            with c.stream("GET", url) as r:
                if r.status_code >= 400 or "html" not in r.headers.get("content-type", "").lower():
                    return None
                body = b""
                for chunk in r.iter_bytes():
                    body += chunk
                    if len(body) > _MAX_PAGE:
                        break
                page = str(r.url)
        html = body.decode(errors="replace")
    except (httpx.HTTPError, ValueError, netcheck.LocalNetworkRefused):
        return None
    for link in links(page, html)[:3]:
        try:
            cand = direct.probe(link, headers={"Referer": page}, proxy=proxy, timeout=timeout, page=url)
        except netcheck.LocalNetworkRefused:
            continue
        if cand is not None and cand.kind == "file":
            cand.page_url = url
            cand.source = "document"
            cand.note = f"document the page declares: {cand.filename or link}"
            return cand
    return None
