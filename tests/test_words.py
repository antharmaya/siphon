"""Siphon's words in every language: nothing missing, nothing left in English by accident, every value in its place."""

import re
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

RES = Path(__file__).parent.parent / "android/app/src/main/res"
LANGUAGES = sorted(p.parent.name.removeprefix("values-") for p in RES.glob("values-*/strings.xml"))
# How many forms "how many" takes, as Android asks for them.
FORMS = {"ru": {"one", "few", "many", "other"}, "ar": {"zero", "one", "two", "few", "many", "other"}} | dict.fromkeys(("es", "fr", "pt"), {"one", "many", "other"}) | dict.fromkeys(("in", "vi", "th", "ja", "zh"), {"other"})
OWN_SCRIPT = {"hi": "ऀ-ॿ", "mr": "ऀ-ॿ", "te": "ఀ-౿", "ta": "஀-௿", "bn": "ঀ-৿", "th": "฀-๿", "ru": "а-яё", "ar": "؀-ۿ", "fa": "؀-ۿ", "ur": "؀-ۿ", "ja": "ぁ-ヿ一-鿿", "zh": "一-鿿"}


def words(folder: str) -> dict:
    out = {}
    for e in ET.parse(RES / folder / "strings.xml").getroot():
        if e.get("translatable") != "false":
            out[e.get("name")] = {i.get("quantity"): i.text or "" for i in e} if e.tag == "plurals" else e.text or ""
    return out


def slots(text: str) -> list[str]:
    return sorted(re.findall(r"%\d\$s|%%", text))


ENGLISH = words("values")


def test_the_app_offers_what_is_written():
    offered = re.findall(r'android:name="([\w-]+)"', (RES / "xml/locales_config.xml").read_text())
    assert {"in" if t == "id" else t.split("-")[0] for t in offered} == {"en", *LANGUAGES}
    listed = (RES.parent / "java/com/antharmaya/siphon/model/Words.kt").read_text().split("LANGUAGES = listOf(")[1].split("\n    )")[0]
    assert {t.split("-")[0] for t in re.findall(r'"([a-z]{2})" to', listed)} == {t.split("-")[0] for t in offered}


@pytest.mark.parametrize("lang", LANGUAGES)
def test_every_sentence_is_there_and_whole(lang):
    here = words(f"values-{lang}")
    assert here.keys() == ENGLISH.keys()
    for name, en in ENGLISH.items():
        mine = here[name]
        if isinstance(en, dict):
            assert mine.keys() == FORMS.get(lang, {"one", "other"}), name
            assert slots(mine["other"]) == slots(en["other"]), name
        else:
            assert slots(mine) == slots(en), (name, mine)
            assert mine.strip() or name == "small_numbers", name


@pytest.mark.parametrize("lang", OWN_SCRIPT)
def test_no_sentence_was_left_in_english(lang):
    for name, text in words(f"values-{lang}").items():
        for t in text.values() if isinstance(text, dict) else [text]:
            # Names, formats and folder names on disk stay as they are; a sentence of three words or more doesn't.
            if name not in {"folder_kind_line", "language_tag", "small_numbers"} and len(re.findall(r"[A-Za-z]{3,}", t)) >= 3:
                assert re.search(f"[{OWN_SCRIPT[lang]}]", t), (name, t)
