"""
Keshin のモーション（keshin-motion、設計書「モーション」）を作る。

    python tools/motions/make_motions.py

で core/src/main/resources/keshin/motions/ にモーションを書き出す。

VRChat SDK のアニメーション（proxy_ で始まるもの）は SDK の規約で VRChat の外では使えないので、読まない・写さない。
VRChat から借りるのは「立つ・歩く・走る・しゃがむ・跳ぶ・落ちる・座る」という状態の分け方だけ。
関節の角度は、歩行と走行の研究で広く知られている関節角度の変化の傾向
（股関節・膝・足首の曲げ、骨盤の回旋・傾き・上下）をもとに、Keshin が丸めた値で決めた。

角度の決まり（設計書「モーション」）:
- 骨ごとに [x, y, z]（度）。親の T ポーズの軸で z → y → x の順に回す
- 正の x は +Y を +Z へ倒す。脚では後ろへ（股関節を伸ばす・膝を曲げる・足首を伸ばす）、背骨では前へ
- 右の骨は、左の値を (x, -y, -z) にしたもの
- hips は腰の位置のずれで、腰の高さを 1 とする
"""

import json
import math
import os

OUT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "core", "src", "main", "resources", "keshin", "motions"))

# 体の寸法（腰の高さを 1 とする）。腰を上下させて足を地面に着けるのに使う
THIGH = 0.46  # 股関節から膝
SHIN = 0.46  # 膝から足首
ANKLE = 0.08  # 足首の高さ
HEEL = 0.05  # 足首からかかとまで（後ろ）
BALL = 0.17  # 足首から母指球まで（前）
HIP_HALF = 0.1  # 腰の中心から股関節まで（横）

BONES = [
    "hips", "spine", "chest", "neck", "head",
    "leftShoulder", "leftUpperArm", "leftLowerArm", "leftHand",
    "rightShoulder", "rightUpperArm", "rightLowerArm", "rightHand",
    "leftUpperLeg", "leftLowerLeg", "leftFoot", "leftToes",
    "rightUpperLeg", "rightLowerLeg", "rightFoot", "rightToes",
]


def curve(points, period=1.0):
    """(時刻, 値) を周期 [period] で繰り返し、Catmull-Rom でつないだ関数。Keshin の再生と同じつなぎ方"""
    pts = sorted(points)
    n = len(pts)

    def at(j):
        k = j % n
        return pts[k][0] + (j // n) * period, pts[k][1]

    def tangent(j):
        t0, v0 = at(j - 1)
        t2, v2 = at(j + 1)
        return (v2 - v0) / (t2 - t0)

    def f(t):
        t = t % period
        i = -1 if t < pts[0][0] else max(j for j in range(n) if pts[j][0] <= t)
        t1, p1 = at(i)
        t2, p2 = at(i + 1)
        h = t2 - t1
        s = (t - t1) / h
        s2, s3 = s * s, s * s * s
        return (2 * s3 - 3 * s2 + 1) * p1 + (s3 - 2 * s2 + s) * h * tangent(i) + (-2 * s3 + 3 * s2) * p2 + (s3 - s2) * h * tangent(i + 1)

    return f


def mirror(v):
    return [v[0], -v[1], -v[2]]


def rot(a, y, z):
    """x 軸の周りに a ラジアン回す（y, z だけ）。正で +Y を +Z へ倒す"""
    return y * math.cos(a) - z * math.sin(a), y * math.sin(a) + z * math.cos(a)


def foot_points(hips_x, leg, knee, foot):
    """股関節から見た、かかとと母指球の位置 (y, z)。角度は度で、x の決まりどおり（正で後ろへ）"""
    at = math.radians(hips_x + leg)
    ky, kz = rot(at, -THIGH, 0.0)
    a_s = at + math.radians(knee)
    sy, sz = rot(a_s, -SHIN, 0.0)
    ay, az = ky + sy, kz + sz
    af = a_s + math.radians(foot)
    hy, hz = rot(af, -ANKLE, -HEEL)
    by, bz = rot(af, -ANKLE, BALL)
    return [(ay + hy, az + hz), (ay + by, az + bz)], (ay, az)


def leg_heights(bones):
    """腰をずらさないときの、左右の足のいちばん低いところの高さ（地面を 0、腰の高さを 1 とする）と足首の前後の位置"""
    hips = bones["hips"]
    out = {}
    for side, sign in (("left", 1.0), ("right", -1.0)):
        # 右の骨は左右を反転して持っているので、x はそのまま使える。骨盤の z で股関節が上下する
        joint = 1.0 + sign * HIP_HALF * math.sin(math.radians(hips[2]))
        pts, ankle = foot_points(hips[0], bones[side + "UpperLeg"][0], bones[side + "LowerLeg"][0], bones[side + "Foot"][0])
        out[side] = (joint + min(p[0] for p in pts), ankle[1])
    return out


def ground(bones):
    """低いほうの足が地面に着くための、腰の上下のずれ"""
    h = leg_heights(bones)
    return -min(h["left"][0], h["right"][0])


def empty():
    return {b: [0.0, 0.0, 0.0] for b in BONES}


def head_level(b):
    """骨盤・背骨・胸の前後の傾きを首と頭で半分ずつ戻し、視線の向きを変えない"""
    pitch = b["hips"][0] + b["spine"][0] + b["chest"][0]
    yaw = b["hips"][1] + b["spine"][1] + b["chest"][1]
    b["neck"] = [-pitch / 2, -yaw / 2, 0.0]
    b["head"] = [-pitch / 2, -yaw / 2, 0.0]


def set_leg(b, side, thigh_forward, knee, ankle_dorsi, toes_up=0.0, abduct=0.0):
    """脚を、太ももの前への角度（鉛直から）・膝の曲げ・足首の背屈・つま先の反りで置く。左の値で書く"""
    leg = [-thigh_forward - b["hips"][0], 0.0, abduct]
    vals = {"UpperLeg": leg, "LowerLeg": [knee, 0.0, 0.0], "Foot": [-ankle_dorsi, 0.0, 0.0], "Toes": [-toes_up, 0.0, 0.0]}
    for k, v in vals.items():
        b[side + k] = v if side == "left" else mirror(v)


def set_arm(b, side, swing_back, lower, elbow, shoulder_back=0.0):
    """
    腕を、後ろへの振り・下ろす角度（T ポーズから）・肘の曲げで置く。左の値で書く。
    振りは胸に対する角度なので、上体を前へ倒した分だけ腕は後ろへ行く。真下に垂らすには倒した分を前へ振る
    """
    vals = {"Shoulder": [0.0, shoulder_back, 0.0], "UpperArm": [swing_back, 0.0, -lower], "LowerArm": [0.0, -elbow, 0.0], "Hand": [0.0, 0.0, 0.0]}
    for k, v in vals.items():
        b[side + k] = v if side == "left" else mirror(v)


# ---- 歩く ----------------------------------------------------------------------------------------
# 位相 0 は左足のかかとが着くとき。右脚は半周期ずらす

WALK_THIGH = curve([(0, 25), (0.10, 23), (0.30, 6), (0.50, -12), (0.60, -5), (0.73, 16), (0.87, 27)])
WALK_KNEE = curve([(0, 3), (0.12, 15), (0.38, 4), (0.50, 14), (0.62, 42), (0.72, 58), (0.84, 30), (0.95, 5)])
WALK_ANKLE = curve([(0, 0), (0.07, -6), (0.30, 5), (0.45, 9), (0.55, 0), (0.62, -15), (0.72, -3), (0.85, 2)])
WALK_TOES = curve([(0, 0), (0.40, 0), (0.52, 15), (0.60, 25), (0.68, 5), (0.78, 0)])


def walk(p):
    b = empty()
    b["hips"] = [2.0, -4 * math.cos(2 * math.pi * p), 3 * math.sin(2 * math.pi * (p + 0.05))]
    b["spine"] = [2.0, 3 * math.cos(2 * math.pi * p), -0.6 * b["hips"][2]]
    b["chest"] = [1.0, 3 * math.cos(2 * math.pi * p), -0.4 * b["hips"][2]]
    head_level(b)
    for side, q in (("left", p), ("right", p + 0.5)):
        set_leg(b, side, WALK_THIGH(q), WALK_KNEE(q), WALK_ANKLE(q), WALK_TOES(q))
        arm = math.cos(2 * math.pi * (q - 0.04))
        set_arm(b, side, -6 + 14 * arm, 78, 20 - 8 * arm, 2 * arm)
    return b, [0.012 * math.sin(2 * math.pi * (p + 0.05)), 0.0, 0.0]


# ---- 走る ----------------------------------------------------------------------------------------
# 位相 0 は左足が着くとき。0〜0.35 が左足の接地、0.35〜0.5 が両足の浮いている間

RUN_THIGH = curve([(0, 30), (0.10, 22), (0.25, 2), (0.36, -12), (0.45, -8), (0.58, 15), (0.72, 50), (0.82, 52), (0.93, 40)])
RUN_KNEE = curve([(0, 20), (0.12, 40), (0.27, 22), (0.36, 18), (0.50, 60), (0.62, 105), (0.72, 98), (0.85, 55), (0.95, 25)])
RUN_ANKLE = curve([(0, 2), (0.12, 16), (0.26, 6), (0.36, -24), (0.48, -14), (0.62, 0), (0.85, 6), (0.95, 3)])
RUN_TOES = curve([(0, 0), (0.22, 0), (0.30, 20), (0.37, 10), (0.45, 0)])
RUN_STANCE = 0.35
RUN_LIFT = 0.035


def run(p):
    b = empty()
    b["hips"] = [6.0, -7 * math.cos(2 * math.pi * p), 4 * math.sin(2 * math.pi * (p + 0.04))]
    b["spine"] = [4.0, 5 * math.cos(2 * math.pi * p), -0.6 * b["hips"][2]]
    b["chest"] = [2.0, 5 * math.cos(2 * math.pi * p), -0.4 * b["hips"][2]]
    head_level(b)
    for side, q in (("left", p), ("right", p + 0.5)):
        set_leg(b, side, RUN_THIGH(q), RUN_KNEE(q), RUN_ANKLE(q), RUN_TOES(q))
        arm = math.cos(2 * math.pi * (q - 0.04))
        set_arm(b, side, -14 + 34 * arm, 72, 88 - 14 * arm, 4 * arm)
    return b, [0.01 * math.sin(2 * math.pi * (p + 0.04)), 0.0, 0.0]


def run_contact(p):
    q = p % 0.5
    return q < RUN_STANCE


# ---- しゃがむ -------------------------------------------------------------------------------------

CROUCH_HIPS = 15.0
CROUCH_THIGH = 55.0
CROUCH_KNEE = 85.0


def crouch_base(b, breath):
    b["hips"] = [CROUCH_HIPS, 0.0, 0.0]
    b["spine"] = [10.0, 0.0, 0.0]
    b["chest"] = [5.0 - breath, 0.0, 0.0]
    head_level(b)


def crouch_idle(t):
    b = empty()
    breath = math.sin(2 * math.pi * t / 4)
    crouch_base(b, breath)
    for side in ("left", "right"):
        # 足の裏を地面と平らにする: 太もも（前へ）と膝で傾いた分を足首で戻す
        set_leg(b, side, CROUCH_THIGH, CROUCH_KNEE, CROUCH_KNEE - CROUCH_THIGH)
        set_arm(b, side, -35, 75, 20 + breath)
    return b, [0.0, 0.0, 0.0]


def crouch_walk(p):
    b = empty()
    crouch_base(b, 0.0)
    b["hips"][1] = -3 * math.cos(2 * math.pi * p)
    b["hips"][2] = 2 * math.sin(2 * math.pi * (p + 0.05))
    b["spine"][2] = -0.6 * b["hips"][2]
    b["chest"][2] = -0.4 * b["hips"][2]
    b["spine"][1] = 2 * math.cos(2 * math.pi * p)
    b["chest"][1] = 2 * math.cos(2 * math.pi * p)
    head_level(b)
    for side, q in (("left", p), ("right", p + 0.5)):
        thigh = CROUCH_THIGH - 5 + 0.75 * (WALK_THIGH(q) - 7)
        knee = CROUCH_KNEE - 5 + 0.6 * (WALK_KNEE(q) - 20)
        set_leg(b, side, thigh, knee, knee - thigh + 0.5 * WALK_ANKLE(q))
        arm = math.cos(2 * math.pi * (q - 0.04))
        set_arm(b, side, -35 + 10 * arm, 75, 25 - 5 * arm)
    return b, [0.008 * math.sin(2 * math.pi * (p + 0.05)), 0.0, 0.0]


# ---- 立つ ----------------------------------------------------------------------------------------

def idle(t):
    """4 秒で 1 回息をし、体重をゆっくり左右へ移す"""
    b = empty()
    w = math.sin(2 * math.pi * t / 4)
    breath = math.sin(2 * math.pi * t / 4 + 0.6)
    b["hips"] = [0.0, 0.0, 1.2 * w]
    b["spine"] = [1.5, 0.0, -0.6 * b["hips"][2]]
    b["chest"] = [-0.5 - breath, 0.0, -0.4 * b["hips"][2]]
    head_level(b)
    shift = 0.008 * w
    lean = math.degrees(math.asin(shift / (THIGH + SHIN)))
    for side, sign in (("left", 1.0), ("right", -1.0)):
        # 体重を乗せていない脚の膝を少し緩める
        knee = 3 + 4 * (1 - sign * w) / 2
        set_leg(b, side, knee / 2, knee, knee / 2)
        # 骨盤の傾きと腰の横のずれを脚で戻し、足を同じ場所に置いたままにする（左右とも同じ向きへ回す）
        b[side + "UpperLeg"][2] = -b["hips"][2] - lean
        set_arm(b, side, -4 + 1.5 * breath, 78 - 1.0 * breath, 14 + 2 * breath)
        b[side + "Shoulder"][2] = sign * 0.8 * (1 + breath) / 2
    return b, [shift, 0.0, 0.0]


# ---- 跳ぶ・落ちる・座る ------------------------------------------------------------------------------

def jump(_):
    b = empty()
    b["spine"] = [4.0, 0.0, 0.0]
    b["chest"] = [2.0, 0.0, 0.0]
    head_level(b)
    set_leg(b, "left", 35, 60, -15)
    set_leg(b, "right", 20, 45, -20)
    for side in ("left", "right"):
        set_arm(b, side, -15, 60, 25)
    return b, [0.0, 0.0, 0.0]


def fall(_):
    b = empty()
    b["spine"] = [-3.0, 0.0, 0.0]
    b["chest"] = [-2.0, 0.0, 0.0]
    head_level(b)
    set_leg(b, "left", 15, 25, -10)
    set_leg(b, "right", 5, 35, -15)
    for side in ("left", "right"):
        set_arm(b, side, -10, 45, 20)
    return b, [0.0, 0.0, 0.0]


SIT_DROP = -0.15


def sit(t):
    """乗り物に座る。脚を前へ出して少し開く（バニラの乗っている姿勢に近い形）"""
    b = empty()
    breath = math.sin(2 * math.pi * t / 4)
    b["spine"] = [-3.0, 0.0, 0.0]
    b["chest"] = [-breath, 0.0, 0.0]
    head_level(b)
    for side in ("left", "right"):
        set_leg(b, side, 85, 30, -15, abduct=8)
        set_arm(b, side, -35, 72, 35 + breath)
    return b, [0.0, SIT_DROP, 0.0]


# ---- 書き出し ------------------------------------------------------------------------------------

def feet_under(bones):
    """両足の足首の前後の位置の平均（腰の真下からのずれ）。止まった姿勢で足を体の下に置くのに使う"""
    h = leg_heights(bones)
    return (h["left"][1] + h["right"][1]) / 2


def build(name, fn, times, mode, cycle=False, cadence=None, length=None, loop=False):
    """
    [fn] を [times] で切ってキーにする。[mode] は腰の高さの決め方:
    "ground" は低いほうの足を地面に着ける、"run" は接地の間だけ着けて浮いている間は持ち上げる、
    "above" は足が地面より下に出ないところまで上げる（宙にいる姿勢。跳んだ直後や着く直前に地面へめり込まないように）、
    "keep" は fn のずれのまま
    """
    poses = [fn(t) for t in times]
    hips = []
    for (b, off) in poses:
        y = ground(b) if mode in ("ground", "run") else max(off[1], ground(b)) if mode == "above" else off[1]
        hips.append([off[0], y, off[2]])
    if mode == "run":
        contact = [run_contact(t) for t in times]
        n = len(times)
        for k in range(n):
            if contact[k]:
                continue
            a = k
            while not contact[a % n]:
                a -= 1
            c = k
            while not contact[c % n]:
                c += 1
            s = (k - a) / (c - a)
            base = hips[a % n][1] + (hips[c % n][1] - hips[a % n][1]) * s
            # 両足が浮いている間は、離れたときと着くときをつなぐ線より持ち上げる。足が地面にめり込まないようにもする
            hips[k][1] = max(base + RUN_LIFT * math.sin(math.pi * s), ground(poses[k][0]) + 0.01)
    if mode == "ground" and not cycle:
        # 止まった姿勢では、足首が腰の真下（立っているときと同じ所）に来るよう腰を前後にずらす
        for k, (b, _) in enumerate(poses):
            hips[k][2] = -feet_under(b)
    if mode == "ground" and cycle and name == "crouch-walk":
        shift = -sum(feet_under(b) for b, _ in poses) / len(poses)
        for h in hips:
            h[2] = shift
    check(name, poses, hips, mode)
    doc = {"format": "keshin-motion", "version": 1, "name": name}
    if cycle:
        doc["cycle"] = True
        doc["cadence"] = cadence
    else:
        doc["length"] = length
        if loop:
            doc["loop"] = True
    doc["keys"] = [round(t, 5) for t in times]
    doc["bones"] = {bone: [[round(v, 2) + 0.0 for v in b[bone]] for b, _ in poses] for bone in BONES}
    doc["hips"] = [[round(v, 4) + 0.0 for v in h] for h in hips]
    return doc


def check(name, poses, hips, mode):
    """足が地面にめり込まないこと。接地している足があれば地面の高さにあること"""
    lowest = []
    for (b, _), h in zip(poses, hips):
        legs = leg_heights(b)
        lowest.append(min(legs["left"][0], legs["right"][0]) + h[1])
    low = min(lowest)
    if mode in ("ground", "run", "above") and low < -0.005:
        raise SystemExit(f"{name}: 足が地面にめり込みます（{low:.4f}）")
    print(f"{name:12s} 腰の上下 {min(h[1] for h in hips):+.3f}〜{max(h[1] for h in hips):+.3f}  足のいちばん低いところ {low:+.4f}〜{max(lowest):+.4f}")


def write(doc):
    lines = ["{"]
    head = {k: v for k, v in doc.items() if k not in ("keys", "bones", "hips")}
    for k, v in head.items():
        lines.append(f"  {json.dumps(k)}: {json.dumps(v)},")
    lines.append(f'  "keys": {json.dumps(doc["keys"])},')
    lines.append('  "bones": {')
    names = list(doc["bones"])
    for i, bone in enumerate(names):
        comma = "," if i < len(names) - 1 else ""
        lines.append(f"    {json.dumps(bone)}: {json.dumps(doc['bones'][bone])}{comma}")
    lines.append("  },")
    lines.append(f'  "hips": {json.dumps(doc["hips"])}')
    lines.append("}")
    path = os.path.join(OUT, doc["name"] + ".json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def main():
    os.makedirs(OUT, exist_ok=True)
    cycle = [k / 24 for k in range(24)]
    docs = [
        build("idle", idle, [k * 0.25 for k in range(16)], "ground", length=4.0, loop=True),
        build("walk", walk, cycle, "ground", cycle=True, cadence=0.7),
        build("run", run, cycle, "run", cycle=True, cadence=0.7),
        build("crouch-idle", crouch_idle, [k * 0.5 for k in range(8)], "ground", length=4.0, loop=True),
        build("crouch-walk", crouch_walk, cycle, "ground", cycle=True, cadence=1.8),
        build("jump", jump, [0.0], "above", length=1.0),
        build("fall", fall, [0.0], "above", length=1.0),
        build("sit", sit, [k * 0.5 for k in range(8)], "keep", length=4.0, loop=True),
    ]
    for d in docs:
        write(d)
    print(f"{len(docs)} 個を {OUT} に書き出しました")


if __name__ == "__main__":
    main()
