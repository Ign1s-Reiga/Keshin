#!/usr/bin/env python3
"""Keshin の最低限テクスチャを生成するスクリプト。

使い方: python3 tools/textures/gen_textures.py
出力先: mod/src/main/resources/assets/keshin/textures/ 以下

ドット絵は文字グリッドで定義しているので、色や形はこのファイルを直して再生成する。
"""
from __future__ import annotations

import math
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


# ------------------------------------------------------------------ スタンプ（参考動画の 8 種類。絵は Keshin で描いたもの）
# 256x256 で描いて縮める。頭の上に出す絵は 64x64（textures/stamp/）、ActionMenu のアイコンは 24x24
STAMPS = ["smile", "heart", "like", "sparkle", "celebrate", "question", "sleep", "tears"]
S_YELLOW = (255, 206, 60, 255)
S_YELLOW_EDGE = (214, 150, 24, 255)
S_INK = (74, 46, 22, 255)
S_CHEEK = (255, 158, 112, 255)
S_RED = (236, 66, 92, 255)
S_RED_EDGE = (176, 30, 60, 255)
S_BLUE = (78, 168, 244, 255)
S_BLUE_EDGE = (36, 104, 190, 255)
S_WHITE = (255, 255, 255, 255)
S_TEAR = (110, 196, 255, 255)


def stamp_canvas() -> tuple[Image.Image, ImageDraw.ImageDraw]:
    img = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
    return img, ImageDraw.Draw(img)


def stamp_face(d: ImageDraw.ImageDraw) -> None:
    d.ellipse([16, 16, 240, 240], fill=S_YELLOW, outline=S_YELLOW_EDGE, width=10)


def star_points(cx: float, cy: float, outer: float, inner: float, points: int) -> list[tuple[float, float]]:
    pts = []
    for k in range(points * 2):
        r = outer if k % 2 == 0 else inner
        a = math.pi / 2 + k * math.pi / points
        pts.append((cx + r * math.cos(a), cy - r * math.sin(a)))
    return pts


def stamp_images() -> dict[str, Image.Image]:
    out: dict[str, Image.Image] = {}

    img, d = stamp_canvas()  # スマイル
    stamp_face(d)
    d.ellipse([80, 84, 106, 124], fill=S_INK); d.ellipse([150, 84, 176, 124], fill=S_INK)
    d.arc([70, 96, 186, 196], 20, 160, fill=S_INK, width=14)
    d.ellipse([46, 136, 84, 160], fill=S_CHEEK); d.ellipse([172, 136, 210, 160], fill=S_CHEEK)
    out["smile"] = img

    img, d = stamp_canvas()  # ハート
    heart = []
    for i in range(120):
        t = i / 120 * 2 * math.pi
        x = 16 * math.sin(t) ** 3
        y = 13 * math.cos(t) - 5 * math.cos(2 * t) - 2 * math.cos(3 * t) - math.cos(4 * t)
        heart.append((128 + x * 7, 120 - y * 7))
    d.polygon(heart, fill=S_RED, outline=S_RED_EDGE, width=10)
    d.ellipse([62, 62, 100, 96], fill=(255, 196, 206, 255))
    out["heart"] = img

    img, d = stamp_canvas()  # いいね（親指）
    d.ellipse([16, 16, 240, 240], fill=S_BLUE, outline=S_BLUE_EDGE, width=10)
    d.rounded_rectangle([60, 124, 88, 200], radius=8, fill=(30, 80, 160, 255))
    d.rounded_rectangle([92, 118, 184, 200], radius=22, fill=S_WHITE)
    d.rounded_rectangle([108, 50, 146, 140], radius=19, fill=S_WHITE)
    for y in (140, 160, 180):
        d.line([(150, y), (184, y)], fill=(190, 214, 240, 255), width=4)
    out["like"] = img

    img, d = stamp_canvas()  # キラキラ
    d.polygon(star_points(116, 136, 100, 22, 4), fill=S_YELLOW, outline=S_YELLOW_EDGE, width=6)
    d.polygon(star_points(194, 62, 44, 11, 4), fill=S_YELLOW, outline=S_YELLOW_EDGE, width=4)
    d.polygon(star_points(206, 196, 30, 8, 4), fill=S_YELLOW, outline=S_YELLOW_EDGE, width=4)
    d.polygon(star_points(116, 136, 46, 10, 4), fill=(255, 246, 196, 255))
    out["sparkle"] = img

    img, d = stamp_canvas()  # お祝い（クラッカーと紙吹雪）
    d.polygon([(36, 226), (100, 92), (168, 160)], fill=(255, 150, 44, 255), outline=(200, 96, 20, 255))
    d.line([(70, 156), (124, 180)], fill=(255, 220, 90, 255), width=10)
    d.line([(86, 124), (146, 154)], fill=(255, 220, 90, 255), width=10)
    confetti = [((150, 52), S_RED), ((196, 92), S_BLUE), ((120, 36), (120, 210, 90, 255)), ((210, 150), (190, 110, 240, 255)),
                ((176, 30), S_YELLOW), ((226, 110), S_RED), ((160, 100), (120, 210, 90, 255))]
    for (x, y), color in confetti:
        d.rounded_rectangle([x - 10, y - 6, x + 10, y + 6], radius=3, fill=color)
    d.arc([120, 40, 230, 150], 200, 300, fill=S_BLUE, width=8)
    d.arc([140, 70, 250, 180], 230, 320, fill=S_RED, width=8)
    out["celebrate"] = img

    img, d = stamp_canvas()  # はてな
    d.ellipse([16, 16, 240, 240], fill=(150, 120, 236, 255), outline=(96, 70, 190, 255), width=10)
    d.arc([82, 44, 174, 136], 180, 90, fill=S_WHITE, width=26)
    d.line([(140, 130), (128, 146), (128, 162)], fill=S_WHITE, width=26)
    d.ellipse([112, 182, 144, 214], fill=S_WHITE)
    out["question"] = img

    img, d = stamp_canvas()  # Zzz
    for (x, y, s) in [(30, 110, 100), (140, 64, 64), (196, 28, 40)]:
        zig = [(x, y), (x + s, y), (x, y + s), (x + s, y + s)]
        d.line(zig, fill=(36, 60, 130, 255), width=max(8, s // 4) + 8, joint="curve")
        d.line(zig, fill=(150, 196, 255, 255), width=max(8, s // 4), joint="curve")
    out["sleep"] = img

    img, d = stamp_canvas()  # 涙
    stamp_face(d)
    d.arc([74, 92, 112, 124], 200, 340, fill=S_INK, width=10); d.arc([144, 92, 182, 124], 200, 340, fill=S_INK, width=10)
    d.arc([90, 160, 166, 210], 200, 340, fill=S_INK, width=12)
    for x in (82, 162):
        d.polygon([(x, 118), (x - 14, 150), (x + 14, 150)], fill=S_TEAR)
        d.ellipse([x - 15, 136, x + 15, 168], fill=S_TEAR)
    out["tears"] = img
    return out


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
    save(grid_image(PEN, PEN_PALETTE), "item/pen.png")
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
    for name, img in stamp_images().items():
        save(img.resize((64, 64), Image.LANCZOS), f"stamp/{name}.png")
        save(img.resize((24, 24), Image.LANCZOS), f"gui/action_menu/icon_stamp_{name}.png")
    save(stamp_images()["smile"].resize((24, 24), Image.LANCZOS), "gui/action_menu/icon_stamp.png")
    logo_path = ROOT / "mod/src/main/resources/keshin_logo.png"
    logo_path.parent.mkdir(parents=True, exist_ok=True)
    logo().save(logo_path)
    print("wrote", logo_path.relative_to(ROOT))


if __name__ == "__main__":
    main()
