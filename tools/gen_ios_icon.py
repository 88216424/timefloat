"""把选定的 1024 原图缩成 iOS AppIcon 全套 PNG，放进 Assets.xcassets。

用法：先把 1024×1024 的图标原图（满铺、不透明、不带圆角）存成 AppIcon.appiconset/icon-1024.png，再运行本脚本。
原图是方案 A「三色环钟」：纯黑底上分成绿 / 橙 / 红三段弧的表圈 + 白色指针，
由 design/icons/build-icons.mjs 生成（SVG 原稿：design/icons/icon-a-ring-clock.svg）。
"""
import json
import os

from PIL import Image

# 路径跟着脚本走：仓库换位置或换机器也能用（写死绝对路径的话，脚本会在旧位置凭空建目录）
OUT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "ios", "TimeFloat", "Assets.xcassets"))
MASTER = 1024


def load_master(appicon):
    path = os.path.join(appicon, "icon-1024.png")
    if not os.path.exists(path):
        raise SystemExit("找不到 %s：先把 1024×1024 的图标原图存到这里" % path)
    img = Image.open(path).convert("RGB")
    if img.size != (MASTER, MASTER):
        raise SystemExit("原图必须是 %d×%d，现在是 %s" % (MASTER, MASTER, img.size))
    return img


def main():
    appicon = os.path.join(OUT, "AppIcon.appiconset")
    os.makedirs(appicon, exist_ok=True)

    master = load_master(appicon)

    # iPhone / iPad / App Store 经典全套
    specs = [
        ("iphone", "20x20", 2, 40), ("iphone", "20x20", 3, 60),
        ("iphone", "29x29", 2, 58), ("iphone", "29x29", 3, 87),
        ("iphone", "40x40", 2, 80), ("iphone", "40x40", 3, 120),
        ("iphone", "60x60", 2, 120), ("iphone", "60x60", 3, 180),
        ("ipad", "20x20", 1, 20), ("ipad", "20x20", 2, 40),
        ("ipad", "29x29", 1, 29), ("ipad", "29x29", 2, 58),
        ("ipad", "40x40", 1, 40), ("ipad", "40x40", 2, 80),
        ("ipad", "76x76", 1, 76), ("ipad", "76x76", 2, 152),
        ("ipad", "83.5x83.5", 2, 167),
        ("ios-marketing", "1024x1024", 1, 1024),
    ]

    images = []
    seen = {}
    for idiom, size, scale, px in specs:
        name = "icon-%s-%s@%dx.png" % (idiom, size.replace(".", "_"), scale)
        if px in seen:
            name = seen[px]
        else:
            master.resize((px, px), Image.LANCZOS).save(os.path.join(appicon, name))
            seen[px] = name
        images.append({"size": size, "idiom": idiom, "filename": name, "scale": "%dx" % scale})

    with open(os.path.join(appicon, "Contents.json"), "w", encoding="utf-8") as f:
        json.dump({"images": images,
                   "info": {"version": 1, "author": "xcode"}}, f, ensure_ascii=False, indent=2)

    with open(os.path.join(OUT, "Contents.json"), "w", encoding="utf-8") as f:
        json.dump({"info": {"version": 1, "author": "xcode"}}, f, ensure_ascii=False, indent=2)

    files = sorted(os.listdir(appicon))
    print("生成到:", appicon)
    print("文件数:", len(files))
    for n in files[:6]:
        print("   ", n, os.path.getsize(os.path.join(appicon, n)), "bytes")
    print("    ...")
    print("主图尺寸:", master.size, "模式:", master.mode)


if __name__ == "__main__":
    main()
