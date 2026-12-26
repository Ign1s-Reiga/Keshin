package net.reiga7953.keshin.mod.client.render

import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.resources.model.cuboid.ItemTransform
import net.minecraft.world.item.ItemDisplayContext
import net.reiga7953.keshin.mod.mixin.ItemLayerRenderStateAccessor
import net.reiga7953.keshin.mod.mixin.ItemStackRenderStateAccessor
import kotlin.math.abs

/**
 * item/handheld と同じ置き方の持ち物（つるはし・剣・斧・シャベル・クワ・棒など）の見分け（設計書「一人称の腕」「持ち物と体の回し方」）。
 * 握る点と柄の向きを、この置き方の絵（柄の端が左下で頭が右上）で決めているので、置き方が違う持ち物は柄を握らせない
 */
object HandheldItem {
    /**
     * [state]（表示の場面 [context] で求めた持ち物の描画状態）の 1 枚目のモデルが、絵から作った形（item/generated）で、置き方が item/handheld と同じなら、その置き方。違えば null。
     * item/handheld の置き方は、firstperson_righthand が回転 [0, −90, 25]・移動 [1.13, 3.2, 1.13]・大きさ 0.68、firstperson_lefthand が回転 [0, 90, −25]、
     * thirdperson_righthand が回転 [0, −90, 55]・移動 [0, 4, 0.5]・大きさ 0.85、thirdperson_lefthand が回転 [0, 90, −55]（移動は 1/16 ブロック単位で、左手も右手と同じ）
     */
    fun transform(state: ItemStackRenderState, context: ItemDisplayContext): ItemTransform? {
        val s = state as ItemStackRenderStateAccessor
        if (s.`keshin$activeLayerCount`() < 1) return null
        val layer = s.`keshin$layers`()[0]
        val access = layer as ItemLayerRenderStateAccessor
        if (access.`keshin$specialRenderer`() != null || layer.prepareQuadList().isEmpty()) return null
        val t = access.`keshin$itemTransform`()
        val ok = when (context) {
            ItemDisplayContext.FIRST_PERSON_RIGHT_HAND -> matches(t, -90f, 25f, 1.13f, 3.2f, 1.13f, 0.68f)
            ItemDisplayContext.FIRST_PERSON_LEFT_HAND -> matches(t, 90f, -25f, 1.13f, 3.2f, 1.13f, 0.68f)
            ItemDisplayContext.THIRD_PERSON_RIGHT_HAND -> matches(t, -90f, 55f, 0f, 4f, 0.5f, 0.85f)
            ItemDisplayContext.THIRD_PERSON_LEFT_HAND -> matches(t, 90f, -55f, 0f, 4f, 0.5f, 0.85f)
            else -> false
        }
        return t.takeIf { ok }
    }

    /** 回転が [0, [ry], [rz]]、移動が [[tx], [ty], [tz]]/16、大きさが [scale]（3 軸とも）で、右回しの回転が無いか */
    private fun matches(t: ItemTransform, ry: Float, rz: Float, tx: Float, ty: Float, tz: Float, scale: Float): Boolean {
        fun near(a: Float, b: Float) = abs(a - b) < 1e-3f
        val r = t.rotation()
        val m = t.translation()
        val k = t.scale()
        val rr = t.rightRotation()
        return near(r.x(), 0f) && near(r.y(), ry) && near(r.z(), rz) && near(m.x(), tx / 16f) && near(m.y(), ty / 16f) && near(m.z(), tz / 16f) &&
            near(k.x(), scale) && near(k.y(), scale) && near(k.z(), scale) && near(rr.x(), 0f) && near(rr.y(), 0f) && near(rr.z(), 0f)
    }
}
