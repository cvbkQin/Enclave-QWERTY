package cn.enclavekb.enclave.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/*
 * App 里的转场（12-13 用户提「各种跳转完全没有转场动画」，T128）。照安卓自己的样子（Material 动效规范，系统「设置」App 也是这样）：
 * - 进下一页：左右「共享轴」：新页从右边 30dp 滑进来、淡入，旧页往左 30dp、淡出，300ms。
 * - 返回（返回键、左上角箭头）：反过来，当前页往右 30dp 淡出，下面那页从左边滑回来、淡入。
 * - 返回手势（安卓 14 起的预测性返回）：跟着手指走，当前页往右、缩到 90%、慢慢淡出，下面那页垫在底下从左边滑回来；
 *   松手接着放完，手指退回去就放回去，和系统在两个 App 之间返回的样子一样（02 12-13 定：返回反向、支持预测性返回）。
 * - 换底部标签：「淡出淡入」：旧的 90ms 淡出，新的从 92% 放大、淡入 210ms，页签栏不动。
 * - 整屏盖上来的编辑页、导入预览、导出和恢复备份、双拼「练一组」（iOS 的 sheet、fullScreenCover）：
 *   从下面升上来、淡入，下面那页不动；关掉时降下去、淡出。
 */
internal object Motion {
    private const val AXIS = 300
    private const val FADE_OUT = 90
    private const val FADE_IN = 210

    /** Material 的强调减速、强调加速曲线（盖上来的页用）。 */
    private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** 进下一页。[slide]：滑动的距离（30dp 换成的像素）。 */
    fun forward(slide: Int): ContentTransform = transform(
        slideInHorizontally(tween(AXIS, easing = FastOutSlowInEasing)) { slide } +
            fadeIn(tween(FADE_IN, delayMillis = FADE_OUT, easing = LinearOutSlowInEasing)),
        slideOutHorizontally(tween(AXIS, easing = FastOutSlowInEasing)) { -slide } +
            fadeOut(tween(FADE_OUT, easing = FastOutLinearInEasing)),
    )

    /** 返回：进下一页反过来。 */
    fun backward(slide: Int): ContentTransform = transform(
        slideInHorizontally(tween(AXIS, easing = FastOutSlowInEasing)) { -slide } +
            fadeIn(tween(FADE_IN, delayMillis = FADE_OUT, easing = LinearOutSlowInEasing)),
        slideOutHorizontally(tween(AXIS, easing = FastOutSlowInEasing)) { slide } +
            fadeOut(tween(FADE_OUT, easing = FastOutLinearInEasing)),
    )

    /** 返回手势：下面那页垫在底下，当前页在上面往右、缩小、淡出（淡出放在后面，手指刚动时还看得清）。 */
    fun gestureBack(slide: Int): ContentTransform = transform(
        slideInHorizontally(tween(AXIS, easing = FastOutSlowInEasing)) { -slide } +
            fadeIn(tween(AXIS, easing = LinearOutSlowInEasing), initialAlpha = 0.4f),
        slideOutHorizontally(tween(AXIS, easing = FastOutSlowInEasing)) { slide * 2 } +
            scaleOut(tween(AXIS, easing = FastOutSlowInEasing), targetScale = 0.9f) +
            fadeOut(tween(AXIS, easing = FastOutLinearInEasing)),
        zIndex = -1f,
    )

    /** 换底部标签。 */
    fun fadeThrough(): ContentTransform = transform(
        fadeIn(tween(FADE_IN, delayMillis = FADE_OUT, easing = LinearOutSlowInEasing)) +
            scaleIn(tween(FADE_IN, delayMillis = FADE_OUT, easing = LinearOutSlowInEasing), initialScale = 0.92f),
        fadeOut(tween(FADE_OUT, easing = FastOutLinearInEasing)),
    )

    /**
     * 盖上来：升起六分之一屏高、淡入；下面那页一直留着，等升完再拿掉。
     * 「留着」用一个看不出来的淡出（到 0.999）撑满 350ms：Compose 的 KeepUntilTransitionsFinished 不对外。
     */
    fun sheetUp(): ContentTransform = transform(
        slideInVertically(tween(SHEET_IN, easing = EmphasizedDecelerate)) { it / 6 } +
            fadeIn(tween(200, easing = LinearOutSlowInEasing)),
        fadeOut(tween(SHEET_IN), targetAlpha = 0.999f),
    )

    /** 关掉盖上来的页：下面那页马上露出来，盖着的降下去、淡出。 */
    fun sheetDown(): ContentTransform = transform(
        EnterTransition.None,
        slideOutVertically(tween(250, easing = EmphasizedAccelerate)) { it / 6 } +
            fadeOut(tween(200, easing = FastOutLinearInEasing)),
        zIndex = -1f,
    )

    private const val SHEET_IN = 350

    /** 不带大小动画（页面都是满屏，换页时不用量大小）。 */
    private fun transform(enter: EnterTransition, exit: ExitTransition, zIndex: Float = 0f) =
        ContentTransform(enter, exit, zIndex, sizeTransform = null)
}

/** 30dp 换成像素：左右滑动的距离。 */
@Composable
internal fun rememberSlide(): Int = with(LocalDensity.current) { 30.dp.roundToPx() }

/**
 * 页面里整屏盖上来的一页（编辑页、导入预览、导出和恢复备份）：[sheet] 不是 null 时从下面升上来盖住 [base]，变回 null 时降下去。
 * 下面那页的滚动位置、搜索框里的字（rememberSaveable 的）都留着，关掉后还在原来的地方。
 * 盖着的页自己处理返回键（BackHandler），关掉要把 [sheet] 改回 null。
 */
@Composable
fun <T : Any> SheetHost(sheet: T?, base: @Composable () -> Unit, content: @Composable (T) -> Unit) {
    val holder = rememberSaveableStateHolder()
    AnimatedContent(
        targetState = sheet,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = { sheetTransform() },
        contentKey = { it != null },
        label = "sheet",
    ) { shown ->
        if (shown == null) holder.SaveableStateProvider("base", base) else content(shown)
    }
}

private fun <T> AnimatedContentTransitionScope<T?>.sheetTransform(): ContentTransform =
    (if (targetState != null) Motion.sheetUp() else Motion.sheetDown())

/** 同一页里换成下一屏（恢复备份做完换成「已恢复」那一屏）：和进下一页一样左右滑。 */
@Composable
fun <T : Any> NextHost(next: T?, base: @Composable () -> Unit, content: @Composable (T) -> Unit) {
    val slide = rememberSlide()
    AnimatedContent(
        targetState = next,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = { (if (targetState != null) Motion.forward(slide) else Motion.backward(slide)) },
        contentKey = { it != null },
        label = "next",
    ) { shown ->
        if (shown == null) base() else content(shown)
    }
}
