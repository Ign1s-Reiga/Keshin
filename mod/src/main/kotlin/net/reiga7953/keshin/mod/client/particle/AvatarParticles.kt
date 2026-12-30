package net.reiga7953.keshin.mod.client.particle

import net.minecraft.client.Minecraft
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import net.reiga7953.keshin.mod.client.AvatarTextures
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import net.reiga7953.keshin.mod.client.KeshinClientConfig
import net.reiga7953.keshin.mod.client.render.AvatarRenderHook
import net.reiga7953.keshin.mod.client.render.ParticleRenderTypes
import net.reiga7953.keshin.model.ParticleBlend
import net.reiga7953.keshin.model.Sampler
import net.reiga7953.keshin.model.Wrap
import org.joml.Vector3f
import kotlin.math.roundToInt

/**
 * アバターのパーティクル（core の [net.reiga7953.keshin.avatar.ParticlePlayback]）を描く。粒はカメラの向きにそろえた板（Unity の Billboard）で、
 * 明るさはそのまま（Unity のパーティクルのシェーダーは光を受けない）。色は 粒の色 × マテリアルの色 × 画像。
 * このフレームに姿勢を作ったアバター（描いたアバター）だけを描くので、一人称では自分のパーティクルは出ない（鏡・前から見る視点・VRChat 風カメラには映る）。
 * 粒はアバターの姿勢を作るときに進めるので、描いていないあいだは止まる（Unity が見えないパーティクルを止めるのと同じ）
 */
object AvatarParticles {
    private const val FULL_BRIGHT = 0xF000F0

    private val CLAMP = Sampler(null, null, Wrap.CLAMP_TO_EDGE, Wrap.CLAMP_TO_EDGE)

    private val right = Vector3f()
    private val up = Vector3f()

    /** 世界の描画で、プレイヤーを出したあと（SubmitCustomGeometryEvent）。カメラはこの描画のもの（鏡の中ならそのカメラ） */
    fun submit(e: SubmitCustomGeometryEvent) {
        val max = KeshinClientConfig.maxAvatarParticles()
        if (max <= 0) return
        val camera = e.levelRenderState.cameraRenderState
        // 一人称では自分のパーティクルを描かない（鏡などに映すために姿勢を作っていても）。スタンプと同じ決め方
        val mc = Minecraft.getInstance()
        val me = mc.player?.uuid?.takeIf { !mc.gameRenderer.mainCamera().isDetached }
        right.set(1f, 0f, 0f).rotate(camera.orientation)
        up.set(0f, 1f, 0f).rotate(camera.orientation)
        for ((id, la) in ClientAvatarManager.loaded) {
            val playback = la.driver.particles
            playback.maxParticles = max
            if (playback.size == 0 || la.posedFrame != AvatarRenderHook.frame || id == me) continue
            val s = playback.scale
            // W の原点の、カメラから見た位置
            val ox = (playback.anchorX - camera.pos.x).toFloat()
            val oy = (playback.anchorY - camera.pos.y).toFloat()
            val oz = (playback.anchorZ - camera.pos.z).toFloat()
            val systems = la.avatar.particles.systems
            for (i in systems.indices) {
                if (!playback.visible(i)) continue
                val def = systems[i]
                val texture = (if (def.image < 0) AvatarTextures.white() else AvatarTextures.texture(la, def.image, if (def.clamp) CLAMP else Sampler.DEFAULT)) ?: continue
                val tint = def.tint
                e.submitNodeCollector.submitCustomGeometry(e.poseStack, ParticleRenderTypes.of(def.blend == ParticleBlend.ADDITIVE, texture)) { p, buffer ->
                    playback.forEach(i) { x, y, z, halfWidth, halfHeight, r, g, b, a ->
                        val cx = ox + x * s
                        val cy = oy + y * s
                        val cz = oz + z * s
                        val rx = right.x * halfWidth * s
                        val ry = right.y * halfWidth * s
                        val rz = right.z * halfWidth * s
                        val ux = up.x * halfHeight * s
                        val uy = up.y * halfHeight * s
                        val uz = up.z * halfHeight * s
                        // 色はシェーダーが 2 倍に戻す
                        val color = (half(a * tint.a) shl 24) or (half(r * tint.r) shl 16) or (half(g * tint.g) shl 8) or half(b * tint.b)
                        // 左下・右下・右上・左上（表がカメラを向く）。Unity の UV の下は画像の下
                        buffer.addVertex(p, cx - rx - ux, cy - ry - uy, cz - rz - uz).setUv(0f, 1f).setColor(color).setLight(FULL_BRIGHT)
                        buffer.addVertex(p, cx + rx - ux, cy + ry - uy, cz + rz - uz).setUv(1f, 1f).setColor(color).setLight(FULL_BRIGHT)
                        buffer.addVertex(p, cx + rx + ux, cy + ry + uy, cz + rz + uz).setUv(1f, 0f).setColor(color).setLight(FULL_BRIGHT)
                        buffer.addVertex(p, cx - rx + ux, cy - ry + uy, cz - rz + uz).setUv(0f, 0f).setColor(color).setLight(FULL_BRIGHT)
                    }
                }
            }
        }
    }

    /** 0～2 を、半分にして 0～255 にする */
    private fun half(v: Float): Int = (v * 127.5f).roundToInt().coerceIn(0, 255)
}
