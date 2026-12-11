package net.reiga7953.keshin.menu

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** VRChat の表情メニューと同じつまみの動き。値は [set] でパラメーターへ書く */
object Puppets {

    /** 円形: 真上から時計回りの角度で 0..1。中心付近では動かさない */
    fun radial(get: () -> Float, set: (Float) -> Unit) = object : RadialMenu.Puppet {
        override fun update(x: Double, y: Double) {
            if (hypot(x, y) < 0.25) return
            var a = atan2(x, y) // 真上 0、右 +π/2
            if (a < 0) a += 2 * PI
            set((a / (2 * PI)).toFloat().coerceIn(0f, 1f))
        }

        override fun label() = "${(get() * 100).roundToInt()}%"
    }

    /** 2 軸: 左右と上下をそれぞれ -1..1 */
    fun twoAxis(setX: (Float) -> Unit, setY: (Float) -> Unit) = object : RadialMenu.Puppet {
        var lx = 0f
        var ly = 0f
        override fun update(x: Double, y: Double) {
            lx = x.toFloat().coerceIn(-1f, 1f); ly = y.toFloat().coerceIn(-1f, 1f)
            setX(lx); setY(ly)
        }

        override fun label() = "%+.2f, %+.2f".format(lx, ly)
    }

    /** 4 軸: 上・右・下・左の倒し具合をそれぞれ 0..1 */
    fun fourAxis(up: (Float) -> Unit, right: (Float) -> Unit, down: (Float) -> Unit, left: (Float) -> Unit) = object : RadialMenu.Puppet {
        var text = ""
        override fun update(x: Double, y: Double) {
            val u = max(0.0, y).toFloat(); val r = max(0.0, x).toFloat()
            val d = max(0.0, -y).toFloat(); val l = max(0.0, -x).toFloat()
            up(u); right(r); down(d); left(l)
            text = "↑${(u * 100).roundToInt()} →${(r * 100).roundToInt()} ↓${(d * 100).roundToInt()} ←${(l * 100).roundToInt()}"
        }

        override fun label() = text
    }
}
