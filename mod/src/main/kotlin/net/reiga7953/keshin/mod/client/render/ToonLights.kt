package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.platform.Lighting
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.world.level.CardinalLighting
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.shading.ToonLight
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector3fc

/**
 * アバターの影に使う光の向き。バニラが生き物を描くときの 2 つの光（`Lighting`）と同じ向きを、そのとき使われている種類（[current]）から出す。
 * 種類は LightingMixin が `Lighting.setupFor` で覚える（ワールド・持ち物・インベントリの人形で光が違う）。ワールド（LEVEL）は、その世界の光の当て方（ふつう・ネザー）で変わる。
 * 頂点を流すときの姿勢（PoseStack.Pose）の法線の行列で、光をアバターのモデル空間へ戻す。バニラが法線を描く空間へ回して光と比べるのと同じ結果になる
 */
object ToonLights {
    /** いま使われている光の種類。描画スレッドだけで読み書きする */
    @JvmStatic
    var current: Lighting.Entry = Lighting.Entry.LEVEL

    private val LIGHT_0: Vector3fc = Vector3f(0.2f, 1f, -0.7f).normalize()
    private val LIGHT_1: Vector3fc = Vector3f(-0.2f, 1f, 0.7f).normalize()
    private val NETHER_LIGHT_1: Vector3fc = Vector3f(-0.2f, -1f, 0.7f).normalize()
    private val INVENTORY_LIGHT_0: Vector3fc = Vector3f(0.2f, -1f, 1f).normalize()
    private val INVENTORY_LIGHT_1: Vector3fc = Vector3f(-0.2f, -1f, 0f).normalize()
    private val FLAT = Matrix4f().rotationY((-Math.PI / 8).toFloat()).rotateX((Math.PI * 3.0 / 4.0).toFloat())
    private val ITEMS_3D = Matrix4f().scaling(1f, -1f, 1f).rotateYXZ(1.0821041f, 3.2375858f, 0f).rotateYXZ((-Math.PI / 8).toFloat(), (Math.PI * 3.0 / 4.0).toFloat(), 0f)
    private val FLAT_LIGHTS: Pair<Vector3fc, Vector3fc> = FLAT.transformDirection(LIGHT_0, Vector3f()) to FLAT.transformDirection(LIGHT_1, Vector3f())
    private val ITEMS_3D_LIGHTS: Pair<Vector3fc, Vector3fc> = ITEMS_3D.transformDirection(LIGHT_0, Vector3f()) to ITEMS_3D.transformDirection(LIGHT_1, Vector3f())

    /** いまの 2 つの光の向き（描く空間での向き。ワールドならワールドの向き） */
    private fun lights(): Pair<Vector3fc, Vector3fc> = when (current) {
        Lighting.Entry.ITEMS_FLAT -> FLAT_LIGHTS
        Lighting.Entry.ITEMS_3D -> ITEMS_3D_LIGHTS
        Lighting.Entry.ENTITY_IN_UI, Lighting.Entry.PLAYER_SKIN -> INVENTORY_LIGHT_0 to INVENTORY_LIGHT_1
        else -> if (Minecraft.getInstance().level?.dimensionType()?.cardinalLightType() == CardinalLighting.Type.NETHER) LIGHT_0 to NETHER_LIGHT_1 else LIGHT_0 to LIGHT_1
    }

    /** 姿勢 [pose] で流す頂点（モデル空間の法線）に当たる、いまの光 */
    fun inModel(pose: PoseStack.Pose): ToonLight {
        val (a, b) = lights()
        val n = pose.normal()
        val l0 = n.transformTranspose(a, Vector3f())
        val l1 = n.transformTranspose(b, Vector3f())
        return ToonLight(Vec3(l0.x, l0.y, l0.z), Vec3(l1.x, l1.y, l1.z))
    }
}
