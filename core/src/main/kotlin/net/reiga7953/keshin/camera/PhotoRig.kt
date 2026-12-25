package net.reiga7953.keshin.camera

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * VRChat 風カメラの置き方とつまみの値（設計書「VRChat 風カメラ」）。Minecraft に依らない計算だけを持ち、Mod が毎フレーム [view] を呼んで視点に使う。
 *
 * 向きは Minecraft と同じ: yaw は度で 0 が +Z、増えると上から見て時計回り。pitch は度で正が下向き。
 * カメラは「目標」（目から大きさ × [TARGET_DROP] 下、胸のあたり）を基準に置く。
 * - ローカル: 目標から見たカメラの位置を、体の向きからの角度・仰角・距離（× 大きさ）で持ち、体と一緒に動かす
 * - ワールド: 切り替えたときの位置と向きをその場に残す
 * 自撮りか追従のときは「狙う」: いつも目標を向き、右ドラッグで目標のまわりを回る。狙わないときは、右ドラッグでその場で向きを変える
 */
class PhotoRig {
    enum class Mode { SELFIE, NORMAL }
    enum class Space { LOCAL, WORLD }

    /** そのフレームのプレイヤー。目の位置（寝姿勢なら下げた目）、体と視線の向き（度）、大きさ */
    data class Subject(val eyeX: Double, val eyeY: Double, val eyeZ: Double, val bodyYaw: Float, val viewYaw: Float, val viewPitch: Float, val scale: Float)

    /** カメラの位置と向き */
    data class View(val x: Double, val y: Double, val z: Double, val yaw: Float, val pitch: Float)

    var mode = Mode.SELFIE
        private set
    var space = Space.LOCAL
        private set
    var follow = false
    var flip = false
    var grid = true

    /** 画角（度） */
    var fov = DEFAULT_FOV
        set(value) {
            field = value.coerceIn(MIN_FOV, MAX_FOV)
        }

    /** 露出の刻み（1/3 EV 単位。-[EXPOSURE_STEPS]..[EXPOSURE_STEPS]） */
    var exposureStep = 0
        set(value) {
            field = value.coerceIn(-EXPOSURE_STEPS, EXPOSURE_STEPS)
        }

    // ローカルの置き方: 目標から見たカメラの位置（体の向きからの角度・仰角・距離 ÷ 大きさ）と、狙わないときの向き（体の向きからの yaw と pitch）
    private var azimuth = 0.0
    private var elevation = 0.0
    private var distance = 0.0
    private var relYaw = 0f
    private var relPitch = 0f

    // ワールドの置き方
    private var worldX = 0.0
    private var worldY = 0.0
    private var worldZ = 0.0
    private var worldYaw = 0f
    private var worldPitch = 0f

    init {
        resetPose()
    }

    /** 目標を向き、右ドラッグで目標のまわりを回るか */
    val aiming: Boolean get() = mode == Mode.SELFIE || follow

    /** 露出の EV */
    val exposureEv: Double get() = exposureStep / 3.0

    /** 露出で光の量に掛ける倍率 */
    val exposureMultiplier: Double get() = 2.0.pow(exposureEv)

    /** 露出のつまみの位置（0 が下、1 が上） */
    var exposureSlider: Double
        get() = (exposureStep + EXPOSURE_STEPS) / (2.0 * EXPOSURE_STEPS)
        set(value) {
            exposureStep = Math.round(value.coerceIn(0.0, 1.0) * 2 * EXPOSURE_STEPS).toInt() - EXPOSURE_STEPS
        }

    /** ズームのつまみの位置（0 が下で広角、1 が上で望遠） */
    var zoomSlider: Double
        get() = ((MAX_FOV - fov) / (MAX_FOV - MIN_FOV)).toDouble()
        set(value) {
            fov = (MAX_FOV - value.coerceIn(0.0, 1.0) * (MAX_FOV - MIN_FOV)).toFloat()
        }

    /** その subject のときのカメラ */
    fun view(s: Subject): View {
        val tx = s.eyeX
        val ty = s.eyeY - TARGET_DROP * s.scale
        val tz = s.eyeZ
        val placed = when (space) {
            Space.LOCAL -> {
                val o = spherical(s.bodyYaw + azimuth, elevation, distance * s.scale)
                View(tx + o[0], ty + o[1], tz + o[2], s.bodyYaw + relYaw, relPitch)
            }
            Space.WORLD -> View(worldX, worldY, worldZ, worldYaw, worldPitch)
        }
        return if (aiming) lookAt(placed, tx, ty, tz) else placed
    }

    /** 右ドラッグ（画面の画素）。狙うときは目標のまわりを回り、狙わないときはその場で向きを変える */
    fun drag(dx: Double, dy: Double, s: Subject) {
        if (aiming) {
            when (space) {
                Space.LOCAL -> {
                    azimuth += dx * ORBIT_PER_PIXEL
                    elevation = (elevation + dy * ORBIT_PER_PIXEL).coerceIn(-MAX_ELEVATION, MAX_ELEVATION)
                }
                Space.WORLD -> {
                    val ty = s.eyeY - TARGET_DROP * s.scale
                    val ox = worldX - s.eyeX
                    val oy = worldY - ty
                    val oz = worldZ - s.eyeZ
                    val r = sqrt(ox * ox + oy * oy + oz * oz)
                    if (r < 1e-6) return
                    val yaw = posYaw(ox, oz) + dx * ORBIT_PER_PIXEL
                    val el = (Math.toDegrees(atan2(oy, hypot(ox, oz))) + dy * ORBIT_PER_PIXEL).coerceIn(-MAX_ELEVATION, MAX_ELEVATION)
                    val o = spherical(yaw, el, r)
                    worldX = s.eyeX + o[0]
                    worldY = ty + o[1]
                    worldZ = s.eyeZ + o[2]
                }
            }
        } else {
            when (space) {
                Space.LOCAL -> {
                    relYaw += (dx * LOOK_PER_PIXEL).toFloat()
                    relPitch = (relPitch + dy * LOOK_PER_PIXEL).toFloat().coerceIn(-90f, 90f)
                }
                Space.WORLD -> {
                    worldYaw += (dx * LOOK_PER_PIXEL).toFloat()
                    worldPitch = (worldPitch + dy * LOOK_PER_PIXEL).toFloat().coerceIn(-90f, 90f)
                }
            }
        }
    }

    /** 目標との距離に [factor] を掛ける（大きさ × [MIN_DISTANCE]〜[MAX_DISTANCE] m） */
    fun scaleDistance(factor: Double, s: Subject) {
        when (space) {
            Space.LOCAL -> distance = (distance * factor).coerceIn(MIN_DISTANCE, MAX_DISTANCE)
            Space.WORLD -> {
                val ty = s.eyeY - TARGET_DROP * s.scale
                val ox = worldX - s.eyeX
                val oy = worldY - ty
                val oz = worldZ - s.eyeZ
                val r = sqrt(ox * ox + oy * oy + oz * oz)
                if (r < 1e-6) return
                val k = (r * factor).coerceIn(MIN_DISTANCE * s.scale, MAX_DISTANCE * s.scale) / r
                worldX = s.eyeX + ox * k
                worldY = ty + oy * k
                worldZ = s.eyeZ + oz * k
            }
        }
    }

    /** ホイールのズーム。上へ回す（正）と望遠 */
    fun zoom(notches: Double) {
        fov = (fov * ZOOM_PER_NOTCH.pow(notches)).toFloat()
    }

    /** 固定のローカルとワールドを切り替える。今のカメラの位置と向きは変えない */
    fun toggleSpace(s: Subject) {
        val v = view(s)
        if (space == Space.LOCAL) {
            worldX = v.x; worldY = v.y; worldZ = v.z
            worldYaw = v.yaw; worldPitch = v.pitch
            space = Space.WORLD
        } else {
            val ty = s.eyeY - TARGET_DROP * s.scale
            val ox = v.x - s.eyeX
            val oy = v.y - ty
            val oz = v.z - s.eyeZ
            val r = sqrt(ox * ox + oy * oy + oz * oz)
            azimuth = posYaw(ox, oz) - s.bodyYaw
            elevation = if (r < 1e-6) 0.0 else Math.toDegrees(atan2(oy, hypot(ox, oz)))
            distance = (r / s.scale).coerceIn(MIN_DISTANCE, MAX_DISTANCE)
            relYaw = v.yaw - s.bodyYaw
            relPitch = v.pitch
            space = Space.LOCAL
        }
    }

    /** 自撮りと通常を切り替え、そのモードの最初の置き方とローカルに戻す */
    fun toggleMode() {
        mode = if (mode == Mode.SELFIE) Mode.NORMAL else Mode.SELFIE
        resetPose()
    }

    /** 置き方・ズーム・露出・左右反転を最初に戻す（モード・追従・グリッドはそのまま） */
    fun reset() {
        resetPose()
        fov = DEFAULT_FOV
        exposureStep = 0
        flip = false
    }

    private fun resetPose() {
        space = Space.LOCAL
        when (mode) {
            Mode.SELFIE -> {
                azimuth = 0.0
                elevation = SELFIE_ELEVATION
                distance = SELFIE_DISTANCE
                relYaw = 180f
                relPitch = 0f
            }
            Mode.NORMAL -> {
                // 目の前 NORMAL_FORWARD の点（目標から上へ TARGET_DROP、前へ NORMAL_FORWARD）
                azimuth = 0.0
                elevation = Math.toDegrees(atan2(TARGET_DROP, NORMAL_FORWARD))
                distance = hypot(TARGET_DROP, NORMAL_FORWARD)
                relYaw = 0f
                relPitch = 0f
            }
        }
    }

    companion object {
        const val DEFAULT_FOV = 70f
        const val MIN_FOV = 10f
        const val MAX_FOV = 110f
        const val EXPOSURE_STEPS = 6

        /** 目から目標（胸のあたり）までの下がり（m、× 大きさ） */
        const val TARGET_DROP = 0.4

        /** 自撮りの最初の距離（m、× 大きさ）と仰角（度） */
        const val SELFIE_DISTANCE = 1.8
        const val SELFIE_ELEVATION = 5.0

        /** 通常の最初の位置: 目から前へ（m、× 大きさ） */
        const val NORMAL_FORWARD = 0.35

        const val MIN_DISTANCE = 0.3
        const val MAX_DISTANCE = 8.0
        const val MAX_ELEVATION = 80.0

        /** 右ドラッグ 1 画素で回る角度（度） */
        const val ORBIT_PER_PIXEL = 0.3

        /** 狙わないときの右ドラッグ 1 画素で向きが変わる角度（度） */
        const val LOOK_PER_PIXEL = 0.15

        /** ホイール 1 目盛りで画角に掛ける値 */
        const val ZOOM_PER_NOTCH = 0.9

        /** yaw の方向へ、仰角 [elevation] で [r] 進んだ位置のずれ */
        fun spherical(yaw: Double, elevation: Double, r: Double): DoubleArray {
            val y = Math.toRadians(yaw)
            val e = Math.toRadians(elevation)
            val h = cos(e) * r
            return doubleArrayOf(-sin(y) * h, sin(e) * r, cos(y) * h)
        }

        /** 目標から見て、ずれ (ox, oz) がある向きの yaw（度） */
        fun posYaw(ox: Double, oz: Double): Double = Math.toDegrees(atan2(-ox, oz))

        /** [from] の位置から (tx, ty, tz) を向いたカメラ */
        fun lookAt(from: View, tx: Double, ty: Double, tz: Double): View {
            val dx = tx - from.x
            val dy = ty - from.y
            val dz = tz - from.z
            val h = hypot(dx, dz)
            if (h < 1e-9 && kotlin.math.abs(dy) < 1e-9) return from
            val yaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
            val pitch = Math.toDegrees(atan2(-dy, h)).toFloat()
            return View(from.x, from.y, from.z, yaw, pitch)
        }
    }
}
