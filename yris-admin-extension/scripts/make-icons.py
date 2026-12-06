"""어드민 확장 아이콘 만들기 (SPEC-FDH-230-ext §3.5, SD-29).

Yris 로고(`assets/yris-logo.png`, yris-admin-web `public/images/yris-logo.png`와 같은 파일)를 정사각형에
맞추고 어드민 표시를 더해 `public/icons/icon-{16,32,48,128}.png`를 쓴다.

- 48·128: 아래쪽에 「ADMIN」 띠
- 16·32: 오른쪽 아래에 「A」 표지

크게 그린 뒤 줄여 가장자리를 부드럽게 한다. 다시 만들 때: `npm run icons`(Pillow 필요).
"""

from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "assets" / "yris-logo.png"
OUT = ROOT / "public" / "icons"
ADMIN = (185, 28, 28, 255)  # #b91c1c — 팝업 ADMIN 표지와 같은 색
WHITE = (255, 255, 255, 255)
SCALE = 8
FONTS = [
    "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
]


def font(size: int) -> ImageFont.FreeTypeFont:
    for path in FONTS:
        if Path(path).exists():
            return ImageFont.truetype(path, size)
    raise SystemExit("굵은 글꼴을 찾지 못했다 — FONTS에 경로를 더한다")


def logo_fit(size: int) -> Image.Image:
    """로고를 size×size 칸 가운데에 비율 그대로 맞춘다."""
    logo = Image.open(SOURCE).convert("RGBA")
    ratio = min(size / logo.width, size / logo.height)
    fitted = logo.resize(
        (round(logo.width * ratio), round(logo.height * ratio)), Image.LANCZOS
    )
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.alpha_composite(
        fitted, ((size - fitted.width) // 2, (size - fitted.height) // 2)
    )
    return canvas


def centered_text(draw: ImageDraw.ImageDraw, box, text: str, face) -> None:
    left, top, right, bottom = box
    l, t, r, b = draw.textbbox((0, 0), text, font=face)
    x = left + (right - left - (r - l)) / 2 - l
    y = top + (bottom - top - (b - t)) / 2 - t
    draw.text((x, y), text, font=face, fill=WHITE)


def band_icon(size: int) -> Image.Image:
    big = size * SCALE
    canvas = logo_fit(big)
    draw = ImageDraw.Draw(canvas)
    band = round(big * 0.27)
    radius = round(big * 0.08)
    draw.rounded_rectangle((0, big - band, big - 1, big - 1), radius=radius, fill=ADMIN)
    centered_text(draw, (0, big - band, big, big), "ADMIN", font(round(band * 0.72)))
    return canvas.resize((size, size), Image.LANCZOS)


def corner_icon(size: int) -> Image.Image:
    big = size * SCALE
    canvas = logo_fit(big)
    draw = ImageDraw.Draw(canvas)
    dot = round(big * 0.5)
    box = (big - dot, big - dot, big - 1, big - 1)
    draw.rounded_rectangle(box, radius=round(dot * 0.28), fill=ADMIN)
    centered_text(draw, box, "A", font(round(dot * 0.78)))
    return canvas.resize((size, size), Image.LANCZOS)


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    for size in (16, 32):
        corner_icon(size).save(OUT / f"icon-{size}.png", optimize=True)
    for size in (48, 128):
        band_icon(size).save(OUT / f"icon-{size}.png", optimize=True)
    print(f"아이콘 4개를 {OUT.relative_to(ROOT)}에 썼다")


if __name__ == "__main__":
    main()
