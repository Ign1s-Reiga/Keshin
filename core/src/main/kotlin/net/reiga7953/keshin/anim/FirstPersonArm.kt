package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.skin.Skinner
import net.reiga7953.keshin.skin.VertexSink

/**
 * 一人称で描くアバターの腕（設計書「一人称の腕」）。
 *
 * 上腕の骨とその下のノード（指・袖の揺れもの・手に付けた小物も含む）への重みの合計が [ARM_WEIGHT] 以上の頂点だけでできた三角形を、
 * T ポーズでまっすぐにした腕から取り出す。スキンの無いメッシュは、付いているノードが上腕の下にあれば使う。
 * 手首と指は、待機のモーションの最初の姿勢にする。肩から手首への向きが真下になるように回し、Minecraft のモデルの部品の座標
 * （1 単位がアバターの 1 m、Y が下、正面が −Z、アバターの左が +X）に直す。肩が原点。大きさと置き場所は描く側で決める。
 * 形はシェイプキーの初期値で一度だけ作る（ギミックで変わるシェイプキーは反映しない）。
 */
class FirstPersonArm private constructor(val parts: List<Part>) {
    /** プリミティブ 1 つ分の三角形。頂点は 3 つで 1 枚（位置と法線は 1 頂点に 3 個、UV は 2 個） */
    class Part(val mesh: Int, val primitive: Int, val positions: FloatArray, val normals: FloatArray, val uvs: FloatArray) {
        val vertexCount: Int get() = positions.size / 3
    }

    fun emit(part: Part, sink: VertexSink) {
        val p = part.positions
        val n = part.normals
        val t = part.uvs
        for (v in 0 until part.vertexCount) sink.vertex(p[v * 3], p[v * 3 + 1], p[v * 3 + 2], t[v * 2], t[v * 2 + 1], n[v * 3], n[v * 3 + 1], n[v * 3 + 2])
    }

    companion object {
        /** 腕の頂点とみなす、上腕とその下のノードへの重みの合計 */
        const val ARM_WEIGHT = 0.5f

        /** 手首と指を、アバター自身の待機のモーション（無ければ同梱のもの）の最初の姿勢にして作る。上腕か手の骨が無ければ null */
        fun build(avatar: Avatar, right: Boolean): FirstPersonArm? {
            val skinner = Skinner(avatar)
            val rig = HumanoidRig(avatar, skinner)
            return build(avatar, skinner, rig, right, MotionLibrary.builtIn.withAvatar(avatar.motions, rig)[MotionSlot.IDLE])
        }

        /** [idle] の時刻 0 の姿勢で手首と指を曲げて作る。[skinner] の姿勢は書き換える */
        fun build(avatar: Avatar, skinner: Skinner, rig: HumanoidRig, right: Boolean, idle: MotionTrack?): FirstPersonArm? {
            val upperNode = avatar.humanoid[if (right) HumanBone.RIGHT_UPPER_ARM else HumanBone.LEFT_UPPER_ARM]
            val hand = if (right) HumanBone.RIGHT_HAND else HumanBone.LEFT_HAND
            val handNode = avatar.humanoid[hand]
            if (upperNode < 0 || handNode < 0) return null

            // 上腕とその下のノード
            val inArm = BooleanArray(avatar.nodes.size)
            val stack = ArrayDeque<Int>()
            stack.add(upperNode)
            while (stack.isNotEmpty()) {
                val i = stack.removeLast()
                inArm[i] = true
                for (c in avatar.nodes[i].children) stack.add(c)
            }

            // T ポーズで腕をまっすぐにし、手首と指だけ待機の姿勢にする（親が先に並ぶ）
            val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
            for (b in HumanBone.entries) {
                val local = if (idle != null && isUnder(b, hand)) idle.rotation(b, 0f) ?: Quat.IDENTITY else Quat.IDENTITY
                val parent = HumanBone.PARENT[b]
                world[b.ordinal] = (if (parent == null) local else world[parent.ordinal] * local).normalized()
            }
            skinner.resetToRest()
            rig.poseNormalized(world)
            skinner.update()

            val shoulder = skinner.globals[upperNode].translation()
            val wrist = skinner.globals[handNode].translation()
            val toDown = Quat.fromTo((wrist - shoulder).normalized(), Vec3(0f, -1f, 0f))

            val morphs = FloatArray(avatar.morphCount).also { out -> for (m in avatar.meshes) m.morphWeights.copyInto(out, m.firstMorph) }
            val parts = ArrayList<Part>()
            for ((mi, mesh) in avatar.meshes.withIndex()) {
                val skin = if (mesh.skin >= 0) avatar.skins[mesh.skin] else null
                for ((k, prim) in mesh.primitives.withIndex()) {
                    val n = prim.vertexCount
                    val joints = prim.joints
                    val weights = prim.weights
                    val arm = BooleanArray(n)
                    if (skin == null || joints == null || weights == null) {
                        if (!inArm[mesh.node]) continue
                        arm.fill(true)
                    } else {
                        for (v in 0 until n) {
                            var sum = 0f
                            for (q in 0 until 4) {
                                val w = weights[v * 4 + q]
                                if (w != 0f && inArm[skin.joints[joints[v * 4 + q]]]) sum += w
                            }
                            arm[v] = sum >= ARM_WEIGHT
                        }
                    }
                    val idx = prim.indices
                    val tris = (0 until idx.size / 3).filter { t -> arm[idx[t * 3]] && arm[idx[t * 3 + 1]] && arm[idx[t * 3 + 2]] }
                    if (tris.isEmpty()) continue

                    val pos = FloatArray(n * 3)
                    val nrm = FloatArray(n * 3)
                    skinner.skin(mesh, prim, pos, nrm, morphs)
                    val outPos = FloatArray(tris.size * 9)
                    val outNrm = FloatArray(tris.size * 9)
                    val outUv = FloatArray(tris.size * 6)
                    var o = 0
                    for (t in tris) {
                        for (c in 0 until 3) {
                            val v = idx[t * 3 + c]
                            // 肩を原点にして腕を真下へ回し、モデルの部品の座標（Y と Z を反転）にする
                            val d = toDown.rotate(Vec3(pos[v * 3] - shoulder.x, pos[v * 3 + 1] - shoulder.y, pos[v * 3 + 2] - shoulder.z))
                            val r = toDown.rotate(Vec3(nrm[v * 3], nrm[v * 3 + 1], nrm[v * 3 + 2]))
                            outPos[o * 3] = d.x; outPos[o * 3 + 1] = -d.y; outPos[o * 3 + 2] = -d.z
                            outNrm[o * 3] = r.x; outNrm[o * 3 + 1] = -r.y; outNrm[o * 3 + 2] = -r.z
                            outUv[o * 2] = prim.uv0[v * 2]; outUv[o * 2 + 1] = prim.uv0[v * 2 + 1]
                            o++
                        }
                    }
                    parts += Part(mi, mesh.firstPrimitive + k, outPos, outNrm, outUv)
                }
            }
            return FirstPersonArm(parts)
        }

        /** [bone] が [root] か、決まった親子関係で [root] の下にあるか */
        private fun isUnder(bone: HumanBone, root: HumanBone): Boolean {
            var b: HumanBone? = bone
            while (b != null) {
                if (b == root) return true
                b = HumanBone.PARENT[b]
            }
            return false
        }
    }
}
