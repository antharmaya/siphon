"""The file an item's page names as it is sent."""

import pytest

from siphon.resolve import itempage


@pytest.mark.parametrize("html,want", [
    ('<video controls><source src="https://cdn.example/v/abc.mp4" type="video/mp4"></video>', "https://cdn.example/v/abc.mp4"),
    ('<video src="/stream/abc" controls></video>', "https://files.example/stream/abc"),
    ('<meta property="og:video:secure_url" content="https://cdn.example/x.webm">', "https://cdn.example/x.webm"),
    ('<a href="https://cdn.example/dl/x.mkv" download>Download</a><a href="https://cdn.example/other.mp4">x</a>', "https://cdn.example/dl/x.mkv"),
    ('<script>var player = {"file":"https:\\/\\/media.example\\/files\\/z.mp4?n=1"};</script>', "https://media.example/files/z.mp4?n=1"),
    ('<p>no video here</p><img src="/a.png">', None),
    ('<video src="http://192.168.1.1/a.mp4"></video>', None),  # a public page doesn't get to point into the local network
])
def test_the_file_an_item_page_plays(html, want):
    assert itempage.media_in("https://files.example/f/aa11", html) == want
