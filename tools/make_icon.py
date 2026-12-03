# Original launcher icon (no game art): a gold diamond on deep blue. Run: python3 -I tools/make_icon.py <res dir>
import sys, os
from PIL import Image, ImageDraw
res = sys.argv[1]
for d, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
    S = px * 4
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    g = ImageDraw.Draw(im)
    g.rounded_rectangle((0, 0, S - 1, S - 1), radius=S // 5, fill=(19, 29, 51, 255))
    c, r = S // 2, int(S * 0.30)
    g.polygon([(c, c - r), (c + r, c), (c, c + r), (c - r, c)], fill=(230, 184, 74, 255))
    r2 = int(r * 0.5)
    g.polygon([(c, c - r2), (c + r2, c), (c, c + r2), (c - r2, c)], fill=(19, 29, 51, 255))
    out = os.path.join(res, "mipmap-" + d); os.makedirs(out, exist_ok=True)
    im.resize((px, px), Image.LANCZOS).save(os.path.join(out, "ic_launcher.png"))
