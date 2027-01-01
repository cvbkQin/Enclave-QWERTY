package cn.enclavekb.enclave.ime.keyboard

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max

/**
 * 长按（或左右划）空格移光标（触控板）：把手指的横向移动换成光标一个字一个字的移动。
 * 照 iOS Keyboard/TrackpadCursor.swift（bug #61，PR #263）。原来的做法有三处会卡：
 * - 速度只用相邻两次触摸算，触摸来得稍不均匀就忽大忽小，每个字要划的距离跟着在 4 到 10 dp 之间跳；
 * - 上次挪完以后划过的距离按「这一下」的速度折算：一加速或换方向往回一甩，之前慢慢划的那段也按快的算，一下跳两个字；
 *   慢一下又把快划攒下的作废，停住不动；
 * - 要划满一整格才挪，往回划要先把这一格里剩下的走完再走一整格（最多 20 dp），换方向时像卡住了。
 * 现在：速度取最近几十毫秒的平滑值；已经划过的距离按当时的速度折成「格」攒着，之后速度变了不回头重算；
 * 划过下一格的八成就挪，往回也是过了八成就退（刚挪完往回划六成就退回来），中间留一段防抖，手指停住时微微抖不会来回跳。
 * 坐标是 dp，时间是秒。
 */
class TrackpadCursor(x: Float, time: Double) {
    private var lastX = x
    /** 上次算速度时的位置和时间（两次触摸时间一样时不算速度，距离留到下次一起算）。 */
    private var speedX = x
    private var lastTime = time
    /** 平滑后的速度（dp/s，带方向；换方向时自然变小，回头那几下按慢的算，好对准）。 */
    var velocity = 0f
        private set
    /** 手指从进入触控板起走过的距离折成的格数（带正负），和已经挪了的字数。 */
    var position = 0f
        private set
    var moved = 0
        private set

    /** 手指移到 x：返回这一下要挪几个字（正数往后，负数往前，0 不动）。 */
    fun move(x: Float, time: Double): Int {
        val dx = x - lastX
        lastX = x
        if (time > lastTime) {
            val dt = time - lastTime
            val weight = (1 - exp(-dt / SMOOTHING)).toFloat()
            velocity += weight * ((x - speedX) / dt.toFloat() - velocity)
            speedX = x
            lastTime = time
        }
        position += dx / stepWidth(abs(velocity))
        val reach = 0.5f + HYSTERESIS
        val ahead = position - moved
        val steps = when {
            ahead > reach -> floor(ahead - reach).toInt() + 1
            ahead < -reach -> -(floor(-ahead - reach).toInt() + 1)
            else -> 0
        }
        moved += steps
        return steps
    }

    companion object {
        /** 慢慢划每挪一个字要划的距离（好对准）；划得快时最短的距离（长距离不用来回搓）。 */
        const val SLOW_STEP = 10f
        const val FAST_STEP = 4f
        /** 手指每快 120 dp/s，每个字少划 1 dp（720 dp/s 以上都是 4 dp）。 */
        const val SPEED_PER_POINT = 120f
        /** 速度平滑的时间常数：大约看最近 50 毫秒。 */
        const val SMOOTHING = 0.05
        /** 过了两个字中间那条线还要再划多少格才挪：防抖。 */
        const val HYSTERESIS = 0.3f

        /** 这个速度下每挪一个字要划多远。 */
        fun stepWidth(speed: Float): Float = max(SLOW_STEP - speed / SPEED_PER_POINT, FAST_STEP)
    }
}
