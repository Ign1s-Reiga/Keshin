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
- hips は腰の位置のずれで、脚の長さ（T ポーズでの股関節の高さ）を 1 とする
"""

import json
import math
import os

OUT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "core", "src", "main", "resources", "keshin", "motions"))

# 体の寸法（脚の長さ＝股関節の高さを 1 とする）。腰を上下させて足を地面に着けるのに使う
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
    """腰をずらさないときの、左右の足のいちばん低いところの高さ（地面を 0、股関節の高さを 1 とする）と足首の前後の位置"""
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


# 手首の反りの範囲（度）。背屈（手の甲の側へ反らせる）が正
WRIST_LIMIT = (-30.0, 60.0)


def toward(front, lower):
    """体の横（左の腕では +X）から前（+Z）へ front 度回し、水平から下へ lower 度下げた向き。左の値で書く"""
    c = math.cos(math.radians(lower))
    return [c * math.cos(math.radians(front)), -math.sin(math.radians(lower)), c * math.sin(math.radians(front))]


def dot(a, b):
    return sum(a[i] * b[i] for i in range(3))


def unit(v):
    n = math.sqrt(dot(v, v))
    return [x / n for x in v]


def upper_arm(upper, roll):
    """上腕の向き（toward の (前への角度, 下への角度)）と、自分の軸のまわりのひねり（度）の回転行列"""
    return mul(mul(mat_y(-upper[0]), mat_z(-upper[1])), mat_x(roll))


def point_arm(b, side, upper, roll, elbow, twist, wrist):
    """
    腕を、上腕の向き（toward の (前への角度, 下への角度)）・上腕のひねり・肘の曲げ・前腕のひねり・手首の反り（度）で置く。左の値で書く。
    上腕のひねりは肩の内旋が正で、0 のとき肘は上腕の前（T ポーズで +Z の側。横へ伸ばした腕なら前）へ曲がり、正にすると下へ、負にすると上へ曲がる。
    前腕のひねりは回内（T ポーズで下を向いた手のひらを後ろへ回す向き）が正、手首の反りは背屈（手の甲の側へ反らせる）が正。
    前腕のひねりは手の骨で回す（肘の骨で回すと、肘を 90° より曲げたところで角度の表し方が入れ替わり、キーの間を混ぜられないので）
    """
    vals = {"Shoulder": [0.0, 0.0, 0.0], "UpperArm": to_euler(upper_arm(upper, roll)), "LowerArm": [0.0, -elbow, 0.0], "Hand": [twist, 0.0, wrist]}
    for k, v in vals.items():
        b[side + k] = v if side == "left" else mirror(v)


def palm_twist(upper, roll, elbow, palm):
    """point_arm の腕で、手のひらを palm の向き（toward）へ向ける前腕のひねりと手首の反り（度）。前腕と直交しない分を手首の反りで（WRIST_LIMIT の範囲で）寄せる"""
    # 手のひらの向きを、肘で曲げたあとの前腕の軸で見る（x が手の先の向き、−y が T ポーズの手のひら）
    t = apply(transpose(mul(upper_arm(upper, roll), mat_y(-elbow))), toward(*palm))
    wrist = max(WRIST_LIMIT[0], min(WRIST_LIMIT[1], math.degrees(math.asin(min(max(t[0], -1.0), 1.0)))))
    return math.degrees(math.atan2(-t[2], -t[1])), wrist


def fore_bend(upper, fore):
    """上腕の向き upper と前腕の向き fore（どちらも toward の (前への角度, 下への角度)）から、point_arm の上腕のひねりと肘（度）。前腕がその向きになるだけ肘を曲げ、そちらへ曲がるよう上腕をひねる"""
    u = toward(*upper)
    f = toward(*fore)
    along = dot(u, f)
    elbow = math.degrees(math.acos(min(max(along, -1.0), 1.0)))
    u0 = upper_arm(upper, 0.0)
    # 肘を曲げると前腕は上腕の前（ひねる前は u0·(0, 0, 1)）へ向かうので、その前が前腕の向きの上腕に直交する成分へ来るようひねる
    bend = unit([f[i] - along * u[i] for i in range(3)])
    roll = math.degrees(math.atan2(-dot(bend, apply(u0, [0.0, 1.0, 0.0])), dot(bend, apply(u0, [0.0, 0.0, 1.0]))))
    return roll, elbow


def arm_keys(keys):
    """
    (位相, 上腕の向き・上腕のひねり・肘・手のひらの向き) のキーを、手のひらの向きを前腕のひねりと手首の反りに直したキーにする。
    上腕のひねりと肘の代わりに前腕の向き（fore_front・fore_lower）を書いたキーは、fore_bend で上腕のひねりと肘に直す。
    キーの間は手のひらの向きではなくひねりと反りで混ぜる（向きで混ぜると、途中で手のひらが前腕の先や元を向いて手首が大きく反る）。上腕と前腕のひねりは前のキーから近い回り方でつなぐ
    """
    out = []
    for p, c in keys:
        upper = (c["upper_front"], c["upper_lower"])
        roll, elbow = fore_bend(upper, (c["fore_front"], c["fore_lower"])) if "fore_front" in c else (c["roll"], c["elbow"])
        twist, wrist = palm_twist(upper, roll, elbow, (c["palm_front"], c["palm_lower"]))
        if out:
            prev = out[-1][1]
            twist += 360.0 * round((prev["twist"] - twist) / 360.0)
            roll += 360.0 * round((prev["roll"] - roll) / 360.0)
        out.append((p, {"upper_front": c["upper_front"], "upper_lower": c["upper_lower"], "roll": roll, "elbow": elbow, "twist": twist, "wrist": wrist}))
    for name in ("twist", "roll"):
        if abs(out[-1][1][name] - out[0][1][name]) > 180.0:
            raise SystemExit(f"腕のキー: 最後のキーから最初のキーへの {name} が半周を超えます")
    return out


# ---- 足の運び ------------------------------------------------------------------------------------
# 歩く・走る・しゃがみ歩きは、足首の通り道を決めてから脚の角度を逆に解く。
# 足が地面に着いている間は、足は地面の同じ所にあり（かかと → 足の裏 → 母指球の順に転がる）、腰から見ると後ろへ動く。
# 腰は、地面に着いている脚が決めた膝の曲げで届くいちばん高いところに置く。


def smoothstep(s):
    s = min(max(s, 0.0), 1.0)
    return s * s * (3 - 2 * s)


def hermite(p0, v0, p1, v1, s):
    s2, s3 = s * s, s * s * s
    return (2 * s3 - 3 * s2 + 1) * p0 + (s3 - 2 * s2 + s) * v0 + (-2 * s3 + 3 * s2) * p1 + (s3 - s2) * v1


class Gait:
    """
    足の運び。長さは脚の長さ（股関節の高さ）を 1 とし、位相は 1 周期を 1 とする（0 で左のかかとが着く。右は半周期遅れ）。

    - stride: 1 周期に体が進む距離。足が地面に着いている間、足は腰から見てこの速さで後ろへ動く
    - stance: 足が地面に着いている割合
    - land: 着くときのかかとの前後の位置（股関節から前が正）
    - contact_pitch: 着くときの足の傾き（度。負でつま先が上）。flat_at で足の裏が地面に着く
    - heel_off: かかとが上がり始める位相。足が離れるときの傾きは toeoff_pitch（正でつま先が下）
    - lift: 足を前へ運ぶ間に足首を上げる高さ。足首の曲げは、離れるときの角度 → まっすぐ → 着くときの角度と移す
    - knee: 足が地面に着いている間の膝の曲げ（度、位相の関数）
    - flight_lift: 両足が浮く走りで、浮いている間に腰を持ち上げる高さ
    """

    def __init__(self, stride, stance, land, contact_pitch, flat_at, heel_off, toeoff_pitch, lift, knee, flight_lift=0.0):
        self.stride = stride
        self.stance = stance
        self.land = land
        self.contact_pitch = contact_pitch
        self.flat_at = flat_at
        self.heel_off = heel_off
        self.toeoff_pitch = toeoff_pitch
        self.lift = lift
        self.knee = knee
        self.flight_lift = flight_lift

    def pitch(self, u):
        if u < self.flat_at:
            return self.contact_pitch * (1 - smoothstep(u / self.flat_at))
        if u < self.heel_off:
            return 0.0
        s = (u - self.heel_off) / (self.stance - self.heel_off)
        return self.toeoff_pitch * s ** 1.3

    def planted(self, u):
        """足が地面に着いている間の、足首の高さ・前後の位置・足の傾き。かかとか母指球を軸に転がる"""
        p = self.pitch(u)
        r = math.radians(p)
        heel = self.land - self.stride * u
        if p <= 0:
            return ANKLE * math.cos(r) - HEEL * math.sin(r), heel + ANKLE * math.sin(r) + HEEL * math.cos(r), p
        ball = heel + HEEL + BALL
        return ANKLE * math.cos(r) + BALL * math.sin(r), ball + ANKLE * math.sin(r) - BALL * math.cos(r), p

    def foot(self, u):
        """脚ごとの位相 u での、足首の高さ・前後の位置・足の傾き（浮いている間は None）・地面に着いているか・つま先の反り"""
        u %= 1.0
        if u < self.stance:
            y, z, p = self.planted(u)
            return y, z, p, True, max(p, 0.0)
        # 足が離れるときの速さの半分から始め、着く前に少し後ろへ戻しながら下ろす（着くときの速さの 4 割）
        s = (u - self.stance) / (1 - self.stance)
        e = 1e-5
        ya, za, pa = self.planted(self.stance)
        yb, zb, _ = self.planted(self.stance - e)
        yc, zc, _ = self.planted(0.0)
        yd, zd, _ = self.planted(e)
        k = (1 - self.stance) / e
        y = hermite(ya, 0.5 * (ya - yb) * k, yc, 0.4 * (yd - yc) * k, s) + self.lift * math.sin(math.pi * s ** 0.6)
        z = hermite(za, 0.5 * (za - zb) * k, zc, 0.4 * (zd - zc) * k, s)
        return y, z, None, False, pa * (1 - smoothstep(s / 0.3))

    def swing(self, u):
        """浮いている足の、離れてから着くまでの割合（0〜1）"""
        return ((u % 1.0) - self.stance) / (1 - self.stance)


def solve_leg(joint_y, ankle_y, ankle_z):
    """股関節から足首へ届く、太ももの前への角度と膝の曲げ（度）。膝は前へ曲げる。届かなければ伸ばしきる"""
    dy = ankle_y - joint_y
    d = min(math.hypot(dy, ankle_z), THIGH + SHIN - 1e-9)
    cos_knee = (THIGH ** 2 + SHIN ** 2 - d * d) / (2 * THIGH * SHIN)
    cos_beta = (THIGH ** 2 + d * d - SHIN ** 2) / (2 * THIGH * d)
    knee = math.pi - math.acos(min(max(cos_knee, -1.0), 1.0))
    beta = math.acos(min(max(cos_beta, -1.0), 1.0))
    return math.degrees(math.atan2(ankle_z, -dy) + beta), math.degrees(knee)


def reach(knee):
    """膝を knee 度曲げた脚の、股関節から足首までの長さ"""
    return math.sqrt(THIGH ** 2 + SHIN ** 2 + 2 * THIGH * SHIN * math.cos(math.radians(knee)))


# ---- 3 次元の回転（3×3 の行列。角度は度で、Keshin と同じく q = Rx·Ry·Rz） ---------------------------------

def mat_x(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[1, 0, 0], [0, c, -s], [0, s, c]]


def mat_y(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[c, 0, s], [0, 1, 0], [-s, 0, c]]


def mat_z(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[c, -s, 0], [s, c, 0], [0, 0, 1]]


def mul(a, b):
    return [[sum(a[i][k] * b[k][j] for k in range(3)) for j in range(3)] for i in range(3)]


def apply(m, v):
    return [sum(m[i][k] * v[k] for k in range(3)) for i in range(3)]


def transpose(m):
    return [[m[j][i] for j in range(3)] for i in range(3)]


def euler(e):
    """[x, y, z]（度）の回転行列 Rx·Ry·Rz"""
    return mul(mul(mat_x(e[0]), mat_y(e[1])), mat_z(e[2]))


def to_euler(m):
    """Rx·Ry·Rz の行列を [x, y, z]（度）に戻す"""
    y = math.asin(min(max(m[0][2], -1.0), 1.0))
    return [math.degrees(math.atan2(-m[1][2], m[2][2])), math.degrees(y), math.degrees(math.atan2(-m[0][1], m[0][0]))]


def add(a, b):
    return [a[i] + b[i] for i in range(3)]


def sub(a, b):
    return [a[i] - b[i] for i in range(3)]


def solve_leg3(t):
    """
    骨盤から見た股関節から足首への向き [t]（x: 左、y: 上、z: 前）へ届く脚の角度。
    太ももを外へ開く角度 z、前後へ振る角度 x と、膝の曲げ（度）を返す。膝は脚の面の中で前へ曲げる
    """
    d = min(math.sqrt(sum(c * c for c in t)), THIGH + SHIN - 1e-9)
    knee = math.pi - math.acos(min(max((THIGH ** 2 + SHIN ** 2 - d * d) / (2 * THIGH * SHIN), -1.0), 1.0))
    # 膝を曲げた脚（伸ばした向きは -Y）を、z で横へ、x で前後へ回すと t に重なる
    p = -(THIGH + SHIN * math.cos(knee))
    q = -SHIN * math.sin(knee)
    b = math.asin(min(max(t[0] / -p, -1.0), 1.0))
    a = math.atan2(t[2], t[1]) - math.atan2(q, p * math.cos(b))
    # キーの間をつなぐときに 1 回転しないよう、-180〜180 度に収める
    a = (a + math.pi) % (2 * math.pi) - math.pi
    return math.degrees(a), math.degrees(b), math.degrees(knee)


def leg_world(b, off, side):
    """脚の骨の角度から、足首・かかと・母指球のモデル空間の位置（腰の高さを 1、腰の真下を x = 0）"""
    sign = 1.0 if side == "left" else -1.0
    r_hips = euler(b["hips"])
    hips = [off[0], 1.0 + off[1], off[2]]
    joint = add(hips, apply(r_hips, [sign * HIP_HALF, 0.0, 0.0]))
    r_thigh = mul(r_hips, euler(b[side + "UpperLeg"]))
    knee = add(joint, apply(r_thigh, [0.0, -THIGH, 0.0]))
    r_shin = mul(r_thigh, euler(b[side + "LowerLeg"]))
    ankle = add(knee, apply(r_shin, [0.0, -SHIN, 0.0]))
    r_foot = mul(r_shin, euler(b[side + "Foot"]))
    return ankle, add(ankle, apply(r_foot, [0.0, -ANKLE, -HEEL])), add(ankle, apply(r_foot, [0.0, -ANKLE, BALL]))


def hip_limits(gait, upper, t):
    """
    脚ごとの、足首へ届くいちばん高い腰の高さと、地面に着いている脚があるか。
    地面に着いている脚は決めた膝の曲げで、浮いている脚は着くときの膝の曲げで届くところまで
    （着く前から腰を下げておき、着いた瞬間に腰が落ちないように）
    """
    b, _ = upper(t)
    limits = []
    planted_any = False
    for sign, u in ((1.0, t), (-1.0, t + 0.5)):
        y, z, _, planted, _ = gait.foot(u)
        planted_any = planted_any or planted
        knee = gait.knee(u % 1.0) if planted else gait.knee(0.0)
        joint = y + math.sqrt(max(reach(knee) ** 2 - z * z, 0.0))
        limits.append(joint - sign * HIP_HALF * math.sin(math.radians(b["hips"][2])))
    return min(limits), planted_any


def planted_dorsi(gait, upper, t):
    """位相 t で地面に着いている左足の、腰を [hip] の高さに置いたときの足首の背屈（度）"""

    def at(hip):
        b, _ = upper(t)
        y, z, p, _, _ = gait.foot(t)
        thigh, knee = solve_leg(hip(t) + HIP_HALF * math.sin(math.radians(b["hips"][2])), y, z)
        return -(p + thigh - knee)

    return at


def hip_curve(gait, upper, samples=128):
    """
    腰の高さを位相の関数にする。脚が届くいちばん高いところ（両足が浮いている間は、離れたときと着くときをつないで持ち上げたもの）を、
    1 周期に 2 回と 4 回の波だけでなめらかにし、脚が届かないところだけ届く高さに抑える（低い分は膝が曲がる）
    """
    times = [k / samples for k in range(samples)]
    limits = [hip_limits(gait, upper, t) for t in times]
    known = [h if planted else None for h, planted in limits]
    target = list(known)
    n = samples
    for k in range(n):
        if known[k] is not None:
            continue
        a = k
        while known[a % n] is None:
            a -= 1
        c = k
        while known[c % n] is None:
            c += 1
        s = (k - a) / (c - a)
        target[k] = known[a % n] + (known[c % n] - known[a % n]) * s + gait.flight_lift * 4 * s * (1 - s)
    terms = []
    for h in (0, 2, 4):
        a = sum(v * math.cos(2 * math.pi * h * t) for v, t in zip(target, times)) / n
        b = sum(v * math.sin(2 * math.pi * h * t) for v, t in zip(target, times)) / n
        terms.append((h, a if h == 0 else 2 * a, 0.0 if h == 0 else 2 * b))

    def smooth(t):
        return sum(a * math.cos(2 * math.pi * h * t) + b * math.sin(2 * math.pi * h * t) for h, a, b in terms)

    return lambda t: min(smooth(t), hip_limits(gait, upper, t)[0])


def gait_poses(gait, upper, times):
    """
    足の運びと上体（骨盤・背骨・腕）から、キーごとの姿勢と腰のずれを作る。
    脚は 3 次元で解く: 骨盤が傾いたり回ったり横へずれたりしても、足首は股関節の真下の筋（左右の位置）から動かず、
    地面に着いている足は前を向いたまま地面に沿う
    """
    uppers = [upper(t) for t in times]
    hip = hip_curve(gait, upper)
    # 浮いている足の足首は、離れるときの角度から一度まっすぐに戻し、着くときの角度へ移す
    toe_off = planted_dorsi(gait, upper, gait.stance - 1e-6)(hip)
    contact = planted_dorsi(gait, upper, 0.0)(hip)
    poses = []
    for t, (b, off) in zip(times, uppers):
        h = hip(t)
        r_hips = euler(b["hips"])
        hips = [off[0], h, off[2]]
        for side, sign, u in (("left", 1.0, t), ("right", -1.0, t + 0.5)):
            y, z, p, planted, toes = gait.foot(u)
            joint = add(hips, apply(r_hips, [sign * HIP_HALF, 0.0, 0.0]))
            local = apply(transpose(r_hips), sub([sign * HIP_HALF, y, off[2] + z], joint))
            x_angle, z_angle, knee = solve_leg3(local)
            if planted:
                # 足は前を向いたまま、地面に対して p だけ傾ける。すねから見た回転にする
                r_shin = mul(mul(r_hips, euler([x_angle, 0.0, z_angle])), mat_x(knee))
                foot = to_euler(mul(transpose(r_shin), mat_x(p)))
            else:
                s = gait.swing(u)
                foot = [-(toe_off * (1 - smoothstep(s / 0.4)) + contact * smoothstep((s - 0.55) / 0.45)), 0.0, 0.0]
            # 実際の向きで解いているので、右脚も左右の反転はしない
            b[side + "UpperLeg"] = [x_angle, 0.0, z_angle]
            b[side + "LowerLeg"] = [knee, 0.0, 0.0]
            b[side + "Foot"] = foot
            b[side + "Toes"] = [-toes, 0.0, 0.0]
        poses.append((b, [off[0], h - 1.0, off[2]]))
    return poses


def gait_check(name, gait, times, poses):
    """地面に着いている足が地面の上の自分の筋にあり、浮いている足が地面より下に出ないこと（3 次元で確かめる）"""
    worst = 0.0
    drift = 0.0
    clearance = 1.0
    for t, (b, off) in zip(times, poses):
        for side, sign, u in (("left", 1.0, t), ("right", -1.0, t + 0.5)):
            ankle, heel, ball = leg_world(b, off, side)
            low = min(heel[1], ball[1])
            if gait.foot(u)[3]:
                worst = max(worst, abs(low))
                drift = max(drift, abs(ankle[0] - sign * HIP_HALF))
            else:
                clearance = min(clearance, low)
    if worst > 0.005 or drift > 0.005 or clearance < -0.005:
        raise SystemExit(f"{name}: 足が地面から外れます（着いている足の上下のずれ {worst:.4f}、左右のずれ {drift:.4f}、浮いている足の高さ {clearance:.4f}）")
    thigh = [-(b["leftUpperLeg"][0] + b["hips"][0]) for b, _ in poses]
    knee = [b["leftLowerLeg"][0] for b, _ in poses]
    ankle = [-b["leftFoot"][0] for b, _ in poses]
    print(
        f"{name:12s} 腰の上下 {min(o[1] for _, o in poses):+.3f}〜{max(o[1] for _, o in poses):+.3f}"
        f"  太もも {min(thigh):+.0f}〜{max(thigh):+.0f}°  膝 {min(knee):.0f}〜{max(knee):.0f}°  足首 {min(ankle):+.0f}〜{max(ankle):+.0f}°"
        f"  着いている足のずれ 上下 {worst:.4f}・左右 {drift:.4f}  浮いている足の低さ {clearance:+.3f}"
    )


# ---- 歩く ----------------------------------------------------------------------------------------

WALK = Gait(
    stride=1.4, stance=0.62, land=0.30, contact_pitch=-15, flat_at=0.08, heel_off=0.32, toeoff_pitch=65, lift=0.07,
    # 着いた直後は膝を少し曲げて受け止め、体重が乗ると伸ばす
    knee=lambda u: 4 + 12 * math.exp(-(((u - 0.12) / 0.06) ** 2)),
)


def walk_upper(p):
    b = empty()
    b["hips"] = [2.0, -4 * math.cos(2 * math.pi * p), 3 * math.sin(2 * math.pi * (p + 0.05))]
    b["spine"] = [2.0, 3 * math.cos(2 * math.pi * p), -0.6 * b["hips"][2]]
    b["chest"] = [1.0, 3 * math.cos(2 * math.pi * p), -0.4 * b["hips"][2]]
    head_level(b)
    for side, q in (("left", p), ("right", p + 0.5)):
        arm = math.cos(2 * math.pi * (q - 0.04))
        set_arm(b, side, -6 + 14 * arm, 78, 20 - 8 * arm, 2 * arm)
    return b, [0.012 * math.sin(2 * math.pi * (p + 0.05)), 0.0, 0.0]


# ---- 走る ----------------------------------------------------------------------------------------
# 0〜0.35 が左足の接地、0.35〜0.5 が両足の浮いている間

RUN = Gait(
    stride=2.6, stance=0.35, land=0.22, contact_pitch=-6, flat_at=0.04, heel_off=0.15, toeoff_pitch=60, lift=0.30,
    knee=lambda u: 20 + 22 * math.sin(math.pi * min(u / 0.35, 1.0)),
    flight_lift=0.04,
)


def run_upper(p):
    b = empty()
    b["hips"] = [6.0, -7 * math.cos(2 * math.pi * p), 4 * math.sin(2 * math.pi * (p + 0.04))]
    b["spine"] = [4.0, 5 * math.cos(2 * math.pi * p), -0.6 * b["hips"][2]]
    b["chest"] = [2.0, 5 * math.cos(2 * math.pi * p), -0.4 * b["hips"][2]]
    head_level(b)
    for side, q in (("left", p), ("right", p + 0.5)):
        arm = math.cos(2 * math.pi * (q - 0.04))
        set_arm(b, side, -14 + 34 * arm, 72, 88 - 14 * arm, 4 * arm)
    return b, [0.01 * math.sin(2 * math.pi * (p + 0.04)), 0.0, 0.0]


# ---- しゃがむ -------------------------------------------------------------------------------------

CROUCH_HIPS = 15.0
CROUCH_THIGH = 55.0
CROUCH_KNEE = 85.0

# しゃがみ歩きの足首の前後の中心（股関節から前）。しゃがんで止まっているときの足首の位置に合わせる
CROUCH_FEET = THIGH * math.sin(math.radians(CROUCH_THIGH)) - SHIN * math.sin(math.radians(CROUCH_KNEE - CROUCH_THIGH))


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


CROUCH_WALK = Gait(
    stride=0.7, stance=0.65, land=CROUCH_FEET + 0.7 * 0.65 / 2 - HEEL, contact_pitch=-8, flat_at=0.06, heel_off=0.45, toeoff_pitch=35, lift=0.08,
    # 足を前へ出すときは膝を少し伸ばし、体重が乗ると深く曲げて、腰の上下を小さくする
    knee=lambda u: CROUCH_KNEE - 9 + 10 * math.sin(math.pi * min(u / 0.65, 1.0)),
)


def crouch_walk_upper(p):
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
        arm = math.cos(2 * math.pi * (q - 0.04))
        set_arm(b, side, -35 + 10 * arm, 75, 25 - 5 * arm)
    # 足首が、しゃがんで止まっているときと同じく体の下に来るよう腰を後ろへずらす
    return b, [0.008 * math.sin(2 * math.pi * (p + 0.05)), 0.0, -CROUCH_FEET]


# ---- しゃがんで弓を引く（片膝立ち） ----------------------------------------------------------------

# しゃがんで止まったまま弓を引くあいだと、引き終えてしばらくの片膝立ち（設計書「物を使う腕」）。猟や伝統弓・ライフルの膝撃ちの形に合わせ、引く手の側の膝を地面につき、
# 弓を持つ手の側の足を前へ出してすねを立て、足の裏を地面に着ける。
# 立って弓を引くときは ItemUsePose が腰ごと体を BOW_STANCE だけ引く手の側へ回して横向きにする。片膝立ちではこのモーションが腰を同じだけ回し（頭は首と頭で戻して前へ向ける）、
# ItemUsePose は腰を回さずに胸だけをひねる（弓を放したあとも横向きのまま膝をついていられるように）。
# 脚の向きは、回したあとの的を +Z とした向きで決め、腰の空間へ直して置く。右手で弓を持つとき、回したあとの体の前は +X の側:
# - 立てる脚（弓を持つ手の側）: 膝を的から体の前の側へ KNEEL_FRONT_OUT 度向け、すねを鉛直から KNEEL_FRONT_SHIN 度体の側へ倒し（足を体へ引き寄せる）、
#   足首をその分曲げて足を地面に平らに置く。膝の角度（太ももとすねのあいだ）は鋭角になる
# - つく脚（引く手の側）: 膝を的から体の前の側へ KNEEL_BACK_OUT 度向け、太ももを鉛直から KNEEL_BACK_THIGH 度後ろへ倒して（腰を膝より前へ出して）膝を地面につく。
#   膝の角度は鈍角になる（どちらも直角にすると脚を広げすぎて見えるので、ユーザーの指定で立てる膝を鋭角、つく膝を鈍角にした。
#   立てる膝 60°・つく膝 110° ではやりすぎだったので、そのあいだの 75°・97° にした。2026-12-28）。
#   すねは膝から後ろへ、足首が KNEEL_ANKLE の高さになるよう少し上げ、つま先を立てて（つま先の関節を KNEEL_TOES 度反らせ、母指球を地面に着けてかかとを上げる）置く
# 腰の高さは、つく脚の膝の関節が地面から KNEEL_KNEE_UP の高さに来るように決める（膝の皿の厚みの分）。ここで膝と足が地面に合うのは標準の体つきのときだけなので、
# Keshin は描くときにアバターの脚の長さに合わせて膝と足を地面に着け直す（KneelGrounding。KNEE_UP はこの KNEEL_KNEE_UP と同じ値）
BOW_STANCE = 60.0
KNEEL_FRONT_OUT = 15.0
KNEEL_FRONT_SHIN = 5.0
KNEEL_BACK_OUT = 40.0
KNEEL_BACK_THIGH = 24.0
KNEEL_KNEE_UP = 0.035
KNEEL_ANKLE = 0.17
KNEEL_TOES = 60.0


def kneel_hip_y():
    """片膝立ちの股関節の高さ（地面を 0、立ったときの股関節の高さを 1 とする）"""
    return KNEEL_KNEE_UP + THIGH * math.cos(math.radians(KNEEL_BACK_THIGH))


def knee_world(b, off, side):
    """脚の骨の角度から、膝の関節のモデル空間の位置（leg_world と同じ測り方）"""
    sign = 1.0 if side == "left" else -1.0
    r_hips = euler(b["hips"])
    joint = add([off[0], 1.0 + off[1], off[2]], apply(r_hips, [sign * HIP_HALF, 0.0, 0.0]))
    return add(joint, apply(mul(r_hips, euler(b[side + "UpperLeg"])), [0.0, -THIGH, 0.0]))


def kneel_bow_right(t):
    """しゃがんで右手の弓を引く片膝立ち（左の膝をつき、右の足を前へ出す）。4 秒で 1 回息をする"""
    b = empty()
    breath = math.sin(2 * math.pi * t / 4)
    b["hips"] = [0.0, BOW_STANCE, 0.0]
    b["spine"] = [3.0, 0.0, 0.0]
    b["chest"] = [-breath, 0.0, 0.0]
    head_level(b)
    hip_y = kneel_hip_y()
    up = [0.0, 1.0, 0.0]
    undo = mat_y(-BOW_STANCE)

    def flat(deg):
        """的（+Z）から体の前（+X）の側へ deg 度回した水平の向き"""
        return [math.sin(math.radians(deg)), 0.0, math.cos(math.radians(deg))]

    def lin(a, u, c, v):
        return [a * u[i] + c * v[i] for i in range(3)]

    # 立てる脚（右）: すねを体の側へ倒すと膝は足首の高さ＋すねの高さに来るので、太ももをその高さへ向ける
    front = flat(KNEEL_FRONT_OUT)
    tilt = math.radians(KNEEL_FRONT_SHIN)
    rise = math.asin(min(max((ANKLE + SHIN * math.cos(tilt) - hip_y) / THIGH, -1.0), 1.0))
    thigh_r = lin(math.cos(rise), front, math.sin(rise), up)
    shin_r = lin(-math.sin(tilt), front, -math.cos(tilt), up)
    # つく脚（左）: 太ももを膝の向きと反対へ少し倒して下ろし、すねを膝から後ろへ、足首が KNEEL_ANKLE の高さになるよう上げる
    knee_dir = flat(KNEEL_BACK_OUT)
    lean = math.radians(KNEEL_BACK_THIGH)
    thigh_l = lin(-math.sin(lean), knee_dir, -math.cos(lean), up)
    lift = math.asin((KNEEL_ANKLE - KNEEL_KNEE_UP) / SHIN)
    shin_l = lin(-math.cos(lift), knee_dir, math.sin(lift), up)
    # 腰の空間（腰を BOW_STANCE 回した向き）へ直して置く。bend_leg は左の値で書くので、右の脚は左右を反転して渡す
    for side, thigh, shin in (("right", thigh_r, shin_r), ("left", thigh_l, shin_l)):
        t_dir = apply(undo, thigh)
        s_dir = apply(undo, shin)
        if side == "right":
            t_dir, s_dir = [-t_dir[0], t_dir[1], t_dir[2]], [-s_dir[0], s_dir[1], s_dir[2]]
        bend_leg(b, side, t_dir, s_dir, KNEEL_FRONT_SHIN if side == "right" else 0.0)
    # つく脚の足: つま先を立て、母指球がちょうど地面に着く足首の曲げを探す（かかとは上がる）
    off = [0.0, hip_y - 1.0, 0.0]
    best = None
    for k in range(-900, 901):
        b["leftFoot"] = [k / 10.0, 0.0, 0.0]
        _, heel, ball = leg_world(b, off, "left")
        if heel[1] > ball[1] and (best is None or abs(ball[1]) < best[0]):
            best = (abs(ball[1]), k / 10.0)
    b["leftFoot"] = [best[1], 0.0, 0.0]
    b["leftToes"] = [-KNEEL_TOES, 0.0, 0.0]
    for side in ("left", "right"):
        set_arm(b, side, -35, 75, 20 + breath)
    return b, off


def mirror_pose(b, off):
    """姿勢の左右を入れ替える（左の骨と右の骨を入れ替えて、どの骨も (x, -y, -z) にする）"""
    out = {}
    for bone, v in b.items():
        if bone.startswith("left"):
            out["right" + bone[4:]] = mirror(v)
        elif bone.startswith("right"):
            out["left" + bone[5:]] = mirror(v)
        else:
            out[bone] = mirror(v)
    return out, [-off[0], off[1], off[2]]


def kneel_bow_left(t):
    """しゃがんで左手の弓を引く片膝立ち（kneel_bow_right の左右を入れ替えたもの）"""
    return mirror_pose(*kneel_bow_right(t))


def kneel_check(name, poses, hips, back):
    """片膝立ちで、つく脚（[back]）の膝と母指球・立てる脚のかかとと母指球が地面に合い、ほかの点が地面より下に出ないこと"""
    front = "right" if back == "left" else "left"
    worst = 0.0
    for (b, _), h in zip(poses, hips):
        knee = knee_world(b, h, back)[1] - KNEEL_KNEE_UP
        _, heel_b, ball_b = leg_world(b, h, back)
        _, heel_f, ball_f = leg_world(b, h, front)
        worst = max(worst, abs(knee), abs(ball_b[1]), abs(heel_f[1]), abs(ball_f[1]))
        if heel_b[1] < -0.005 or knee_world(b, h, front)[1] < 0.0:
            raise SystemExit(f"{name}: 足が地面にめり込みます")
    if worst > 0.01:
        raise SystemExit(f"{name}: 膝や足が地面から {worst:.4f} ずれます")
    b, h = poses[0][0], hips[0]
    print(f"{name:12s} 腰の高さ {1.0 + h[1]:.3f}  つく膝 {knee_world(b, h, back)[1]:+.3f}（{knee_angle(b, h, back):.0f}°）  立てる膝 {knee_world(b, h, front)[1]:+.3f}（{knee_angle(b, h, front):.0f}°）  ずれ {worst:.4f}")


def knee_angle(b, off, side):
    """膝の角度（股関節から膝への向きと、膝から足首への向きのあいだ。伸ばしきると 180°）"""
    sign = 1.0 if side == "left" else -1.0
    joint = add([off[0], 1.0 + off[1], off[2]], apply(euler(b["hips"]), [sign * HIP_HALF, 0.0, 0.0]))
    knee = knee_world(b, off, side)
    ankle = leg_world(b, off, side)[0]
    return math.degrees(math.acos(min(max(dot(unit(sub(joint, knee)), unit(sub(ankle, knee))), -1.0), 1.0)))


def build_kneel(name, fn, back):
    """片膝立ちのモーションを作る（腰のずれは fn が決める。地面との合い方は kneel_check で確かめる）"""
    times = [k * 0.5 for k in range(8)]
    poses = [fn(t) for t in times]
    hips = [list(off) for _, off in poses]
    kneel_check(name, poses, hips, back)
    doc = {"format": "keshin-motion", "version": 1, "name": name, "length": 4.0, "loop": True}
    return finish(doc, times, [b for b, _ in poses], hips)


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


# ---- またがる ------------------------------------------------------------------------------------

# 動物（馬・ブタ・ラクダなど）にまたがって乗る。太ももは胴の横へ開き、すねは胴の横にほぼまっすぐ垂らして、かかとを下げる。手は前で手綱を持つ。
# 腰の高さは乗る点（鞍の上の面）に合わせる必要があり、アバターの体つきで違うので、モーションでは決めず、mod が描くときに腰のいちばん低いところを測って合わせる
# 動物の胴の幅で脚の開きを変えるため、2 つ作る: ride は馬（乗る位置での胴の半分の幅が脚の長さの 0.36）、ride-wide はストライダー（0.52）に合わせ、
# すねの内側が胴の横にちょうど沿うよう開く（SELESTIA で確かめた）。Keshin は乗っている動物の幅でこの 2 つを混ぜる（MotionPlayer の RIDE_WIDTH_NARROW・RIDE_WIDTH_WIDE と同じ値）
RIDE = {
    "spine": 4.0, "chest": 2.0,
    "thigh": 35.0, "abduct": 55.0, "back": 10.0, "out": 0.0, "heel": 10.0, "toe_out": 15.0,
    "swing": -15.0, "lower": 80.0, "elbow": 85.0,
}
# 幅の広い動物では、太ももを背中の上にほぼ寝かせ、すねは胴の縁から少し外へ向けて垂らす
RIDE_WIDE = dict(RIDE, thigh=20.0, abduct=88.0, back=5.0, out=35.0)


def straddle_leg(b, side, abduct, forward, back, out, heel, toe_out):
    """
    太ももを外へ abduct 度開いて前へ forward 度出し、すねを鉛直から back 度後ろへ、out 度外へ倒して垂らす脚。左の値で求めて、右は左右を反転する。
    膝はすねがその向きになるだけ曲げ、膝の曲がる向きがすねの向きに合うよう太ももを自分の軸のまわりにひねる（股関節の外旋）。
    足は、足の裏を水平から heel 度かかとを下げ、つま先を外へ toe_out 度向ける
    """
    t0 = mul(mat_x(-forward), mat_z(abduct))
    thigh_dir = apply(t0, [0.0, -1.0, 0.0])
    co = math.cos(math.radians(out))
    shin_dir = [math.sin(math.radians(out)), -co * math.cos(math.radians(back)), -co * math.sin(math.radians(back))]
    along = sum(thigh_dir[i] * shin_dir[i] for i in range(3))
    knee = math.degrees(math.acos(min(max(along, -1.0), 1.0)))
    # 膝を曲げるとすねは太ももの後ろ（ひねる前は t0·(0, 0, −1)）へ向かうので、その後ろがすねの向きの太ももに直交する成分へ来るようひねる
    behind = sub(shin_dir, [along * v for v in thigh_dir])
    n = math.sqrt(sum(v * v for v in behind))
    behind = [v / n for v in behind]
    side_axis = apply(t0, [1.0, 0.0, 0.0])
    front_axis = apply(t0, [0.0, 0.0, 1.0])
    twist = math.degrees(math.atan2(-sum(behind[i] * side_axis[i] for i in range(3)), -sum(behind[i] * front_axis[i] for i in range(3))))
    thigh = mul(t0, mat_y(twist))
    shin = mul(thigh, mat_x(knee))
    foot = mul(transpose(shin), mul(mat_y(toe_out), mat_x(-heel)))
    vals = {"UpperLeg": to_euler(thigh), "LowerLeg": [knee, 0.0, 0.0], "Foot": to_euler(foot), "Toes": [0.0, 0.0, 0.0]}
    for k, v in vals.items():
        b[side + k] = v if side == "left" else mirror(v)


def bend_leg(b, side, thigh, shin, dorsi=0.0):
    """
    脚を、太ももとすねの向き（腰の空間のベクトル。立った体では真下が (0, −1, 0)）と足首の背屈（度。すねに対して）で置く。左の値で書き、右は左右を反転する。
    膝はすねがその向きになるだけ曲げ、膝の曲がる向きがすねの向きに合うよう太ももを自分の軸のまわりにひねる（straddle_leg と同じ解き方）。膝はいくらか曲げておく（伸ばしきると曲がる向きが決まらない）
    """
    t = unit(thigh)
    s = unit(shin)
    abduct = math.degrees(math.asin(min(max(t[0], -1.0), 1.0)))
    forward = math.degrees(math.atan2(t[2], -t[1]))
    t0 = mul(mat_x(-forward), mat_z(abduct))
    along = dot(t, s)
    knee = math.degrees(math.acos(min(max(along, -1.0), 1.0)))
    behind = unit([s[i] - along * t[i] for i in range(3)])
    side_axis = apply(t0, [1.0, 0.0, 0.0])
    front_axis = apply(t0, [0.0, 0.0, 1.0])
    twist = math.degrees(math.atan2(-dot(behind, side_axis), -dot(behind, front_axis)))
    vals = {"UpperLeg": to_euler(mul(t0, mat_y(twist))), "LowerLeg": [knee, 0.0, 0.0], "Foot": [-dorsi, 0.0, 0.0], "Toes": [0.0, 0.0, 0.0]}
    for k, v in vals.items():
        b[side + k] = v if side == "left" else mirror(v)


def ride(t, c=None):
    """動物にまたがる。4 秒で 1 回息をする"""
    c = c or RIDE
    b = empty()
    breath = math.sin(2 * math.pi * t / 4)
    b["spine"] = [c["spine"], 0.0, 0.0]
    b["chest"] = [c["chest"] - breath, 0.0, 0.0]
    head_level(b)
    for side in ("left", "right"):
        straddle_leg(b, side, c["abduct"], c["thigh"], c["back"], c["out"], c["heel"], c["toe_out"])
        set_arm(b, side, c["swing"], c["lower"], c["elbow"] + breath)
    return b, [0.0, 0.0, 0.0]


def ride_wide(t):
    """幅の広い動物にまたがる"""
    return ride(t, RIDE_WIDE)


# ---- 寝る --------------------------------------------------------------------------------------

# 体の置き方（ベッドの向きに仰向けで横にする）は mod がバニラと同じ式で決める（設計書「体の回し方」）。横にしたモデルでは +Y が頭の側、+Z が上。
# このモーションは、腰の y の回転で右の側面を下（横にしたモデルの −Z）へ向けて横向きにし、少し丸める。
# 腰の x（前後の傾き）は、横向きにしたあとではモデルの X が体の前後の軸になって横への傾きになるので使わず、丸まりは背骨・胸・首・頭の曲げで作る
# 体の高さ（下になった肩・腰・頭がベッドの上の面に着くところ）はアバターの体つきで違うので、モーションでは決めず、
# mod が描くときに、胴と頭・腕と脚の付け根のいちばん低いところを測ってベッドの上の面に合わせる
SLEEP_ROLL = -90.0

# 腕と脚を体の前へ出す分、体を背中の側（横にしたモデルの +X）へずらして、ベッドの幅の真ん中に置く（脚の長さを 1 とする）
SLEEP_SHIFT = 0.1

# 丸まり方（度）。上になる左の腕と脚は前へ出して内へ寄せ、下になる右の腕と脚は外へ少し開いて、どちらもベッドの側へ下ろす
SLEEP = {
    "spine": 10.0, "chest": 8.0, "sag": 1.5, "neck": 8.0, "tilt": -3.0, "protract": 8.0,
    "top_thigh": 70.0, "top_knee": 85.0, "top_adduct": 20.0, "bottom_thigh": 40.0, "bottom_knee": 70.0, "bottom_abduct": 2.0,
    "top_swing": -55.0, "top_adduct_arm": 40.0, "top_elbow": 100.0, "bottom_swing": -80.0, "bottom_abduct_arm": 8.0, "bottom_elbow": 100.0,
}


def sleep(t):
    """ベッドで右を下にして横向きに寝る。4 秒で 1 回息をする"""
    c = SLEEP
    b = empty()
    breath = math.sin(2 * math.pi * t / 4)
    b["hips"] = [0.0, SLEEP_ROLL, 0.0]
    # 背骨は前へ丸め、下（右。正の z）へ少したわませて、肩もベッドへ下ろす
    b["spine"] = [c["spine"], 0.0, c["sag"]]
    b["chest"] = [c["chest"] - breath, 0.0, c["sag"]]
    # 少しうつむく。z は下（右）へ傾ける向きが正で、背骨のたわみで下がりすぎる頭を少し戻す
    b["neck"] = [c["neck"] / 2, 0.0, c["tilt"] / 2]
    b["head"] = [c["neck"] / 2, 0.0, c["tilt"] / 2]
    # 足首は力を抜いて少し伸ばす
    set_leg(b, "left", c["top_thigh"], c["top_knee"], -15, abduct=-c["top_adduct"])
    set_leg(b, "right", c["bottom_thigh"], c["bottom_knee"], -15, abduct=c["bottom_abduct"])
    # 下の右腕は顔の前へ出して肘を曲げ、上の左腕は胸の前で下へ寄せる
    set_arm(b, "right", c["bottom_swing"], 90 - c["bottom_abduct_arm"], c["bottom_elbow"], shoulder_back=-c["protract"])
    set_arm(b, "left", c["top_swing"], 90 + c["top_adduct_arm"], c["top_elbow"] + breath, shoulder_back=-c["protract"])
    return b, [SLEEP_SHIFT, 0.0, 0.0]


# ---- 泳ぐ（平泳ぎ） ------------------------------------------------------------------------------

# ダッシュ泳ぎ。体を水平にする置き方（見ている向きへ伏せる）は mod がバニラと同じ式で決めるので、モーションは立った体の向きのまま、手足だけを動かす
# （+Y が進む向き、+Z が水底の側になる）。1 周で 1 かき。バニラの腕と同じく、脚の振り（limbSwing）26 で 1 周する（cadence はその速さ）。
# 0 で腕を頭の上へ伸ばし脚もそろえた伸びから、腕を外へ開き → 肘を立てて水を胸の下へかき込み → 手を顎の下で合わせながら膝を引き寄せ →
# 腕を前へ突き出しながら足の裏で水を外へ蹴ってそろえ → 伸びに戻る。値は左で書く（腕: 前への振り・T ポーズからの下げ（負で上げる）・肘、脚: 太ももの前への角度・膝・足首の背屈・外への開き）
SWIM_CADENCE = (1.0 / 26.0) / (0.6662 / (2 * math.pi))
SWIM_ARMS = [
    (0.00, {"swing": 8.0, "lower": -85.0, "elbow": 0.0}),
    (0.18, {"swing": 20.0, "lower": -40.0, "elbow": 15.0}),
    (0.32, {"swing": 70.0, "lower": 0.0, "elbow": 95.0}),
    (0.44, {"swing": 80.0, "lower": 55.0, "elbow": 140.0}),
    (0.58, {"swing": 8.0, "lower": -85.0, "elbow": 0.0}),
]
SWIM_LEGS = [
    (0.00, {"thigh": 0.0, "knee": 0.0, "dorsi": -40.0, "abduct": 0.0}),
    (0.30, {"thigh": 0.0, "knee": 0.0, "dorsi": -40.0, "abduct": 0.0}),
    (0.46, {"thigh": 45.0, "knee": 115.0, "dorsi": 15.0, "abduct": 18.0}),
    (0.56, {"thigh": 25.0, "knee": 70.0, "dorsi": 15.0, "abduct": 35.0}),
    (0.68, {"thigh": 0.0, "knee": 0.0, "dorsi": -40.0, "abduct": 0.0}),
]
# かき込みで胸を起こして息をする
SWIM_BODY = [
    (0.00, {"chest": 0.0}),
    (0.20, {"chest": 0.0}),
    (0.38, {"chest": -10.0}),
    (0.55, {"chest": 0.0}),
]


def keyed(p, keys):
    """p（0..1 で繰り返す）での値。keys は (位相, 値の辞書) を位相の小さい順に並べたもので、隣り合う 2 つの間を smoothstep で混ぜる（最後から最初へも戻る）"""
    p = p % 1.0
    for i in range(len(keys)):
        p0, v0 = keys[i]
        p1, v1 = keys[(i + 1) % len(keys)]
        span = (p1 - p0) % 1.0 or 1.0
        d = (p - p0) % 1.0
        if d < span:
            s = smoothstep(d / span)
            return {k: v0[k] + (v1[k] - v0[k]) * s for k in v0}
    return dict(keys[0][1])


def flowing(p, keys, rest=()):
    """
    p（0..1 で繰り返す）での値。keys は keyed と同じ書き方で、キーを通る 3 次の曲線（区分 3 次エルミート）でつなぐ。
    keyed はキーごとに一度止まるが、こちらは前後のキーへ向かう向きが同じなら止まらずに通り、向きが変わるキー（山と谷）でだけ止まる。
    傾きは前後の傾きの重み付き調和平均（PCHIP）で、値はキーの範囲を超えない（行き過ぎない）。最後から最初へも続けてつなぐ。
    rest に挙げた位相のキーでは、すべての値の傾きを 0 にして、そこへゆっくり止まり、そこからゆっくり動き出す（イージング）
    """
    p = p % 1.0
    n = len(keys)
    times = [k[0] for k in keys]
    span = [((times[(i + 1) % n] - times[i]) % 1.0) or 1.0 for i in range(n)]
    i = max(j for j in range(n) if times[j] <= p) if p >= times[0] else n - 1
    s = ((p - times[i]) % 1.0) / span[i]
    out = {}
    for name in keys[0][1]:
        v = [k[1][name] for k in keys]
        slope = [(v[(j + 1) % n] - v[j]) / span[j] for j in range(n)]

        def tangent(j):
            a, b = slope[j - 1], slope[j]
            if a * b <= 0.0 or any(abs(times[j] - r) < 1e-9 for r in rest):
                return 0.0
            w1, w2 = 2 * span[j] + span[j - 1], span[j] + 2 * span[j - 1]
            return (w1 + w2) / (w1 / a + w2 / b)

        h = span[i]
        v0, v1 = v[i], v[(i + 1) % n]
        m0, m1 = tangent(i), tangent((i + 1) % n)
        out[name] = (2 * s ** 3 - 3 * s ** 2 + 1) * v0 + (s ** 3 - 2 * s ** 2 + s) * h * m0 + (-2 * s ** 3 + 3 * s ** 2) * v1 + (s ** 3 - s ** 2) * h * m1
    return out


def swim(p):
    b = empty()
    arm = keyed(p, SWIM_ARMS)
    leg = keyed(p, SWIM_LEGS)
    body = keyed(p, SWIM_BODY)
    b["chest"] = [body["chest"], 0.0, 0.0]
    for side in ("left", "right"):
        set_arm(b, side, arm["swing"], arm["lower"], arm["elbow"])
        set_leg(b, side, leg["thigh"], leg["knee"], leg["dorsi"], abduct=leg["abduct"])
    return b, [0.0, 0.0, 0.0]


def build_cycle(name, fn, cadence, keys=32):
    """脚の振りで進める、足を地面に着けないモーション（cycle）を作る"""
    times = [k / keys for k in range(keys)]
    poses = [fn(t) for t in times]
    doc = {"format": "keshin-motion", "version": 1, "name": name, "cycle": True, "cadence": round(cadence, 4)}
    return finish(doc, times, [b for b, _ in poses], [off for _, off in poses])


# ---- 水の中で立ち泳ぎ ------------------------------------------------------------------------------

# 水の中で、ダッシュ泳ぎでも水底に立ってもいないとき。体を少し前へ倒して立ったまま、水をかいて進むように動く（ユーザーの指定）。
# 腕は前へ伸ばしたところから、手のひらを外へ向けて水を外へ、少し後ろへ押し出すように肩の高さで大きくかき、手のひらを返して胸の前へかき込み、前へ伸ばす。
# 脚は、腕でかいている間に膝を左右へ大きく開いて引き寄せ、腕を戻している間に左右へ広げたまま水を後ろへ押し出すように蹴り、後ろでそろえる。
# かいている間（腕で押し出す・脚で蹴る）は止まらずに流れ、押したあとの戻り（腕を胸の前から前へ伸ばす・脚を引き寄せる）はゆっくり動き出してゆっくり止まる
# （ユーザーの指定）。キーの間は flowing でつなぎ、戻りの始めと終わりのキーを rest にする（TREAD_ARM_REST・TREAD_LEG_REST）。
# 根元より先の関節は少し遅らせ（TREAD_LAG）、体も浮き沈みさせる（TREAD_BODY）。
# 上下に動いても脚の振りは進まないので、時間で TREAD_LENGTH 秒に 1 回かく（繰り返す）。値は左で書く
TREAD_LENGTH = 1.8
# 腕は arm_keys の上腕の向き（体の横から前への角度, 水平から下への角度）・上腕のひねり・肘・手のひらの向き（同じ書き方）。
# 0 で前へ伸ばした腕の手のひらを外へ向け終わり → 0.36 まで手のひらを外と後ろへ向けて押し出し、横へ広げる（手首は反らす）→ 0.60 で手のひらを内へ返し、
# 肘を曲げて手を胸の前へかき込む → 戻り: 0.60 から 0.82 まで、ゆっくり動き出してゆっくり止まりながら前へ伸ばす（手のひらは下から外へ回しはじめる）
# → 0.92 までに手のひらを外へ向け → 0 まで肘を伸ばしきりながら少し外へ開き、そのまま押し出しへつなぐ。
# かいている間は、向きの変わるキー（山と谷）を値ごとにずらして、どれかの値が動いているようにする（手が止まらない）
TREAD_ARMS = [
    (0.00, {"upper_front": 74.0, "upper_lower": 4.0, "roll": 30.0, "elbow": 10.0, "palm_front": 0.0, "palm_lower": 25.0}),
    (0.36, {"upper_front": -12.0, "upper_lower": 22.0, "roll": 65.0, "elbow": 35.0, "palm_front": -60.0, "palm_lower": 15.0}),
    (0.60, {"upper_front": 35.0, "upper_lower": 40.0, "roll": -10.0, "elbow": 100.0, "palm_front": 180.0, "palm_lower": 40.0}),
    (0.82, {"upper_front": 82.0, "upper_lower": 8.0, "roll": 8.0, "elbow": 20.0, "palm_front": 0.0, "palm_lower": 65.0}),
    (0.92, {"upper_front": 79.0, "upper_lower": 5.0, "roll": 26.0, "elbow": 14.0, "palm_front": 0.0, "palm_lower": 30.0}),
]
TREAD_ARM_REST = (0.60, 0.82)
# 脚: 太ももの前への角度・膝・足首の背屈・外への開き（set_leg）。戻り: 0.80 でそろえた脚を、ゆっくり動き出してゆっくり止まりながら
# 0.38 まで膝を左右へ大きく開いて前へ引き寄せ → 0.58 で左右へ広げたまま足の裏で水を後ろへ押し出して伸ばし（つま先を伸ばす）→ 0.80 でそろえる
TREAD_LEGS = [
    (0.38, {"thigh": 70.0, "knee": 95.0, "dorsi": 0.0, "abduct": 40.0}),
    (0.58, {"thigh": 15.0, "knee": 25.0, "dorsi": -40.0, "abduct": 45.0}),
    (0.80, {"thigh": 0.0, "knee": 6.0, "dorsi": -45.0, "abduct": 5.0}),
]
TREAD_LEG_REST = (0.38, 0.80)
# 体: 背骨と胸の前への傾きの合計（度）・胸だけの曲げ（正で丸める）・腰の高さ（脚の長さを 1 とする）。
# 蹴り終わった 0.78 にいちばん浮き、脚を引き寄せる間にゆっくり沈んで 0.38 でいちばん低くなる。蹴る間は前への傾きが少し深くなる。
# 胸はかき終わり（0.38）で開き、かき込み（0.60）で丸める。頭は head_level で水平に保つ
TREAD_BODY = [
    (0.10, {"lean": 9.5, "chest": 0.0, "rise": 0.005}),
    (0.38, {"lean": 8.0, "chest": -3.0, "rise": -0.02}),
    (0.60, {"lean": 11.0, "chest": 4.0, "rise": 0.005}),
    (0.78, {"lean": 12.0, "chest": 1.0, "rise": 0.02}),
]
# 根元の関節より先の関節を遅らせる位相（肘・前腕のひねりと手首・膝・足首）。先が少し遅れてついてくるので、向きを変えるところが角張らない
TREAD_LAG = {"elbow": 0.02, "twist": 0.02, "wrist": 0.02, "knee": 0.03, "dorsi": 0.03}


def lagged(p, keys, lag, rest=()):
    """flowing の値を、名前ごとに lag の位相だけ遅らせて取る"""
    return {name: flowing(p - lag.get(name, 0.0), keys, rest)[name] for name in keys[0][1]}


def tread(t):
    p = t / TREAD_LENGTH
    b = empty()
    arm = lagged(p, arm_keys(TREAD_ARMS), TREAD_LAG, TREAD_ARM_REST)
    leg = lagged(p, TREAD_LEGS, TREAD_LAG, TREAD_LEG_REST)
    body = flowing(p, TREAD_BODY)
    b["spine"] = [body["lean"] / 2, 0.0, 0.0]
    b["chest"] = [body["lean"] / 2 + body["chest"], 0.0, 0.0]
    head_level(b)
    for side in ("left", "right"):
        point_arm(b, side, (arm["upper_front"], arm["upper_lower"]), arm["roll"], arm["elbow"], arm["twist"], arm["wrist"])
        set_leg(b, side, leg["thigh"], leg["knee"], leg["dorsi"], abduct=leg["abduct"])
    return b, [0.0, body["rise"], 0.0]


# ---- 登る（はしご・つた） -------------------------------------------------------------------------

# はしごやつたに掴まって上り下りする。左手と右足、右手と左足を交互に上の段へ伸ばす（1 周で両手を 1 回ずつ）。
# 上の手は頭の前上の段を肘をほぼ伸ばして掴み、下の手は胸の前の段を肘を曲げて掴む。上の足は膝を曲げて上の段に、下の足はほぼ伸ばして下の段に置く（足の裏は水平）。
# バニラは上り下りで脚の振りが進まないので、Keshin は上下に動いた距離で進める（MotionPlayer の CLIMB_CYCLE ブロックで 1 周。下りるときは逆に回り、止まると止まる）。
# cadence は使わない（1 とする）。値は左で書く
CLIMB = {
    "lean": 6.0, "arm_lower": 85.0,
    "high_swing": -135.0, "high_elbow": 15.0, "low_swing": -40.0, "low_elbow": 110.0,
    "high_thigh": 60.0, "high_knee": 95.0, "low_thigh": 8.0, "low_knee": 12.0,
}


def climb(p):
    c = CLIMB
    b = empty()
    # 1 で左手と右足が上、0 で右手と左足が上
    up = (1 + math.cos(2 * math.pi * p)) / 2
    b["spine"] = [c["lean"] / 2, 0.0, 0.0]
    b["chest"] = [c["lean"] / 2, 0.0, 0.0]
    head_level(b)
    for side, k in (("left", up), ("right", 1 - up)):
        swing = c["low_swing"] + (c["high_swing"] - c["low_swing"]) * k
        elbow = c["low_elbow"] + (c["high_elbow"] - c["low_elbow"]) * k
        set_arm(b, side, swing, c["arm_lower"], elbow)
    for side, k in (("left", 1 - up), ("right", up)):
        thigh = c["low_thigh"] + (c["high_thigh"] - c["low_thigh"]) * k
        knee = c["low_knee"] + (c["high_knee"] - c["low_knee"]) * k
        set_leg(b, side, thigh, knee, knee - thigh)
    return b, [0.0, 0.0, 0.0]


# ---- 這う（ほふく前進） ------------------------------------------------------------------------------

# 1 ブロックの隙間などで這うとき（水の外で泳ぐ姿勢。ユーザーの指定でほふく前進）。体を腹ばいに寝かせるのは mod がバニラと同じ置き方で決め、
# 高さは mod が体のいちばん低いところを床に合わせるので、モーションは立った体の向きのまま手足と胴だけを動かす（+Y が進む向き、+Z が床の側）。
# 左の肘を前へ出して床に着け、体を引き寄せながら肘を脇へ引き、浮かせて前へ戻す。右の肘は半周ずれ、膝はそれぞれ反対の肘と一緒に、
# 外へ開いて脇の方へ引き寄せ（膝の内側を床に着ける）、すねの内側で床を後ろへ押して伸ばす。胴は引き寄せた膝の側へ縮めて、その側の腰を少し浮かせる。
# 脚の振り（這うと 1 ブロックで約 4 進む）で、CRAWL_STRIDE ブロックに 1 周する（cadence はその速さ）。値は左で書く
CRAWL_STRIDE = 0.9
CRAWL_CADENCE = (1.0 / (4.0 * CRAWL_STRIDE)) / (0.6662 / (2 * math.pi))
# 左腕（位相 0 で左の肘を前に着く）。上腕と前腕の向きは toward の (前への角度, 下への角度)。床に着いた前腕は床と平行（前への角度 180°）で、手のひらは床へ向ける
CRAWL_ARMS = [
    (0.00, {"upper_front": 38.7, "upper_lower": -36.9, "fore_front": 180.0, "fore_lower": -55.0, "palm_front": 90.0, "palm_lower": 0.0}),
    (0.50, {"upper_front": 39.8, "upper_lower": 14.5, "fore_front": 180.0, "fore_lower": -80.0, "palm_front": 90.0, "palm_lower": 0.0}),
    (0.65, {"upper_front": 15.0, "upper_lower": -5.0, "fore_front": 190.0, "fore_lower": -45.0, "palm_front": 90.0, "palm_lower": 0.0}),
    (0.85, {"upper_front": 35.0, "upper_lower": -40.0, "fore_front": 190.0, "fore_lower": -50.0, "palm_front": 90.0, "palm_lower": 0.0}),
]
# 左脚（位相 0 で膝をいちばん引き寄せる）。太ももを外へ開く角度と前（床の側）へ出す角度（bend_leg と同じ測り方）、膝の曲げ、太ももの外旋（膝の曲がる向きを、
# 太ももの後ろから内へ回す角度。0 なら足は背中の側へ上がり、90 なら床に沿って内へ曲がる）、足首の背屈（度）。
# 外旋は膝を引き寄せるあいだだけ大きくし、脚を伸ばして押すところでは膝を床へ向けて戻す（ずっと 90° ほどひねっていると、伸ばした脚でも膝が横を向き、
# 付け根の肌が絞られて細く折れて見える）。外旋をやめて足を背中の側へ上げる案も試したが、足をバタバタさせているようにしか見えないので、
# 引き寄せるあいだは付け根の肌が少しひねられてもこちらにする（ユーザーの指定、2026-12-28）
CRAWL_LEGS = [
    (0.00, {"abduct": 50.0, "forward": 20.0, "knee": 100.0, "twist": 70.0, "dorsi": -20.0}),
    (0.20, {"abduct": 30.0, "forward": 10.0, "knee": 55.0, "twist": 55.0, "dorsi": -35.0}),
    (0.45, {"abduct": 8.0, "forward": 3.0, "knee": 10.0, "twist": 10.0, "dorsi": -50.0}),
    (0.75, {"abduct": 30.0, "forward": 5.0, "knee": 65.0, "twist": 60.0, "dorsi": -35.0}),
]
# 胴: 腰を長い軸のまわりに回して引き寄せた膝の側を浮かせる量（度。背骨で半分戻す）と、背骨と胸を引き寄せた膝の側へ縮める量（度）
CRAWL = {"roll": 8.0, "bend": 6.0}


def leg_vectors(abduct, forward, knee, twist):
    """太ももを外へ abduct 度・前へ forward 度向け（bend_leg と同じ測り方）、膝を knee 度曲げ、太ももを twist 度外旋したときの、太ももとすねの向き（bend_leg に渡す形）"""
    a = math.radians(abduct)
    f = math.radians(forward)
    t = [math.sin(a), -math.cos(a) * math.cos(f), math.cos(a) * math.sin(f)]
    t0 = mul(mat_x(-forward), mat_z(abduct))
    side = apply(t0, [1.0, 0.0, 0.0])
    front = apply(t0, [0.0, 0.0, 1.0])
    w = math.radians(twist)
    behind = [-math.cos(w) * front[i] - math.sin(w) * side[i] for i in range(3)]
    k = math.radians(knee)
    return t, [math.cos(k) * t[i] + math.sin(k) * behind[i] for i in range(3)]


def crawl(p):
    c = CRAWL
    b = empty()
    # 1 で右の膝を引き寄せて左の肘を前に着いたところ、−1 でその逆
    sway = math.cos(2 * math.pi * p)
    b["hips"] = [0.0, -c["roll"] * sway, 0.0]
    b["spine"] = [0.0, c["roll"] * 0.5 * sway, c["bend"] * sway]
    b["chest"] = [0.0, 0.0, c["bend"] * 0.5 * sway]
    head_level(b)
    arms = arm_keys(CRAWL_ARMS)
    for side, q in (("left", p), ("right", p + 0.5)):
        a = flowing(q, arms)
        point_arm(b, side, (a["upper_front"], a["upper_lower"]), a["roll"], a["elbow"], a["twist"], a["wrist"])
    for side, q in (("left", p + 0.5), ("right", p)):
        g = flowing(q, CRAWL_LEGS)
        thigh, shin = leg_vectors(g["abduct"], g["forward"], g["knee"], g["twist"])
        bend_leg(b, side, thigh, shin, g["dorsi"])
    return b, [0.0, 0.0, 0.0]


# ---- エリトラで滑空 ---------------------------------------------------------------------------------

# エリトラで飛んでいるとき（ユーザーの指定で、腕を体に沿わせて後ろへ流す）。体を飛ぶ向きへ倒すのは mod がバニラと同じ置き方で決め、頭の上下もバニラ（前を見る）なので、
# モーションは立った体の向きのまま手足と胴だけを動かす（+Y が頭の側、+Z が体の前で、水平に飛ぶと下）。
# glide は両腕を体の横に沿わせて少し後ろへ流し、手のひらを体へ向ける。脚はそろえて伸ばし、つま先を伸ばす。背中は少し反らせる。
# glide-wide は両腕を翼のように横へ広げて（手のひらは体の前＝下へ）、glide-left・glide-right はその片方の腕だけを広げたもの。
# MotionPlayer がこの 4 つを、上を向くほど両腕を広げ、曲がる向きの外側の腕を広げるように混ぜる。4 秒で 1 回息をする。値は左で書く
GLIDE = {
    "spine": -2.0, "chest": -3.0,
    "tight_front": -20.0, "tight_lower": 78.0, "tight_elbow": 6.0,
    "wide_front": -5.0, "wide_lower": 35.0, "wide_roll": 10.0, "wide_elbow": 14.0,
    "thigh": -3.0, "knee": 4.0, "dorsi": -40.0, "abduct": 2.0,
}


def glide(t, wide=()):
    """エリトラで滑空する。[wide] に挙げた側（"left"・"right"）の腕を広げる"""
    c = GLIDE
    b = empty()
    breath = math.sin(2 * math.pi * t / 4)
    b["spine"] = [c["spine"], 0.0, 0.0]
    b["chest"] = [c["chest"] - breath * 0.5, 0.0, 0.0]
    head_level(b)
    for side in ("left", "right"):
        if side in wide:
            upper, roll, elbow, palm = (c["wide_front"], c["wide_lower"]), c["wide_roll"], c["wide_elbow"] + breath, (90.0, 0.0)
        else:
            upper, roll, elbow, palm = (c["tight_front"], c["tight_lower"]), 0.0, c["tight_elbow"], (180.0, 0.0)
        twist, wrist = palm_twist(upper, roll, elbow, palm)
        point_arm(b, side, upper, roll, elbow, twist, wrist)
        set_leg(b, side, c["thigh"], c["knee"], c["dorsi"], abduct=c["abduct"])
    return b, [0.0, 0.0, 0.0]


# 激流で回るとき（ユーザーの指定で、トライデントを突き出す）。体を視線の向きへ倒して長い軸のまわりに回すのは mod がバニラと同じ置き方で決め、頭も体にまっすぐ揃えるので、
# モーションは立った体の向きのまま（+Y が進む向き）手足だけを置く。トライデントを持つ腕は、ユーザーの指定（2026-12-28）で顔の前の斜め上へまっすぐ伸ばす
# （真上と真正面の間の 45°。体の真ん中へ 5° 寄せる）。真上へ伸ばすと、肩の狭い SELESTIA や髪の多い Alicia Solid では腕が頭と髪に埋もれて見えなかった。
# 手のひらは内へ向ける（トライデントは mod が体の芯に平行になるよう持ち直す）。もう片方の腕は体の横に沿わせ、脚はそろえて伸ばし、つま先を伸ばす。
# riptide-right は右手、riptide-left は左手でトライデントを持つ。値は左で書く
RIPTIDE = {
    "reach_front": 95.0, "reach_lower": -45.0, "reach_elbow": 3.0,
    "side_front": -8.0, "side_lower": 82.0, "side_elbow": 4.0,
    "knee": 3.0, "dorsi": -45.0, "abduct": 1.0,
}


def riptide(_, hand):
    """激流で回る。[hand]（"left"・"right"）の腕でトライデントを顔の前の斜め上へ突き出す"""
    c = RIPTIDE
    b = empty()
    head_level(b)
    for side in ("left", "right"):
        if side == hand:
            upper, elbow = (c["reach_front"], c["reach_lower"]), c["reach_elbow"]
        else:
            upper, elbow = (c["side_front"], c["side_lower"]), c["side_elbow"]
        twist, wrist = palm_twist(upper, 0.0, elbow, (180.0, 0.0))
        point_arm(b, side, upper, 0.0, elbow, twist, wrist)
        set_leg(b, side, 0.0, c["knee"], c["dorsi"], abduct=c["abduct"])
    return b, [0.0, 0.0, 0.0]


# ---- 書き出し ------------------------------------------------------------------------------------

def feet_under(bones):
    """両足の足首の前後の位置の平均（腰の真下からのずれ）。止まった姿勢で足を体の下に置くのに使う"""
    h = leg_heights(bones)
    return (h["left"][1] + h["right"][1]) / 2


def build(name, fn, times, mode, length=None, loop=False):
    """
    [fn] を [times] で切ってキーにする。[mode] は腰の高さの決め方:
    "ground" は低いほうの足を地面に着け、足首が腰の真下（立っているときと同じ所）に来るよう腰を前後にずらす、
    "above" は足が地面より下に出ないところまで上げる（宙にいる姿勢。跳んだ直後や着く直前に地面へめり込まないように）、
    "keep" は fn のずれのまま、"free" は fn のずれのままで、足と地面を比べない（横になる・水の中など、地面に立たない姿勢）
    """
    poses = [fn(t) for t in times]
    hips = []
    for (b, off) in poses:
        if mode == "ground":
            hips.append([off[0], ground(b), -feet_under(b)])
        elif mode == "above":
            hips.append([off[0], max(off[1], ground(b)), off[2]])
        else:
            hips.append(list(off))
    if mode != "free":
        check(name, poses, hips, mode)
    doc = {"format": "keshin-motion", "version": 1, "name": name, "length": length}
    if loop:
        doc["loop"] = True
    return finish(doc, times, [b for b, _ in poses], hips)


def build_gait(name, gait, upper, cadence, keys=32):
    """足の運びのモーション（cycle）を作る"""
    times = [k / keys for k in range(keys)]
    poses = gait_poses(gait, upper, times)
    gait_check(name, gait, times, poses)
    doc = {"format": "keshin-motion", "version": 1, "name": name, "cycle": True, "cadence": cadence}
    return finish(doc, times, [b for b, _ in poses], [off for _, off in poses])


def finish(doc, times, bones, hips):
    continuous(doc["name"], bones, doc.get("loop", False) or doc.get("cycle", False))
    doc["keys"] = [round(t, 5) for t in times]
    doc["bones"] = {bone: [[round(v, 2) + 0.0 for v in b[bone]] for b in bones] for bone in BONES}
    doc["hips"] = [[round(v, 4) + 0.0 for v in h] for h in hips]
    return doc


def nearest_euler(prev, e):
    """e と同じ回転を表す角度のうち、prev にいちばん近いもの（成分ごとに 360 の倍数を足したものと、もう一つの表し方 (x + 180, 180 − y, z + 180) から選ぶ）"""
    best = None
    for base in (e, [e[0] + 180.0, 180.0 - e[1], e[2] + 180.0]):
        c = [v + 360.0 * round((p - v) / 360.0) for v, p in zip(base, prev)]
        d = max(abs(c[i] - prev[i]) for i in range(3))
        if best is None or d < best[0]:
            best = (d, c)
    return best[1]


def continuous(name, bones, wraps):
    """
    キーの間は角度を成分ごとにまっすぐ混ぜるので、骨ごとに前のキーにいちばん近い表し方へそろえ、±180° をまたぐ跳びや表し方の入れ替わりで回りすぎないようにする。
    繰り返すモーションは最後のキーから最初のキーへも混ぜるので、そこがそろわなければ止める
    """
    for bone in BONES:
        for i in range(1, len(bones)):
            bones[i][bone] = nearest_euler(bones[i - 1][bone], bones[i][bone])
        if wraps and len(bones) > 1:
            back = nearest_euler(bones[-1][bone], bones[0][bone])
            if max(abs(back[k] - bones[0][bone][k]) for k in range(3)) > 1e-6:
                raise SystemExit(f"{name} の {bone}: 最後のキーから最初のキーへの角度がそろいません")


def check(name, poses, hips, mode):
    """足が地面にめり込まないこと"""
    lowest = []
    for (b, _), h in zip(poses, hips):
        legs = leg_heights(b)
        lowest.append(min(legs["left"][0], legs["right"][0]) + h[1])
    low = min(lowest)
    if mode in ("ground", "above") and low < -0.005:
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
    docs = [
        build("idle", idle, [k * 0.25 for k in range(16)], "ground", length=4.0, loop=True),
        build_gait("walk", WALK, walk_upper, cadence=0.7),
        build_gait("run", RUN, run_upper, cadence=0.7),
        build("crouch-idle", crouch_idle, [k * 0.5 for k in range(8)], "ground", length=4.0, loop=True),
        build_gait("crouch-walk", CROUCH_WALK, crouch_walk_upper, cadence=1.8),
        build_kneel("crouch-bow-right", kneel_bow_right, "left"),
        build_kneel("crouch-bow-left", kneel_bow_left, "right"),
        build("jump", jump, [0.0], "above", length=1.0),
        build("fall", fall, [0.0], "above", length=1.0),
        build("sit", sit, [k * 0.5 for k in range(8)], "keep", length=4.0, loop=True),
        build("ride", ride, [k * 0.5 for k in range(8)], "keep", length=4.0, loop=True),
        build("ride-wide", ride_wide, [k * 0.5 for k in range(8)], "keep", length=4.0, loop=True),
        build("sleep", sleep, [k * 0.5 for k in range(8)], "free", length=4.0, loop=True),
        build_cycle("swim", swim, SWIM_CADENCE),
        build("tread", tread, [k * 0.05 for k in range(36)], "free", length=TREAD_LENGTH, loop=True),
        build_cycle("climb", climb, 1.0),
        build_cycle("crawl", crawl, CRAWL_CADENCE),
        build("glide", glide, [k * 0.5 for k in range(8)], "free", length=4.0, loop=True),
        build("glide-wide", lambda t: glide(t, ("left", "right")), [k * 0.5 for k in range(8)], "free", length=4.0, loop=True),
        build("glide-left", lambda t: glide(t, ("left",)), [k * 0.5 for k in range(8)], "free", length=4.0, loop=True),
        build("glide-right", lambda t: glide(t, ("right",)), [k * 0.5 for k in range(8)], "free", length=4.0, loop=True),
        build("riptide-right", lambda t: riptide(t, "right"), [0.0], "free", length=1.0),
        build("riptide-left", lambda t: riptide(t, "left"), [0.0], "free", length=1.0),
    ]
    for d in docs:
        write(d)
    print(f"{len(docs)} 個を {OUT} に書き出しました")


if __name__ == "__main__":
    main()
