package net.reiga7953.keshin.mod.client.render

import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.camel.Camel
import net.minecraft.world.entity.animal.equine.Donkey
import net.minecraft.world.entity.animal.equine.Horse
import net.minecraft.world.entity.animal.equine.Llama
import net.minecraft.world.entity.animal.equine.Mule
import net.minecraft.world.entity.animal.equine.SkeletonHorse
import net.minecraft.world.entity.animal.equine.ZombieHorse
import net.minecraft.world.entity.animal.happyghast.HappyGhast
import net.minecraft.world.entity.animal.nautilus.AbstractNautilus
import net.minecraft.world.entity.animal.pig.Pig
import net.minecraft.world.entity.monster.Strider

/**
 * またがって乗る動物の、乗る位置での胴の半分の幅（ブロック）。アバターの脚の開きをこれに合わせる（core の MotionInput.rideWidth）。
 * バニラの動物は、モデルの胴の箱の半分の幅（1/16 ブロック）に、LayerDefinitions でモデルに掛ける倍率と、動物の大きさ（scale 属性）を掛けたもの。
 * Mod が足した動物は当たり判定の幅の 1/4（バニラの馬で胴の幅とほぼ同じ）を、0.25〜0.55 に収めて使う
 */
object MountWidth {
    /** またがれるなら胴の半分の幅、背中が広すぎてまたがれない（座る）なら null */
    fun of(mount: LivingEntity): Float? {
        val base = when (mount) {
            // AbstractEquineModel の胴は ±5、0.05 ふくらむ。馬だけ 1.1 倍、ロバは 0.87 倍、ラバは 0.92 倍
            is Horse -> 5.05f / 16f * 1.1f
            is SkeletonHorse, is ZombieHorse -> 5.05f / 16f
            is Donkey -> 5.05f / 16f * 0.87f
            is Mule -> 5.05f / 16f * 0.92f
            // LlamaModel の胴は ±6（行商人のラマも同じ）
            is Llama -> 6f / 16f
            // AdultCamelModel の胴は ±7.5（ラクダハスクも同じ）
            is Camel -> 7.5f / 16f
            // QuadrupedModel の胴は ±5
            is Pig -> 5f / 16f
            // AdultStriderModel の胴は ±8
            is Strider -> 8f / 16f
            // NautilusModel の殻は ±7（ゾンビオウムガイも同じ）
            is AbstractNautilus -> 7f / 16f
            // 背中は 4 ブロック四方のハーネスなので、またがらずに座る
            is HappyGhast -> return null
            else -> (mount.bbWidth * 0.25f).coerceIn(0.25f, 0.55f)
        }
        return base * mount.scale
    }
}
