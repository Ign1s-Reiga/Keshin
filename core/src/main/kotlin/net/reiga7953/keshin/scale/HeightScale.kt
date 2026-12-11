package net.reiga7953.keshin.scale

/**
 * 身長と `minecraft:scale` 属性の換算。
 *
 * 属性の倍率は「バニラのプレイヤー 1.8 m に対して何倍か」。当たり判定と目の高さはバニラが合わせてくれる。
 * 属性モディファイアは ADD_MULTIPLIED_BASE（基礎値 1 に足す）を使うので、モディファイアの値は 倍率 − 1。
 */
object HeightScale {
    const val VANILLA_HEIGHT_M = 1.8f
    const val DEFAULT_MIN_M = 0.4f
    const val DEFAULT_MAX_M = 5.0f

    fun clampHeight(meters: Float, min: Float = DEFAULT_MIN_M, max: Float = DEFAULT_MAX_M): Float {
        val h = if (meters.isFinite()) meters else VANILLA_HEIGHT_M
        return h.coerceIn(min, max)
    }

    fun scaleFor(meters: Float, min: Float = DEFAULT_MIN_M, max: Float = DEFAULT_MAX_M): Float =
        clampHeight(meters, min, max) / VANILLA_HEIGHT_M

    fun modifierValue(meters: Float, min: Float = DEFAULT_MIN_M, max: Float = DEFAULT_MAX_M): Double =
        (scaleFor(meters, min, max) - 1f).toDouble()

    /**
     * アバターをどれだけ拡大縮小して描くか。
     * Minecraft は当たり判定の倍率ぶん描画も拡大するので、ここでは「アバター本来の身長 → 1.8 m」の比だけ返す。
     */
    fun avatarRenderScale(avatarBaseHeight: Float): Float =
        if (avatarBaseHeight > 0.01f) VANILLA_HEIGHT_M / avatarBaseHeight else 1f
}
