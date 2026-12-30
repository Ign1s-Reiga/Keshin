#!/usr/bin/env python3
"""Keshin の最低限テクスチャを生成するスクリプト。

使い方: python3 tools/textures/gen_textures.py
出力先: mod/src/main/resources/assets/keshin/textures/ 以下

ドット絵は文字グリッドで定義しているので、色や形はこのファイルを直して再生成する。
"""
from __future__ import annotations

import json
import math
import re
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "mod/src/main/resources/assets/keshin/textures"


def grid_image(rows: list[str], palette: dict[str, tuple[int, int, int, int]]) -> Image.Image:
    h = len(rows)
    w = len(rows[0])
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    for y, row in enumerate(rows):
        assert len(row) == w, f"row {y} has width {len(row)}, expected {w}"
        for x, ch in enumerate(row):
            if ch != ".":
                px[x, y] = palette[ch]
    return img


def save(img: Image.Image, rel: str) -> None:
    path = OUT / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path)
    print("wrote", path.relative_to(ROOT))


# ---------------------------------------------------------------- ブロック
# ミラーボタン: 石の枠に鏡面のボタン。上の LED で モード(オフ/LQ/HQ) を示す。
MIRROR_BUTTON = [
    "aaaaaaaaaaaaaaab",
    "acccccccccccccbb",
    "acddddddLLddddbb",
    "acddddddLLddddbb",
    "acdeeeeeeeeeedbb",
    "acdeffffffgffdbb",
    "acdefffffggffdbb",
    "acdeffffggfffdbb",
    "acdefffggffffdbb",
    "acdeffggfffffdbb",
    "acdefggffffffdbb",
    "acdeffffffffhdbb",
    "acdeeeeeeeeeedbb",
    "acddddddddddddbb",
    "abbbbbbbbbbbbbbb",
    "bbbbbbbbbbbbbbbb",
]
BASE_PALETTE = {
    "a": (168, 168, 172, 255),  # 枠ハイライト
    "b": (74, 74, 80, 255),  # 枠の影
    "c": (132, 132, 138, 255),  # 枠
    "d": (108, 108, 114, 255),  # 台座
    "e": (58, 66, 78, 255),  # 鏡の縁
    "f": (150, 196, 214, 255),  # 鏡面
    "g": (226, 246, 252, 255),  # 映り込み
    "h": (104, 150, 172, 255),  # 鏡面の影
}
LED = {
    "off": (52, 52, 56, 255),
    "lq": (232, 170, 48, 255),
    "hq": (88, 228, 236, 255),
}

# ---------------------------------------------------------------- アイテム
PEN = [
    "................",
    "............aa..",
    "...........abba.",
    "..........abbba.",
    ".........cbbba..",
    "........cddba...",
    ".......cddda....",
    "......cddda.....",
    ".....cddda......",
    "....cddda.......",
    "...eccda........",
    "...efca.........",
    "..egfe..........",
    "..hge...........",
    ".hh.............",
    "................",
]
PEN_PALETTE = {
    "a": (46, 32, 70, 255),  # 輪郭
    "b": (196, 92, 220, 255),  # キャップ
    "c": (60, 44, 92, 255),  # 胴の影
    "d": (132, 104, 228, 255),  # 胴
    "e": (90, 90, 96, 255),  # 口金
    "f": (190, 190, 198, 255),  # 口金ハイライト
    "g": (40, 40, 44, 255),  # ペン先
    "h": (255, 96, 176, 255),  # インク
}
# 染めた色を掛ける部分（キャップとインク）。ペンの絵（layer0）からは抜き、白っぽい色で layer1 に描く
PEN_INK = {"b": (210, 210, 210, 255), "h": (255, 255, 255, 255)}


def pen_layers() -> tuple[Image.Image, Image.Image]:
    body = grid_image([re.sub(r"[bh]", ".", row) for row in PEN], PEN_PALETTE)
    ink = grid_image([re.sub(r"[^bh]", ".", row) for row in PEN], PEN_INK)
    return body, ink


# 消しゴム: ペンと同じく左下から右上へ斜めに置いた、青いスリーブと桃色のゴム
ERASER_PALETTE = {
    "outline": (54, 40, 66, 255),
    "rubber": (244, 160, 184, 255),
    "rubber_light": (255, 206, 220, 255),
    "rubber_dark": (212, 118, 148, 255),
    "sleeve": (72, 120, 214, 255),
    "sleeve_light": (124, 170, 240, 255),
    "sleeve_dark": (46, 82, 164, 255),
}


def eraser() -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    sx, sy, ex, ey = 3.5, 12.5, 12.5, 3.5
    length = math.hypot(ex - sx, ey - sy)
    ax, ay = (ex - sx) / length, (ey - sy) / length  # 長さの向き
    nx, ny = -ay, ax  # 幅の向き（右下が正）
    for y in range(16):
        for x in range(16):
            u = (x + 0.5 - sx) * ax + (y + 0.5 - sy) * ay
            v = (x + 0.5 - sx) * nx + (y + 0.5 - sy) * ny
            if u < -1.0 or u > length + 1.0 or abs(v) > 2.6:
                continue
            if u < -0.2 or u > length + 0.2 or abs(v) > 1.9:
                px[x, y] = ERASER_PALETTE["outline"]
                continue
            part = "rubber" if u < length * 0.45 else "sleeve"
            shade = "_light" if v < -0.9 else "_dark" if v > 0.9 else ""
            px[x, y] = ERASER_PALETTE[part + shade]
    return img


def soft_disc(size: int, inner: float = 0.0) -> Image.Image:
    """白い円（[inner] が 0 より大きければ、内側の半径がその割合の輪）。縁はなめらかにする"""
    scale = 4
    big = Image.new("L", (size * scale, size * scale), 0)
    d = ImageDraw.Draw(big)
    pad = scale * 2
    d.ellipse([pad, pad, size * scale - 1 - pad, size * scale - 1 - pad], fill=255)
    if inner > 0:
        r = (size * scale / 2 - pad) * inner
        c = size * scale / 2
        d.ellipse([c - r, c - r, c + r, c + r], fill=0)
    alpha = big.resize((size, size), Image.LANCZOS)
    img = Image.new("RGBA", (size, size), (255, 255, 255, 0))
    img.putalpha(alpha)
    return img


def pen_line() -> Image.Image:
    """線の帯。幅の向き（縦）の端だけ少し薄くして、縁をなめらかに見せる"""
    alpha = [96, 200] + [255] * 12 + [200, 96]
    img = Image.new("RGBA", (4, len(alpha)), (255, 255, 255, 0))
    for y, a in enumerate(alpha):
        for x in range(4):
            img.putpixel((x, y), (255, 255, 255, a))
    return img


def save_blur_meta(rel: str) -> None:
    """なめらかに拡大縮小する（リニア）設定。端は繰り返さない"""
    path = OUT / (rel + ".mcmeta")
    path.write_text(json.dumps({"texture": {"blur": True, "clamp": True}}, indent=2) + "\n", encoding="utf-8", newline="\n")
    print("wrote", path.relative_to(ROOT))


# 壁ミラー（小は縦長、大は横に広い）
WALL_MIRROR_SMALL = [
    "................",
    "....aaaaaaaa....",
    "....abbbbbba....",
    "....abccccba....",
    "....abcdccba....",
    "....abcddcba....",
    "....abccddba....",
    "....abcccdba....",
    "....abccccba....",
    "....abcdccba....",
    "....abccdcba....",
    "....abcccdba....",
    "....abccccba....",
    "....abbbbbba....",
    "....aaaaaaaa....",
    "................",
]
WALL_MIRROR_LARGE = [
    "................",
    ".aaaaaaaaaaaaaa.",
    ".abbbbbbbbbbbba.",
    ".abccccccccccba.",
    ".abcdcccccdccba.",
    ".abcddccccddcba.",
    ".abccddccccddba.",
    ".abcccddccccdba.",
    ".abccccddccccba.",
    ".abcccccddcccba.",
    ".abccccccddccba.",
    ".abcccccccddcba.",
    ".abccccccccccba.",
    ".abbbbbbbbbbbba.",
    ".aaaaaaaaaaaaaa.",
    "................",
]
WALL_MIRROR_PALETTE = {
    "a": (60, 40, 28, 255),  # 枠の輪郭
    "b": (150, 104, 62, 255),  # 枠
    "c": (150, 196, 224, 255),  # 鏡
    "d": (232, 246, 255, 255),  # 鏡の光
}


# ---------------------------------------------------------------- GUI
def action_menu_ring(size: int = 128) -> Image.Image:
    """ActionMenu の背景リング。中心に空きを作り、外周と内周に細い線を引く。"""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = img.load()
    c = (size - 1) / 2
    r_out, r_in = size / 2 - 1, size * 0.2
    for y in range(size):
        for x in range(size):
            d = math.hypot(x - c, y - c)
            if r_in <= d <= r_out:
                edge = d > r_out - 1.5 or d < r_in + 1.5
                px[x, y] = (210, 230, 235, 220) if edge else (18, 22, 28, 190)
    return img


def action_menu_sector(size: int = 128, sectors: int = 6) -> Image.Image:
    """選択中の扇形のハイライト。真上を向いた 1 区画分で、コード側で回転させて使う。
    区画の幅は項目数で変わるので、項目数ごとに sector_<n>.png を作る（n=1 はリング全体）。"""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = img.load()
    c = (size - 1) / 2
    r_out, r_in = size / 2 - 2, size * 0.2 + 2
    half = math.pi / sectors
    for y in range(size):
        for x in range(size):
            dx, dy = x - c, y - c
            d = math.hypot(dx, dy)
            if not (r_in <= d <= r_out):
                continue
            ang = math.atan2(dx, -dy)  # 真上が 0
            if sectors == 1 or abs(ang) <= half:
                # 区画の境目は少し暗くして、隣との区切りを見せる
                edge = sectors > 1 and half - abs(ang) < 0.03
                px[x, y] = (52, 150, 116, 150) if edge else (72, 196, 150, 170)
    return img


def action_menu_cursor(size: int = 9) -> Image.Image:
    """ActionMenu のカーソル。白い点に暗い縁。"""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = img.load()
    c = (size - 1) / 2
    for y in range(size):
        for x in range(size):
            d = math.hypot(x - c, y - c)
            if d <= size / 2 - 0.5:
                px[x, y] = (255, 255, 255, 255) if d <= size / 2 - 2 else (20, 24, 30, 230)
    return img


ICON_PALETTE = {"#": (255, 255, 255, 255), "+": (255, 255, 255, 140)}
ICONS = {
    # 24x24 の白いアイコン
    "avatar": [
        "........................",
        "..........####..........",
        "........########........",
        ".......##########.......",
        ".......##########.......",
        "......############......",
        "......############......",
        ".......##########.......",
        ".......##########.......",
        "........########........",
        "..........####..........",
        "........................",
        "......############......",
        "....################....",
        "...##################...",
        "..####################..",
        "..####################..",
        "..####################..",
        "..####################..",
        "..####################..",
        "........................",
        "........................",
        "........................",
        "........................",
    ],
    "height": [
        "........................",
        "...........##...........",
        "..........####..........",
        ".........######.........",
        "........##.##.##........",
        "...........##.....####..",
        "...........##...........",
        "...........##.....##....",
        "...........##...........",
        "...........##.....####..",
        "...........##...........",
        "...........##.....##....",
        "...........##...........",
        "...........##.....####..",
        "...........##...........",
        "...........##.....##....",
        "...........##...........",
        "...........##.....####..",
        "........##.##.##........",
        ".........######.........",
        "..........####..........",
        "...........##...........",
        "........................",
        "........................",
    ],
    "mirror": [
        "........................",
        "....################....",
        "....#..............#....",
        "....#..........+...#....",
        "....#.........++...#....",
        "....#........++....#....",
        "....#.......++.....#....",
        "....#......++......#....",
        "....#.....++.......#....",
        "....#....++....+...#....",
        "....#...++....++...#....",
        "....#........++....#....",
        "....#.......++.....#....",
        "....#......++......#....",
        "....#..............#....",
        "....#..............#....",
        "....################....",
        "..........####..........",
        "..........####..........",
        "........########........",
        "......############......",
        "........................",
        "........................",
        "........................",
    ],
    "camera": [
        "........................",
        "........................",
        "........................",
        "........................",
        ".........######.........",
        "........########........",
        "..####################..",
        "..####################..",
        "..#######......#######..",
        "..######........######..",
        "..#####..######..#####..",
        "..#####..##++##..#####..",
        "..#####..#++++#..#####..",
        "..#####..#++++#..#####..",
        "..#####..##++##..#####..",
        "..#####..######..#####..",
        "..######........######..",
        "..#######......#######..",
        "..####################..",
        "..####################..",
        "........................",
        "........................",
        "........................",
        "........................",
    ],
    "settings": [
        "........................",
        "..........####..........",
        "..........####..........",
        "....##....####....##....",
        "...####..######..####...",
        "....################....",
        ".....##############.....",
        "....######....######....",
        "....#####......#####....",
        "..######........######..",
        "########........########",
        "########........########",
        "########........########",
        "..######........######..",
        "....#####......#####....",
        "....######....######....",
        ".....##############.....",
        "....################....",
        "...####..######..####...",
        "....##....####....##....",
        "..........####..........",
        "..........####..........",
        "........................",
        "........................",
    ],
    "close": [
        "........................",
        "........................",
        "........................",
        "....###..........###....",
        "....####........####....",
        ".....####......####.....",
        "......####....####......",
        ".......####..####.......",
        "........########........",
        ".........######.........",
        "..........####..........",
        ".........######.........",
        "........########........",
        ".......####..####.......",
        "......####....####......",
        ".....####......####.....",
        "....####........####....",
        "....###..........###....",
        "........................",
        "........................",
        "........................",
        "........................",
        "........................",
        "........................",
    ],
}


# ------------------------------------------------------------------ 図形で描くアイコン（24x24・白）
W = (255, 255, 255, 255)
H = (255, 255, 255, 140)


def canvas() -> tuple[Image.Image, ImageDraw.ImageDraw]:
    img = Image.new("RGBA", (24, 24), (0, 0, 0, 0))
    return img, ImageDraw.Draw(img)


def stick_body(d: ImageDraw.ImageDraw, head=(12, 5), torso=((12, 8), (12, 15))) -> None:
    """棒人間の頭と胴。腕と脚は呼ぶ側で描く"""
    d.ellipse([head[0] - 3, head[1] - 3, head[0] + 3, head[1] + 3], fill=W)
    d.line([torso[0], torso[1]], fill=W, width=3)


def legs(d: ImageDraw.ImageDraw, hip=(12, 15)) -> None:
    d.line([hip, (8, 22)], fill=W, width=2)
    d.line([hip, (16, 22)], fill=W, width=2)


def icon_shapes() -> dict[str, Image.Image]:
    out: dict[str, Image.Image] = {}

    img, d = canvas()  # 顔（表情）
    d.ellipse([2, 2, 21, 21], outline=W, width=2)
    d.rectangle([7, 8, 9, 10], fill=W); d.rectangle([14, 8, 16, 10], fill=W)
    d.arc([6, 9, 17, 18], 20, 160, fill=W, width=2)
    out["face"] = img

    img, d = canvas()  # エモート（人が手を上げる）
    stick_body(d); legs(d)
    d.line([(12, 10), (5, 4)], fill=W, width=2); d.line([(12, 10), (19, 13)], fill=W, width=2)
    out["emote"] = img

    img, d = canvas()  # ギミック（星）
    pts = []
    for k in range(10):
        r = 10 if k % 2 == 0 else 4
        a = math.pi / 2 + k * math.pi / 5
        pts.append((12 + r * math.cos(a), 12 - r * math.sin(a)))
    d.polygon(pts, fill=W)
    out["gimmick"] = img

    img, d = canvas()  # トグル（スイッチ）
    d.rounded_rectangle([2, 7, 21, 16], radius=4, outline=W, width=2)
    d.ellipse([12, 8, 19, 15], fill=W)
    out["toggle"] = img

    img, d = canvas()  # ボタン
    d.ellipse([3, 3, 20, 20], outline=W, width=2)
    d.ellipse([8, 8, 15, 15], fill=W)
    out["button"] = img

    img, d = canvas()  # サブメニュー（フォルダ）
    d.polygon([(2, 6), (9, 6), (11, 8), (21, 8), (21, 19), (2, 19)], outline=W, fill=H)
    out["submenu"] = img

    img, d = canvas()  # つまみ（円形）
    d.ellipse([2, 2, 21, 21], outline=W, width=2)
    d.pieslice([5, 5, 18, 18], -90, 120, fill=W)
    out["radial"] = img

    img, d = canvas()  # 2 軸・4 軸
    d.line([(12, 2), (12, 21)], fill=W, width=2); d.line([(2, 12), (21, 12)], fill=W, width=2)
    for (x, y) in [(12, 2), (12, 21), (2, 12), (21, 12)]:
        d.ellipse([x - 2, y - 2, x + 2, y + 2], fill=W)
    d.ellipse([14, 5, 19, 10], fill=H)
    out["axis"] = img

    # 体のエモート
    img, d = canvas()  # 手を振る
    stick_body(d); legs(d)
    d.line([(12, 10), (6, 14)], fill=W, width=2)
    d.line([(12, 10), (18, 6)], fill=W, width=2); d.line([(18, 6), (19, 1)], fill=W, width=2)
    d.arc([16, 0, 23, 7], 300, 30, fill=H, width=1)
    out["emote_wave"] = img

    img, d = canvas()  # 拍手（両手を合わせる）
    stick_body(d); legs(d)
    d.line([(12, 10), (8, 12)], fill=W, width=2); d.line([(8, 12), (11, 8)], fill=W, width=2)
    d.line([(12, 10), (16, 12)], fill=W, width=2); d.line([(16, 12), (13, 8)], fill=W, width=2)
    d.line([(4, 4), (6, 6)], fill=H); d.line([(20, 4), (18, 6)], fill=H)
    out["emote_clap"] = img

    img, d = canvas()  # お辞儀
    d.ellipse([13, 6, 19, 12], fill=W)
    d.line([(7, 9), (13, 11)], fill=W, width=3)
    d.line([(7, 9), (9, 15)], fill=W, width=2)
    d.line([(7, 9), (6, 22)], fill=W, width=2); d.line([(7, 9), (10, 22)], fill=W, width=2)
    out["emote_bow"] = img

    img, d = canvas()  # 指さし
    stick_body(d, head=(8, 5), torso=((8, 8), (8, 15))); legs(d, hip=(8, 15))
    d.line([(8, 10), (21, 9)], fill=W, width=2); d.line([(8, 10), (5, 14)], fill=W, width=2)
    out["emote_point"] = img

    img, d = canvas()  # ばんざい
    stick_body(d, head=(12, 8), torso=((12, 11), (12, 17)))
    d.line([(12, 17), (8, 23)], fill=W, width=2); d.line([(12, 17), (16, 23)], fill=W, width=2)
    d.line([(12, 12), (6, 2)], fill=W, width=2); d.line([(12, 12), (18, 2)], fill=W, width=2)
    out["emote_cheer"] = img

    img, d = canvas()  # 考える（あごに手、吹き出し）
    stick_body(d, head=(10, 8), torso=((10, 11), (10, 17)))
    d.line([(10, 17), (7, 23)], fill=W, width=2); d.line([(10, 17), (13, 23)], fill=W, width=2)
    d.line([(10, 13), (14, 14)], fill=W, width=2); d.line([(14, 14), (12, 10)], fill=W, width=2)
    d.ellipse([16, 1, 22, 6], outline=W); d.point((16, 8), fill=W); d.point((15, 10), fill=W)
    out["emote_think"] = img
    return out


def on_marker(size: int = 6) -> Image.Image:
    """オンのトグルの印（緑の点）"""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ImageDraw.Draw(img).ellipse([0, 0, size - 1, size - 1], fill=(72, 197, 150, 255))
    return img


# ------------------------------------------------------------------ スタンプ（参考動画の 8 種類。絵は Fluent Emoji）
# Microsoft の Fluent Emoji（MIT。fluent-emoji/LICENSE.txt）の Color の SVG（fluent-emoji/svg/。GitHub の microsoft/fluentui-emoji から取ったまま）を、
# resvg で 256x256 に描いたもの（fluent-emoji/<名前>.png）を縮める。頭の上に出す絵は 128x128（textures/stamp/）、ActionMenu のアイコンは 24x24。
# 絵文字は 😊 Smiling face with smiling eyes・❤️ Red heart・👍 Thumbs up（肌の色は既定）・✨ Sparkles・🎉 Party popper・❓ Red question mark・💤 Zzz・😢 Crying face
EMOJI = Path(__file__).resolve().parent / "fluent-emoji"
STAMPS = ["smile", "heart", "like", "sparkle", "celebrate", "question", "sleep", "tears"]


def stamp_images() -> dict[str, Image.Image]:
    return {name: Image.open(EMOJI / f"{name}.png").convert("RGBA") for name in STAMPS}


def logo(size: int = 128) -> Image.Image:
    """Mod 一覧用のロゴ。暗い角丸の四角に、アバターの横顔と鏡の板。"""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([4, 4, size - 5, size - 5], radius=20, fill=(24, 28, 40, 255))
    # 鏡
    d.rectangle([70, 22, 108, 98], fill=(58, 66, 78, 255))
    d.rectangle([74, 26, 104, 94], fill=(150, 196, 214, 255))
    d.polygon([(90, 30), (100, 30), (80, 90), (76, 90)], fill=(226, 246, 252, 255))
    # アバター（8px グリッドのドット絵）
    avatar = grid_image(ICONS["avatar"], {"#": (132, 104, 228, 255), "+": (132, 104, 228, 255)})
    avatar = avatar.resize((72, 72), Image.NEAREST)
    img.alpha_composite(avatar, (14, 40))
    # 下の帯
    d.rectangle([14, 108, size - 15, 112], fill=(72, 196, 150, 255))
    return img


def main() -> None:
    for mode, color in LED.items():
        palette = dict(BASE_PALETTE, L=color)
        save(grid_image(MIRROR_BUTTON, palette), f"block/mirror_button_{mode}.png")
    body, ink = pen_layers()
    save(body, "item/pen.png")
    save(ink, "item/pen_ink.png")
    save(eraser(), "item/eraser.png")
    for name, img in {"pen_line": pen_line(), "pen_dot": soft_disc(32), "eraser_ring": soft_disc(64, inner=0.82)}.items():
        save(img, f"misc/{name}.png")
        save_blur_meta(f"misc/{name}.png")
    save(grid_image(WALL_MIRROR_SMALL, WALL_MIRROR_PALETTE), "item/wall_mirror_small.png")
    save(grid_image(WALL_MIRROR_LARGE, WALL_MIRROR_PALETTE), "item/wall_mirror_large.png")
    save(action_menu_ring(), "gui/action_menu/ring.png")
    for n in range(1, 13):
        save(action_menu_sector(sectors=n), f"gui/action_menu/sector_{n}.png")
    save(action_menu_cursor(), "gui/action_menu/cursor.png")
    save(on_marker(), "gui/action_menu/on.png")
    for name, img in icon_shapes().items():
        save(img, f"gui/action_menu/icon_{name}.png")
    for name, rows in ICONS.items():
        save(grid_image(rows, ICON_PALETTE), f"gui/action_menu/icon_{name}.png")
    stamps = stamp_images()
    for name, img in stamps.items():
        save(img.resize((128, 128), Image.LANCZOS), f"stamp/{name}.png")
        save(img.resize((24, 24), Image.LANCZOS), f"gui/action_menu/icon_stamp_{name}.png")
    save(stamps["smile"].resize((24, 24), Image.LANCZOS), "gui/action_menu/icon_stamp.png")
    # Fluent Emoji の MIT ライセンスの文（絵と一緒に Mod に入れる）
    license_path = OUT / "stamp/fluent-emoji-LICENSE.txt"
    license_path.write_text((EMOJI / "LICENSE.txt").read_text(encoding="utf-8"), encoding="utf-8")
    print("wrote", license_path.relative_to(ROOT))
    logo_path = ROOT / "mod/src/main/resources/keshin_logo.png"
    logo_path.parent.mkdir(parents=True, exist_ok=True)
    logo().save(logo_path)
    print("wrote", logo_path.relative_to(ROOT))


if __name__ == "__main__":
    main()
