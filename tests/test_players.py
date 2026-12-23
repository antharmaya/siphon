"""An article with a player in it: the video is found in the finished page's frames, and asked for as the page's own."""

from siphon.models import Candidate
from siphon.resolve import Resolution, _players_if_empty, embed
from siphon.resolve.sniff import SniffResult
from siphon.ytdlp import Unsupported

PAGE = "https://help.example/how-to"
# The same frames as EmbedFinderTest.kt.
ARTICLE = """<main><h1>How to</h1>
<iframe title="Watch it" allow="autoplay; encrypted-media" allowfullscreen src="https://video.example/embed/abc?rel=1&amp;fs=1"></iframe>
<iframe class="lazy" data-src="//player.other.example/video/9" src="about:blank"></iframe>
<iframe src="https://www.captcha.example/recaptcha/anchor?k=1" allowfullscreen></iframe>
<iframe src="https://shop.example/newsletter"></iframe><iframe></iframe>
<iframe src="https://video.example/embed/abc?rel=1&amp;fs=1"></iframe></main>"""
PLAYERS = ["https://video.example/embed/abc?rel=1&fs=1", "https://player.other.example/video/9"]


def test_frames_are_players_an_extractor_knows():
    assert embed.frames(PAGE, ARTICLE, lambda u: "video" in u) == PLAYERS
    assert embed.parse_page(PAGE, ARTICLE, lambda u: "video" in u)[0] == PLAYERS


class Engine:
    def __init__(self):
        self.asked = []

    def probe(self, url, referer=None):
        self.asked.append((url, referer))
        if "other" in url:
            raise Unsupported("gone")
        return Candidate(url=url, kind="site", source="ytdlp", page_url=referer)


def found(players, candidates=()):
    res = Resolution(PAGE)
    res.candidates.extend(candidates)
    res.sniffed = SniffResult(PAGE, None, list(candidates), set(), 0, players=players)
    ydl = Engine()
    _players_if_empty(res, PAGE, ydl, lambda: "")
    return res, ydl


def test_a_page_with_nothing_of_its_own_gives_its_players_video():
    res, ydl = found(PLAYERS)
    assert res.best.url == PLAYERS[0]
    assert ydl.asked == [(p, PAGE) for p in PLAYERS], "each is asked as the page's own"
    assert [t[0] for t in res.tried] == ["embed", "embed"]


def test_what_the_page_plays_itself_comes_first():
    own = Candidate(url="https://help.example/v.m3u8", kind="hls", source="sniff", page_url=PAGE)
    res, ydl = found(PLAYERS, [own])
    assert res.best is own and not ydl.asked
