package net.reiga7953.keshin.pen

import java.util.UUID

/**
 * サーバーが持つペンの線（設計書「追加アイテムとレシピ」）。線は描いた人と、その人が付けた番号で区別する。
 *
 * - 1 人の点の数は [maxPointsPerOwner] まで。超えるときは、その人の古い線（いま描いている線を除く）から消す
 * - 1 本の線の点は [PenRules.MAX_POINTS_PER_STROKE] まで、1 つのディメンションの点は [PenRules.MAX_POINTS_PER_DIMENSION] まで。超える分は足さない
 * - 線は最後に点を足してから決めた時間で消える（[expire]）
 */
class PenBoard(private val maxPointsPerOwner: () -> Int) {
    data class Key(val owner: UUID, val id: Int)

    class Entry(val dimension: String, val stroke: PenStroke, var updated: Long)

    /** 消えた線 */
    data class Removed(val dimension: String, val key: Key)

    /** [added] は足せた点の数（[from] 番から）、[removed] は代わりに消した線 */
    class Appended(val from: Int, val added: Int, val removed: List<Removed>)

    /** 線（始めた順） */
    private val entries = LinkedHashMap<Key, Entry>()
    private val ownerPoints = HashMap<UUID, Int>()
    private val dimensionPoints = HashMap<String, Int>()

    val size: Int get() = entries.size

    operator fun get(key: Key): Entry? = entries[key]

    fun pointsOf(owner: UUID): Int = ownerPoints[owner] ?: 0

    fun pointsIn(dimension: String): Int = dimensionPoints[dimension] ?: 0

    fun inDimension(dimension: String): List<PenStroke> = entries.values.filter { it.dimension == dimension }.map { it.stroke }

    /** 線を始める（点はまだ無い）。同じ番号の線があれば、それを消してから始める */
    fun start(owner: UUID, id: Int, dimension: String, color: Int, width: Float, x: Double, y: Double, z: Double, now: Long): List<Removed> {
        val key = Key(owner, id)
        val removed = remove(key)?.let { listOf(it) } ?: emptyList()
        entries[key] = Entry(dimension, PenStroke(owner, id, color, width, x, y, z), now)
        return removed
    }

    /** 線に点（[points] に x・y・z の順）を足す。足せない点（上限を超える分）は足さない */
    fun append(key: Key, points: DoubleArray, now: Long): Appended {
        val e = entries[key] ?: return Appended(0, 0, emptyList())
        val s = e.stroke
        val from = s.count
        var n = minOf(points.size / 3, PenRules.MAX_POINTS_PER_STROKE - s.count)
        n = minOf(n, PenRules.MAX_POINTS_PER_DIMENSION - pointsIn(e.dimension))
        val removed = ArrayList<Removed>()
        val cap = maxPointsPerOwner()
        // 持ち主の古い線から消して、足す分を空ける
        while (n > 0 && pointsOf(key.owner) + n > cap) {
            val oldest = entries.entries.firstOrNull { it.key.owner == key.owner && it.key != key } ?: break
            remove(oldest.key)?.let { removed += it }
        }
        n = minOf(n, cap - pointsOf(key.owner))
        if (n <= 0) return Appended(from, 0, removed)
        for (i in 0 until n) s.add(points[i * 3], points[i * 3 + 1], points[i * 3 + 2])
        ownerPoints.merge(key.owner, n, Int::plus)
        dimensionPoints.merge(e.dimension, n, Int::plus)
        e.updated = now
        return Appended(from, n, removed)
    }

    /**
     * 消しゴム。[dimension] の線のうち、[points]（x・y・z の順）のどれかから [radius] 以内を通るものを消す。
     * [onlyOwner] が null でなければ、その人の線だけを消す
     */
    fun erase(dimension: String, points: DoubleArray, radius: Double, onlyOwner: UUID?): List<Removed> {
        val hit = entries.values.filter { e ->
            e.dimension == dimension && (onlyOwner == null || e.stroke.owner == onlyOwner) && (0 until points.size / 3).any { i ->
                val px = points[i * 3]; val py = points[i * 3 + 1]; val pz = points[i * 3 + 2]
                e.stroke.boxDistance(px, py, pz) <= radius && e.stroke.distanceTo(px, py, pz) <= radius
            }
        }
        return hit.mapNotNull { remove(Key(it.stroke.owner, it.stroke.id)) }
    }

    /** その人の線をすべて消す */
    fun removeOwner(owner: UUID): List<Removed> = entries.keys.filter { it.owner == owner }.mapNotNull { remove(it) }

    /** 最後に点を足してから [lifetimeMs] たった線を消す。0 以下なら消さない */
    fun expire(now: Long, lifetimeMs: Long): List<Removed> {
        if (lifetimeMs <= 0) return emptyList()
        return entries.entries.filter { now - it.value.updated >= lifetimeMs }.map { it.key }.mapNotNull { remove(it) }
    }

    fun remove(key: Key): Removed? {
        val e = entries.remove(key) ?: return null
        val n = e.stroke.count
        if (n > 0) {
            ownerPoints.merge(key.owner, -n, Int::plus)
            if (ownerPoints[key.owner] == 0) ownerPoints.remove(key.owner)
            dimensionPoints.merge(e.dimension, -n, Int::plus)
            if (dimensionPoints[e.dimension] == 0) dimensionPoints.remove(e.dimension)
        }
        return Removed(e.dimension, key)
    }

    fun clear() {
        entries.clear()
        ownerPoints.clear()
        dimensionPoints.clear()
    }
}
