package net.reiga7953.keshin.avatar

import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.ParticleSpace
import net.reiga7953.keshin.particle.ParticleEmitter
import net.reiga7953.keshin.particle.ParticleSimulator
import net.reiga7953.keshin.particle.ParticleVisitor
import net.reiga7953.keshin.skin.Skinner
import net.reiga7953.keshin.spring.Placement
import kotlin.math.abs
import kotlin.random.Random

/**
 * アバターのパーティクル（particles.json）を再生する。Unity の Play On Awake と同じく、出すノードとその祖先が表示されたときに始めから再生し、
 * 隠れると粒をすべて消して止める（Unity のプレイモードで確かめた）。粒を出すか（Emission モジュール）と描くか（ParticleSystemRenderer）はギミックが切り替え、
 * どちらを切っても出ている粒は動き続ける。
 *
 * 粒は W の中で動かす。W は世界の座標から [anchorX]・[anchorY]・[anchorZ] を引き、アバターの置き方の倍率 [scale] で割ったもの
 * （アバターを大きく描けば、粒の大きさ・速さ・重力も同じだけ大きくなる）。世界の座標は 基準 + [scale] × W
 */
class ParticlePlayback(private val avatar: Avatar, seed: Long = System.nanoTime()) {
    private val systems = avatar.particles.systems
    val simulators: List<ParticleSimulator> = List(systems.size) { i -> ParticleSimulator(systems[i], Random(seed + i)) }
    private val emitters = Array(systems.size) { ParticleEmitter() }
    private val shown = BooleanArray(systems.size)
    private val drawn = BooleanArray(systems.size)

    /** 姿勢を作らずに始めた（[updateActivity]）ものは、次の [update] で物体の前の位置を今の位置にする */
    private val restartedUnposed = BooleanArray(systems.size)

    val size: Int get() = systems.size

    /** アバター全体で同時に出しておく粒の数の上限（Mod の設定）。超える分の粒は出さない */
    var maxParticles: Int = Int.MAX_VALUE

    var anchorX = 0.0
        private set
    var anchorY = 0.0
        private set
    var anchorZ = 0.0
        private set
    private var anchored = false

    /** W から世界への倍率（いちばん新しい [update] の置き方の倍率） */
    var scale = 1f
        private set

    /** 出ている粒の数の合計 */
    val count: Int get() = simulators.sumOf { it.count }

    /** 姿勢を作らずに、表示が切り替わったかだけを見る（描いていないアバター）。粒は進めない（Unity が見えないパーティクルを止めるのと同じ） */
    fun updateActivity(gimmicks: GimmickRuntime) {
        for (i in systems.indices) {
            val now = gimmicks.nodeShown(systems[i].node)
            if (now && !shown[i]) {
                simulators[i].restart()
                restartedUnposed[i] = true
            } else if (!now && shown[i]) {
                simulators[i].stop()
            }
            shown[i] = now
            drawn[i] = gimmicks.particleRenderer(i)
        }
    }

    /** [skinner] はこのフレームの姿勢を作り終えたもの、[placement] はアバターの世界での置き方 */
    fun update(gimmicks: GimmickRuntime, skinner: Skinner, placement: Placement, dt: Float) {
        if (systems.isEmpty()) return
        scale = placement.scale
        val s = if (placement.scale > 0f) placement.scale.toDouble() else 1.0
        if (!anchored) {
            anchorX = placement.x; anchorY = placement.y; anchorZ = placement.z
            anchored = true
        } else if (abs(placement.x - anchorX) > REANCHOR || abs(placement.y - anchorY) > REANCHOR || abs(placement.z - anchorZ) > REANCHOR) {
            // 遠くへ動いたら、粒の座標が大きくなって精度が落ちないよう基準を移す
            val dx = ((anchorX - placement.x) / s).toFloat()
            val dy = ((anchorY - placement.y) / s).toFloat()
            val dz = ((anchorZ - placement.z) / s).toFloat()
            for (i in systems.indices) {
                if (systems[i].space == ParticleSpace.WORLD) simulators[i].shift(dx, dy, dz)
                emitters[i].shift(dx, dy, dz)
            }
            anchorX = placement.x; anchorY = placement.y; anchorZ = placement.z
        }
        val ox = ((placement.x - anchorX) / s).toFloat()
        val oy = ((placement.y - anchorY) / s).toFloat()
        val oz = ((placement.z - anchorZ) / s).toFloat()
        var budget = maxParticles - count
        for (i in systems.indices) {
            val def = systems[i]
            val sim = simulators[i]
            val e = emitters[i]
            // 物体の置き方（モデルの空間 → W）
            val g = skinner.globals[def.node]
            val t = g.translation()
            val p = placement.rotation.rotate(t)
            e.forgetPrevious()
            e.x = ox + p.x
            e.y = oy + p.y
            e.z = oz + p.z
            e.rotation = placement.rotation * g.rotation()
            val lossy = g.scale()
            e.lossyX = lossy.x; e.lossyY = lossy.y; e.lossyZ = lossy.z
            val local = skinner.pose[def.node].s
            e.localX = local.x; e.localY = local.y; e.localZ = local.z
            val now = gimmicks.nodeShown(def.node)
            if (now && !shown[i]) {
                sim.restart()
                e.forgetPrevious()
            } else if (!now && shown[i]) {
                sim.stop()
            }
            if (restartedUnposed[i]) {
                e.forgetPrevious()
                restartedUnposed[i] = false
            }
            shown[i] = now
            drawn[i] = gimmicks.particleRenderer(i)
            val before = sim.count
            sim.maxAlive = minOf(def.maxParticles, before + budget.coerceAtLeast(0))
            sim.step(dt, e, gimmicks.particleEmission(i))
            budget -= sim.count - before
        }
    }

    /** パーティクル [i] を描くか（表示されていて、描画が有効で、粒がある） */
    fun visible(i: Int): Boolean = shown[i] && drawn[i] && simulators[i].count > 0

    /** パーティクル [i] の粒を W の位置で渡す */
    fun forEach(i: Int, visit: ParticleVisitor) = simulators[i].forEach(emitters[i], visit)

    private companion object {
        /** 基準からこれ以上（ブロック）離れたら基準を移す */
        const val REANCHOR = 512.0
    }
}
