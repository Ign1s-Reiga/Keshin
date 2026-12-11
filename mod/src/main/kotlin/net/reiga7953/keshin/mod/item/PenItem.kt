package net.reiga7953.keshin.mod.item

import net.minecraft.world.item.Item

/**
 * 空中に線を描くペン。
 *
 * 描く処理はフェーズ 5（設計書「追加アイテムとレシピ」）で入れる。
 * 予定: 使用キーを押している間、クライアントが視線の先 1.5 m に点を打ち、
 * 一定間隔でまとめてサーバーへ送る（PenStrokeC2S）。サーバーは周囲へ配る。
 */
class PenItem(properties: Item.Properties) : Item(properties)
