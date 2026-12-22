"""Puts the app's real screens (android ReadmeShots test) into phones for the README.

Run: README_PICS=<photos> ./gradlew testDebugUnitTest --tests '*ReadmeShots' in android/, then
     uv run --with pillow python assets/shots.py
"""

from pathlib import Path

from PIL import Image, ImageDraw

HERE = Path(__file__).parent
SRC = HERE.parent / "android/app/build/readme"


def phone(name: str, width: int = 560) -> Image.Image:
    shot = Image.open(SRC / f"{name}.png").convert("RGB")
    h = round(shot.height * width / shot.width)
    shot = shot.resize((width, h), Image.LANCZOS)
    k, edge = 3, 11  # drawn three times larger, so the curves come out smooth
    size = (width + 2 * edge, h + 2 * edge)
    big = Image.new("L", (size[0] * k, size[1] * k), 0)
    ImageDraw.Draw(big).rounded_rectangle((0, 0, big.width - 1, big.height - 1), 74 * k, fill=255)
    inner = Image.new("L", (width * k, h * k), 0)
    ImageDraw.Draw(inner).rounded_rectangle((0, 0, inner.width - 1, inner.height - 1), 64 * k, fill=255)
    out = Image.new("RGBA", size, (0, 0, 0, 0))
    out.paste(Image.new("RGB", size, (38, 45, 59)), (0, 0), big.resize(size, Image.LANCZOS))
    out.paste(shot, (edge, edge), inner.resize((width, h), Image.LANCZOS))
    return out


def row(names: tuple[str, ...], to: str, gap: int = 44) -> None:
    phones = [phone(n) for n in names]
    out = Image.new("RGBA", (sum(p.width for p in phones) + gap * (len(phones) - 1), phones[0].height), (0, 0, 0, 0))
    x = 0
    for p in phones:
        out.paste(p, (x, 0), p)
        x += p.width + gap
    (HERE / "shots").mkdir(exist_ok=True)
    out.save(HERE / "shots" / to, quality=86, method=6)


if __name__ == "__main__":
    row(("home", "post", "video", "library"), "phones.webp")
    row(("arriving", "looking", "settings", "downloads"), "more.webp")
