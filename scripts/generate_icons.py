#!/usr/bin/env python3
"""Генерирует иконки Litegram из assets/litegram_icon_source.png.

Запуск из корня репозитория:
    python scripts/generate_icons.py

Что делает:
  drawable-<dpi>/exteraless_icon.png            — legacy-иконка со скруглением
  drawable-<dpi>/exteraless_icon_background.png — фон adaptive icon (полное изображение)
  drawable-<dpi>/exteraless_icon_foreground.png — прозрачный передний слой
  drawable-<dpi>/exteraless_icon_monochrome.png — монохромный силуэт для themed icons
  mipmap-<dpi>/ic_launcher_exteraless.png       — legacy mipmap (API < 26)
  mipmap-<dpi>/ic_launcher_exteraless_round.png — круглая legacy-иконка
"""

from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "assets" / "litegram_icon_source.png"
RES = ROOT / "TMessagesProj" / "src" / "main" / "res"

# drawable: 108dp canvas
DRAWABLE_SIZES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
# mipmap: обычные размеры launcher-иконки
MIPMAP_SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

CORNER_RATIO = 0.22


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


def monochrome(src: Image.Image, size: int) -> Image.Image:
    """Белый силуэт: альфа из яркости, фон (тёмный) отсекается."""
    lum = fit(src.convert("L"), size)
    alpha = lum.point(lambda v: max(0, min(255, (v - 84) * 16)))
    out = Image.new("RGBA", (size, size), (255, 255, 255, 0))
    out.putalpha(alpha)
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

        icon.save(out_dir / "exteraless_icon_background.png")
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
