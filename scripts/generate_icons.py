#!/usr/bin/env python3
"""Генерирует иконки Litegram из assets/litegram_icon_source.png.

Запуск из корня репозитория:
    python scripts/generate_icons.py

Что делает:
  drawable-<dpi>/exteraless_icon.png            — логотип для экранов «О программе»
  drawable-<dpi>/exteraless_icon_background.png — фон adaptive icon (арт + мягкое поле)
  drawable-<dpi>/exteraless_icon_foreground.png — прозрачный передний слой
  drawable-<dpi>/exteraless_icon_monochrome.png — монохромный силуэт для themed icons
  mipmap-<dpi>/ic_launcher_exteraless.png       — legacy mipmap (API < 26)
  mipmap-<dpi>/ic_launcher_exteraless_round.png — круглая legacy-иконка
"""

from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "assets" / "litegram_icon_source.png"
RES = ROOT / "TMessagesProj" / "src" / "main" / "res"

# drawable: 108dp canvas
DRAWABLE_SIZES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
# mipmap: обычные размеры launcher-иконки
MIPMAP_SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

CORNER_RATIO = 0.22

# Adaptive icon: лаунчер показывает только центральные ~72 из 108dp,
# поэтому арт кладём не на весь холст, а с полем — иначе он «приближен».
ART_SCALE = 0.72
FEATHER = 0.08
MONO_SCALE = 0.78


def fit(img: Image.Image, size: int) -> Image.Image:
    return img.resize((size, size), Image.LANCZOS)


def rounded_mask(size: int, radius: int) -> Image.Image:
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        (0, 0, size - 1, size - 1), radius=radius, fill=255
    )
    return mask


def circle_mask(size: int) -> Image.Image:
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size - 1, size - 1), fill=255)
    return mask


def blurred_cover(img: Image.Image, size: int) -> Image.Image:
    """Размытая заливка на весь холст — чтобы поле вокруг арта не было плоским."""
    small = fit(img, max(2, size // 16)).filter(ImageFilter.GaussianBlur(size / 96))
    return small.resize((size, size), Image.LANCZOS)


def adaptive_background(src: Image.Image, size: int) -> Image.Image:
    base = blurred_cover(src, size).convert("RGBA")
    art_size = max(1, int(round(size * ART_SCALE)))
    art = fit(src, art_size).convert("RGBA")

    # мягкий край: арт растворяется в размытом фоне без видимого квадрата
    edge = max(1, int(round(art_size * FEATHER)))
    mask = Image.new("L", (art_size, art_size), 0)
    ImageDraw.Draw(mask).rectangle(
        (edge, edge, art_size - 1 - edge, art_size - 1 - edge), fill=255
    )
    mask = mask.filter(ImageFilter.GaussianBlur(edge * 0.6))

    offset = (size - art_size) // 2
    base.paste(art, (offset, offset), mask)
    return base


def monochrome(src: Image.Image, size: int) -> Image.Image:
    """Белый силуэт центрального самолётика без звёзд на фоне."""
    art_size = max(1, int(round(size * MONO_SCALE)))
    lum = fit(src.convert("L"), art_size)
    alpha = lum.point(lambda v: max(0, min(255, (v - 84) * 16)))
    silhouette = alpha.point(lambda v: 255 if v else 0)
    ImageDraw.floodfill(silhouette, (art_size // 2, art_size // 2), 128)
    silhouette = silhouette.point(lambda v: 255 if v == 128 else 0)
    alpha = ImageChops.multiply(alpha, silhouette)
    out = Image.new("RGBA", (size, size), (255, 255, 255, 0))
    layer = Image.new("L", (size, size), 0)
    layer.paste(alpha, ((size - art_size) // 2, (size - art_size) // 2))
    out.putalpha(layer)
    return out


def main() -> None:
    src = Image.open(SRC).convert("RGB")

    for dpi, size in DRAWABLE_SIZES.items():
        out_dir = RES / f"drawable-{dpi}"
        out_dir.mkdir(parents=True, exist_ok=True)

        icon = fit(src, size)
        legacy = icon.convert("RGBA")
        legacy.putalpha(rounded_mask(size, int(size * CORNER_RATIO)))
        legacy.save(out_dir / "exteraless_icon.png")

        adaptive_background(src, size).save(out_dir / "exteraless_icon_background.png")
        Image.new("RGBA", (size, size), (0, 0, 0, 0)).save(
            out_dir / "exteraless_icon_foreground.png"
        )
        monochrome(src, size).save(out_dir / "exteraless_icon_monochrome.png")

    for dpi, size in MIPMAP_SIZES.items():
        out_dir = RES / f"mipmap-{dpi}"
        out_dir.mkdir(parents=True, exist_ok=True)

        icon = fit(src, size)
        legacy = icon.convert("RGBA")
        legacy.putalpha(rounded_mask(size, int(size * CORNER_RATIO)))
        legacy.save(out_dir / "ic_launcher_exteraless.png")

        round_icon = icon.convert("RGBA")
        round_icon.putalpha(circle_mask(size))
        round_icon.save(out_dir / "ic_launcher_exteraless_round.png")

    print("icons generated")


if __name__ == "__main__":
    main()
