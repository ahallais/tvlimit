"""Builds the launcher icon, TV banner and in-app logo from TVOK.jpg. Usage: make_icons.py <bold font.ttf>"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
NAVY = (22, 41, 79)

def cut_out(path):
    """Turns the white outside the rounded frame into transparency, keeping the outline smooth."""
    src = Image.open(path).convert("RGB")
    img = Image.new("RGB", (src.width + 4, src.height + 4), "white")
    img.paste(src, (2, 2))
    marked = img.copy()
    outside = (1, 0, 0)  # must differ from white by more than the threshold, or nothing is filled
    for corner in [(0, 0), (img.width - 1, 0), (0, img.height - 1), (img.width - 1, img.height - 1)]:
        ImageDraw.floodfill(marked, corner, outside, thresh=540)
    out = img.convert("RGBA")
    px, mark = out.load(), marked.load()
    for y in range(img.height):
        for x in range(img.width):
            if mark[x, y] == outside:
                light = sum(px[x, y][:3]) / 3
                px[x, y] = NAVY + (max(0, min(255, round((250 - light) * 255 / (250 - sum(NAVY) / 3)))),)
    return out.crop(out.getchannel("A").point(lambda a: 255 * (a > 8)).getbbox())

def centered(canvas, logo, size):
    """Pastes the logo in the middle, fitted into size x size."""
    logo = logo.copy()
    logo.thumbnail((size, size), Image.LANCZOS)
    canvas.alpha_composite(logo, ((canvas.width - logo.width) // 2, (canvas.height - logo.height) // 2))
    return canvas

def save(img, name):
    (RES / name).parent.mkdir(parents=True, exist_ok=True)
    img.save(RES / name, optimize=True)

logo = cut_out(ROOT / "TVOK.jpg")
save(centered(Image.new("RGBA", (384, 384)), logo, 384), "drawable-nodpi/logo.png")
save(centered(Image.new("RGBA", (192, 192)), logo, 184), "mipmap-xxxhdpi/ic_launcher.png")
save(centered(Image.new("RGBA", (432, 432)), logo, 228), "mipmap-xxxhdpi/ic_launcher_foreground.png")

banner = Image.new("RGBA", (640, 360), (11, 23, 51, 255))
small = logo.copy()
small.thumbnail((210, 210), Image.LANCZOS)
font = ImageFont.truetype(sys.argv[1], 82)
left, top, right, bottom = font.getbbox("tvlimit")
x = (640 - small.width - 32 - (right - left)) // 2
banner.alpha_composite(small, (x, (360 - small.height) // 2))
ImageDraw.Draw(banner).text((x + small.width + 32 - left, (360 - bottom - top) // 2), "tvlimit", font=font, fill="white")
save(banner.convert("RGB"), "drawable-xxxhdpi/banner.png")
