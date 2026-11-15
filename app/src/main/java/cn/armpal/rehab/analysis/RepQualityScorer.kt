package cn.armpal.rehab.analysis

import kotlin.math.cos
import kotlin.math.sin

/**
 * 单次重复的动作质量评分(纯 Kotlin,可 JVM 单测)。
 *
 * 口径:模板点(绝对米制幅度)与实测腕点轨迹(世界坐标)都归一到"单位最大幅度"空间,
 * 比较形状而非绝对尺度;DTW 距离映射为 0..1(1 = 形状完全一致)。
 * 只用于报告页展示,不用于实时打断(开发文档 §4.4)。
 */
object RepQualityScorer {

    /**
     * 一次抬臂的理想弧,和演示腕点公式一致:方向 (sin e, -cos e),0° 向下。
     *
     * 采样从离开 IDLE(约 0.45×目标角)才开始,所以模板也从这里起到目标角,
     * 避免和「从垂下画到过头」的手写折线比较后,做对了也只有几分。
     * 点是肩部相对、臂长为 1 的方向。
     */
    fun idealArc(targetDeg: Float, left: Boolean, forward: Boolean): List<Vec3> {
        val start = (targetDeg * 0.45f).coerceAtLeast(0f)
        val end = targetDeg.coerceAtLeast(start + 5f).coerceAtMost(170f)
        val side = if (left) -1f else 1f
        val steps = 12
        return (0..steps).map { i ->
            val deg = start + (end - start) * i / steps
            val rad = Math.toRadians(deg.toDouble())
            val y = -cos(rad).toFloat()
            val swing = sin(rad).toFloat()
            if (forward) Vec3(0f, y, swing) else Vec3(side * swing, y, 0f)
        }
    }

    /** 一次重复的质量分;无模板或空轨迹返回 -1(未评分)。 */
    fun score(
        template: List<Vec3>,
        actualWorld: List<Vec3>,
        shoulder: Vec3,
        armLength: Float,
    ): Float {
        if (template.isEmpty() || actualWorld.isEmpty()) return -1f
        val actual = TrajectoryMatcher.normalize(actualWorld, shoulder, armLength)
        val templateScale = template.maxOf { it.length }.coerceAtLeast(1e-3f)
        val templateUnit = template.map { it * (1f / templateScale) }
        val dist = TrajectoryMatcher.dtw(templateUnit, actual)
        val q = TrajectoryMatcher.qualityScore(dist)
        return if (q.isFinite()) q else -1f
    }

    /**
     * 形状分再乘完成度。只抬到一半时弧线形状仍然像,不能因此显示成高分。
     * 到达目标的 90% 以上不打折;更低时按比例的平方下降,低于 75% 时最高 35 分。
     */
    fun penalizeShortfall(shape: Float, peakDeg: Float, targetDeg: Float): Float {
        if (shape < 0f) return shape
        val ratio = (peakDeg / targetDeg.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (ratio >= 0.9f) return shape
        val scaled = (shape * ratio * ratio).coerceIn(0f, 1f)
        return if (ratio < 0.75f) scaled.coerceAtMost(0.35f) else scaled
    }

    /** 多次重复的平均分;-1 = 全部未评分。 */
    fun average(scores: List<Float>): Float {
        val valid = scores.filter { it in 0f..1f }
        return if (valid.isEmpty()) -1f else valid.sum() / valid.size
    }
}
