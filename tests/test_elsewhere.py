from siphon.resolve.elsewhere import is_same


def test_the_same_video_has_the_same_name_and_length():
    promo = "The New Vimeo Player (You Know, For Videos)"
    assert not is_same(promo, 62, promo, 11), "a namesake of another length is another video"
    assert is_same(promo, 62, "Vimeo: the new Vimeo player, you know, for videos", 63)
    assert not is_same("Mountain", 60, "Mountain", 60), "one word names too many things"
