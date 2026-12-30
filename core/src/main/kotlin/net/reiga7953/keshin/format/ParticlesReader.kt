package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.FloatRange
import net.reiga7953.keshin.model.ParticleBlend
import net.reiga7953.keshin.model.ParticleBurst
import net.reiga7953.keshin.model.ParticleGradient
import net.reiga7953.keshin.model.ParticleGradientMode
import net.reiga7953.keshin.model.ParticleScaling
import net.reiga7953.keshin.model.ParticleShape
import net.reiga7953.keshin.model.ParticleShapeType
import net.reiga7953.keshin.model.ParticleSpace
import net.reiga7953.keshin.model.ParticleSystemDef
import net.reiga7953.keshin.model.Particles
import net.reiga7953.keshin.model.Rgba

/** `particles.json` を読む（設計書「particles.json」）。無いキーは既定値（Unity の既定値）として読む */
internal object ParticlesReader {
    const val SOURCE = "particles.json"

    fun read(bytes: ByteArray, nodeNames: List<String>, imageCount: Int, limits: KeshinLimits): Particles {
        val o = StrictJson.parse(bytes, SOURCE)
        val systems = o.array("systems").limit(limits.maxParticleSystems, "パーティクル").objects().map { s -> system(s, nodeNames, imageCount, limits) }
        return Particles(systems)
    }

    private fun system(s: JsonObject, nodeNames: List<String>, imageCount: Int, limits: KeshinLimits): ParticleSystemDef {
        val colors = s.arrayOrNull("color")?.let { a ->
            if (a.size != 2) reject("${a.path} の要素は 2 個です（${a.size} 個あります）")
            a.items.mapIndexed { i, v -> v.asArray(a.at(i)).rgba(0f..1f) }
        }
        val shape = s.objOrNull("shape")?.let(::shape)
        return ParticleSystemDef(
            name = s.text("name", limits.maxStringBytes),
            node = s.namedRef("node", nodeNames, "ノード"),
            duration = s.positiveOrNull("duration", MAX_TIME) ?: 5f,
            loop = s.bool("loop", true),
            startDelay = s.floatOrNull("startDelay", 0f..MAX_TIME) ?: 0f,
            lifetime = s.range("lifetime", 0f..MAX_TIME, positive = true) ?: FloatRange(5f),
            speed = s.range("speed", -MAX_SPEED..MAX_SPEED) ?: FloatRange(5f),
            size = s.range("size", 0f..MAX_LENGTH) ?: FloatRange(1f),
            colorMin = colors?.get(0) ?: Rgba.WHITE,
            colorMax = colors?.get(1) ?: Rgba.WHITE,
            gravity = s.floatOrNull("gravity", -MAX_GRAVITY..MAX_GRAVITY) ?: 0f,
            space = s.choiceOrNull("simulationSpace", SPACES) ?: ParticleSpace.LOCAL,
            simulationSpeed = s.positiveOrNull("simulationSpeed", MAX_SIMULATION_SPEED) ?: 1f,
            scaling = s.choiceOrNull("scalingMode", SCALINGS) ?: ParticleScaling.LOCAL,
            maxParticles = s.intOrNull("maxParticles", 0..limits.maxParticlesPerSystem) ?: 1000,
            rate = s.floatOrNull("rate", 0f..MAX_RATE) ?: 10f,
            bursts = s.arrayOrNull("bursts")?.limit(limits.maxParticleBursts, "バースト")?.objects()?.map(::burst) ?: emptyList(),
            shape = shape,
            colorOverLifetime = s.objOrNull("colorOverLifetime")?.let { gradient(it, limits) },
            sizeOverLifetime = s.arrayOrNull("sizeOverLifetime")?.curveKeys(limits.maxKeysPerTrack, 0f..1f),
            image = s.indexOrNull("image", imageCount, "画像") ?: -1,
            clamp = (s.choiceOrNull("wrap", WRAPS) ?: false),
            blend = s.choiceOrNull("blend", BLENDS) ?: ParticleBlend.ALPHA,
            tint = s.arrayOrNull("tint")?.rgba(0f..MAX_TINT) ?: Rgba.WHITE,
        )
    }

    private fun burst(b: JsonObject): ParticleBurst {
        val count = b.array("count")
        val minMax = count.ints(0..MAX_BURST_COUNT)
        if (minMax.size != 2) reject("${count.path} の要素は 2 個です（${minMax.size} 個あります）")
        if (minMax[1] < minMax[0]) reject("${count.path} の最大 ${minMax[1]} が最小 ${minMax[0]} より小さいです")
        return ParticleBurst(
            time = b.float("time", 0f..MAX_TIME),
            minCount = minMax[0],
            maxCount = minMax[1],
            cycles = b.intOrNull("cycles", 1..MAX_BURST_CYCLES) ?: 1,
            interval = b.positiveOrNull("interval", MAX_TIME) ?: 0.01f,
            probability = b.floatOrNull("probability", 0f..1f) ?: 1f,
        )
    }

    private fun shape(o: JsonObject): ParticleShape {
        val type = o.choice("type", SHAPES)
        val round = type != ParticleShapeType.BOX && type != ParticleShapeType.BOX_SHELL
        val cone = type == ParticleShapeType.CONE || type == ParticleShapeType.CONE_VOLUME
        val forbidden = ArrayList<String>()
        if (!round) forbidden += listOf("radius", "radiusThickness")
        if (!cone) forbidden += "angle"
        if (type != ParticleShapeType.CONE_VOLUME) forbidden += "length"
        o.forbid(forbidden, "type が ${o.string("type")} のとき")
        val rotation = o.arrayOrNull("rotation")?.unitQuat() ?: Quat.IDENTITY
        return ParticleShape(
            type = type,
            radius = o.floatOrNull("radius", 0f..MAX_LENGTH) ?: 1f,
            radiusThickness = o.floatOrNull("radiusThickness", 0f..1f) ?: 1f,
            angle = o.floatOrNull("angle", 0f..90f) ?: 25f,
            length = o.floatOrNull("length", 0f..MAX_LENGTH) ?: 5f,
            position = o.vec3OrNull("position") ?: Vec3.ZERO,
            rotation = rotation,
            scale = o.vec3OrNull("scale") ?: Vec3.ONE,
        )
    }

    private fun gradient(o: JsonObject, limits: KeshinLimits): ParticleGradient {
        fun keys(key: String, width: Int, what: String): FloatArray {
            val a = o.array(key)
            if (a.size !in 1..limits.maxGradientKeys) reject("${a.path} の${what}のキーの数 ${a.size} が範囲外です（1～${limits.maxGradientKeys} 個）")
            val out = FloatArray(a.size * width)
            for (k in 0 until a.size) {
                val key4 = a.items[k].asArray(a.at(k)).fixedFloats(width, 0f..1f)
                if (k > 0 && key4[0] < out[(k - 1) * width]) reject("${a.at(k)} の時刻 ${key4[0]} が前のキーの時刻 ${out[(k - 1) * width]} より前です")
                key4.copyInto(out, k * width)
            }
            return out
        }
        return ParticleGradient(o.choiceOrNull("mode", GRADIENT_MODES) ?: ParticleGradientMode.BLEND, keys("colors", 4, "色"), keys("alphas", 2, "透明度"))
    }

    private fun JsonArray.rgba(range: ClosedFloatingPointRange<Float>): Rgba {
        val f = fixedFloats(4, range)
        return Rgba(f[0], f[1], f[2], f[3])
    }

    /** 0 より大きく [max] までの実数 */
    private fun JsonObject.positiveOrNull(key: String, max: Float): Float? {
        val v = floatOrNull(key) ?: return null
        if (!(v > 0f && v <= max)) reject("${at(key)} の値 $v が範囲外です（0 より大きく $max まで）")
        return v
    }

    /** [最小, 最大] の組 */
    private fun JsonObject.range(key: String, range: ClosedFloatingPointRange<Float>, positive: Boolean = false): FloatRange? {
        val a = arrayOrNull(key) ?: return null
        val f = a.fixedFloats(2, range)
        if (positive && !(f[0] > 0f)) reject("${a.at(0)} の値 ${f[0]} が範囲外です（0 より大きく ${range.endInclusive} まで）")
        if (f[1] < f[0]) reject("${a.path} の最大 ${f[1]} が最小 ${f[0]} より小さいです")
        return FloatRange(f[0], f[1])
    }

    private const val MAX_TIME = 100_000f
    private const val MAX_SPEED = 100_000f
    private const val MAX_LENGTH = 100_000f
    private const val MAX_GRAVITY = 1_000f
    private const val MAX_SIMULATION_SPEED = 100f
    private const val MAX_RATE = 100_000f
    private const val MAX_TINT = 16f

    /** Unity のバーストの数は 16 ビットの整数 */
    private const val MAX_BURST_COUNT = 32767
    private const val MAX_BURST_CYCLES = 100_000

    private val SPACES = mapOf("local" to ParticleSpace.LOCAL, "world" to ParticleSpace.WORLD)
    private val SCALINGS = mapOf("hierarchy" to ParticleScaling.HIERARCHY, "local" to ParticleScaling.LOCAL, "shape" to ParticleScaling.SHAPE)
    private val SHAPES = mapOf(
        "cone" to ParticleShapeType.CONE, "coneVolume" to ParticleShapeType.CONE_VOLUME, "sphere" to ParticleShapeType.SPHERE, "hemisphere" to ParticleShapeType.HEMISPHERE,
        "box" to ParticleShapeType.BOX, "boxShell" to ParticleShapeType.BOX_SHELL, "circle" to ParticleShapeType.CIRCLE,
    )
    private val GRADIENT_MODES = mapOf("blend" to ParticleGradientMode.BLEND, "fixed" to ParticleGradientMode.FIXED)
    private val BLENDS = mapOf("alpha" to ParticleBlend.ALPHA, "additive" to ParticleBlend.ADDITIVE)
    private val WRAPS = mapOf("repeat" to false, "clamp" to true)
}
