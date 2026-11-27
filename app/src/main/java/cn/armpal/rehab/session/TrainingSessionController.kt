package cn.armpal.rehab.session

import android.os.SystemClock
import android.util.Log
import cn.armpal.rehab.analysis.AngleMetrics
import cn.armpal.rehab.analysis.BodyFrameEstimator
import cn.armpal.rehab.analysis.ExerciseTemplate
import cn.armpal.rehab.analysis.HeadMetrics
import cn.armpal.rehab.analysis.RepCounter
import cn.armpal.rehab.analysis.RepEvent
import cn.armpal.rehab.analysis.RepQualityScorer
import cn.armpal.rehab.analysis.Vec3
import cn.armpal.rehab.tracking.TrackingSource
import cn.armpal.rehab.tracking.TrackingStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 训练会话状态中枢:追踪帧 → BodyFrame → 抬举角 → 计数状态机 → [SessionState]。
 *
 * 三窗只订阅 [state],窗口之间不直接通信;算法全部在 analysis 包,可 JVM 单测。
 * W2.5:组间休息、DTW 动作质量采样、会话落库钩子([sessionSink],由 data 层注入实现)。
 */
object TrainingSessionController {

    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    val current: SessionState get() = _state.value

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    /** 会话结束落库钩子(HomeStage 注入 data 层实现;null = 不持久化)。 */
    @Volatile
    var sessionSink: ((SessionRecord) -> Unit)? = null

    /** 校准成功后把 JSON 交给 HomeStage 写入 DataStore。 */
    @Volatile
    var calibrationSink: ((String) -> Unit)? = null

    @Volatile
    private var source: TrackingSource? = null
    private var estimator = BodyFrameEstimator()
    private var counter: RepCounter? = null
    private var exercise: ExerciseTemplate? = null
    private var lastHandMs = 0L

    // —— 会话/组推进状态 ——
    private var setIndex = 0
    private var restingSecLeft = 0
    private var restingTotalSec = 0
    private var lastRestTickMs = 0L
    private var totalReps = 0
    private var sessionRecorded = false
    private var demoSessionsToday = 0
    private var maxElevation = 0f
    private var qualitySamples = mutableListOf<Float>()
    private var symmetrySamples = mutableListOf<Float>()
    private var repTrajectory = mutableListOf<Vec3>()
    private var templatePoints: List<Vec3> = emptyList()
    private var paused = false
    private var pausedAtMs = 0L
    private var storedCalibrationJson: String? = null
    private var calibrationEndMs = 0L
    private var calibrationHead: Vec3? = null
    private var calibrationWristR: Vec3? = null
    private var calibrationWristL: Vec3? = null
    private var calibrationYaw = 0f
    private var calibrationSamples = 0
    /** 已经写入数据库的次数。再次落库只写增量,避免暂停后续练被算两次。 */
    private var persistedReps = 0
    private var persistedDurationSec = 0
    private var demoNoted = false

    /** 绑定数据源与动作模板(幂等:同一 source + 同一动作不重复启动)。 */
    fun bind(newSource: TrackingSource, newExercise: ExerciseTemplate) {
        if (source === newSource && exercise?.id == newExercise.id) return
        loop?.cancel()
        source = newSource
        exercise = newExercise
        paused = false
        calibrationEndMs = 0L
        estimator = BodyFrameEstimator()
        storedCalibrationJson?.let { estimator.applyCalibration(it) }
        counter = RepCounter(newExercise.targetElevationDeg, newExercise.holdMs)
        lastHandMs = 0L
        resetSessionCounters()
        templatePoints = newExercise.templateTrajectory.mapNotNull { p ->
            if (p.size >= 3) Vec3(p[0], p[1], p[2]) else null
        }
        _state.value = SessionState(
            exercise = newExercise,
            targetDeg = newExercise.targetElevationDeg,
            targetReps = newExercise.reps,
            totalSets = newExercise.sets,
            demoMode = newSource.isDemo,
            tracking = TrackingStatus.WAITING,
            sessionStartedAtMs = SystemClock.elapsedRealtime(),
            lastMessage = "跟着示范慢慢抬臂",
            calibration = if (estimator.isCalibrated) CalibrationPhase.OK else CalibrationPhase.IDLE,
        )
        loop = scope.launch {
            while (isActive) {
                runCatching { tick() }.onFailure { Log.e(TAG, "tick failed", it) }
                delay(FRAME_INTERVAL_MS)
            }
        }
        Log.i(TAG, "bind source=${newSource::class.simpleName} exercise=${newExercise.id}")
    }

    /** 解绑(Stage 退出时调用,避免后台空转;有未落库的有效数据则先落库)。 */
    fun unbind() {
        flushSessionIfPending(reason = "unbind")
        loop?.cancel()
        loop = null
        source = null
        counter = null
    }

    /** 暂停计次。已完成的次数先落库,回来后接着练,不会把同一段再记一遍。 */
    fun pause() {
        if (paused) return
        paused = true
        pausedAtMs = SystemClock.elapsedRealtime()
        checkpoint("pause")
        _state.update { it.copy(paused = true, lastMessage = "已暂停,回来后接着练") }
    }

    /** 继续计次。暂停的这段时间不计入顶点保持。 */
    fun resume() {
        if (!paused) return
        val gap = (SystemClock.elapsedRealtime() - pausedAtMs).coerceAtLeast(0L)
        paused = false
        pausedAtMs = 0L
        counter?.compensatePause(gap)
        if (lastHandMs > 0L) lastHandMs += gap
        _state.update { it.copy(paused = false, lastMessage = "继续") }
    }

    /** 组间休息时直接开始下一组。 */
    fun skipRest() {
        if (restingSecLeft <= 0) return
        beginNextSet()
    }

    /**
     * 结束本场。有未落库的次数就写入;没有次数也停止继续计数,
     * 避免演示脚本在评委看完之后还在后台把次数往上加。
     */
    fun endSession() {
        val ex = exercise
        val src = source
        if (ex != null && src != null) {
            emitRecord(ex, src, finalize = true, reason = "end")
        } else {
            sessionRecorded = true
        }
        restingSecLeft = 0
        _state.update {
            it.copy(
                sessionCompleted = true,
                restingSecLeft = 0,
                paused = paused,
                demoSessionsToday = demoSessionsToday,
                lastMessage = "本场已结束,点重新开始再来一次",
            )
        }
    }

    /**
     * 采 3 秒侧平举。演示轨迹不是真人,拒绝校准,避免把脚本几何写进肩位。
     */
    fun startCalibration() {
        val src = source
        if (src == null || src.isDemo) {
            _state.update {
                it.copy(
                    calibration = CalibrationPhase.FAILED,
                    calibrationProgress = 0f,
                    lastMessage = "真实手势下才可校准",
                )
            }
            return
        }
        calibrationSamples = 0
        calibrationHead = null
        calibrationWristR = null
        calibrationWristL = null
        calibrationEndMs = SystemClock.elapsedRealtime() + CALIBRATION_MS
        _state.update {
            it.copy(
                calibration = CalibrationPhase.SAMPLING,
                calibrationProgress = 0f,
                lastMessage = "双臂侧平举,保持 3 秒",
            )
        }
    }

    /** 启动时恢复上次校准。坏数据忽略,肩位保持默认。 */
    fun applyStoredCalibration(json: String) {
        if (json.isBlank()) return
        storedCalibrationJson = json
        if (estimator.applyCalibration(json)) {
            _state.update { it.copy(calibration = CalibrationPhase.OK) }
        }
    }

    /** 重新开始(未落库的有效数据先落库,再清零)。 */
    fun reset() {
        flushSessionIfPending(reason = "reset")
        counter?.reset()
        resetSessionCounters()
        paused = false
        _state.update {
            it.copy(
                repsDone = 0,
                peakDeg = 0f,
                phase = cn.armpal.rehab.analysis.RepPhase.IDLE,
                feedback = FeedbackLevel.WAITING,
                lastMessage = "重新开始,慢慢抬臂",
                sessionStartedAtMs = SystemClock.elapsedRealtime(),
                restingSecLeft = 0,
                restingTotalSec = 0,
                totalReps = 0,
                sessionAvgQuality = -1f,
                sessionCompleted = false,
                paused = false,
            )
        }
    }

    private fun resetSessionCounters() {
        setIndex = 0
        restingSecLeft = 0
        restingTotalSec = 0
        lastRestTickMs = 0L
        totalReps = 0
        sessionRecorded = false
        maxElevation = 0f
        qualitySamples.clear()
        symmetrySamples.clear()
        repTrajectory.clear()
        persistedReps = 0
        persistedDurationSec = 0
        demoNoted = false
    }

    private fun tick() {
        val src = source ?: return
        val ex = exercise ?: return
        val counter = counter ?: return

        val now = SystemClock.elapsedRealtime()
        val frame = src.currentFrame(now)
        if (calibrationEndMs != 0L) sampleCalibration(frame, now)
        if (paused) return
        val isNeck = HeadMetrics.isNeckExercise(ex.targetJoint)
        // 有效信号:臂部动作看双手,颈部动作看头显姿态
        val hasSignal = frame.hasHands || (isNeck && frame.hasHead)
        if (hasSignal) lastHandMs = now

        val effectiveStatus = when {
            frame.status != TrackingStatus.ACTIVE && frame.status != TrackingStatus.DEMO -> frame.status
            hasSignal -> frame.status
            lastHandMs == 0L -> TrackingStatus.WAITING
            now - lastHandMs > LOST_GRACE_MS -> TrackingStatus.LOST
            else -> frame.status
        }

        var elevationR: Float? = null
        var elevationL: Float? = null
        val head = frame.headWorld
        if (!isNeck && head != null && frame.hasHands) {
            val body = estimator.estimate(head, frame.headYawRad)
            elevationR = frame.wristRWorld?.let { AngleMetrics.elevationDeg(it, body.shoulderR) }
            elevationL = frame.wristLWorld?.let { AngleMetrics.elevationDeg(it, body.shoulderL) }
        }

        val targetSide: Float? = when {
            ex.targetJoint.equals("HEAD_YAW", ignoreCase = true) ->
                HeadMetrics.yawSwingDeg(frame.headYawRad).takeIf { frame.hasHead }

            ex.targetJoint.equals("HEAD_PITCH", ignoreCase = true) ->
                HeadMetrics.pitchSwingDeg(frame.headPitchRad).takeIf { frame.hasHead }

            ex.targetJoint.endsWith("_L", ignoreCase = true) -> elevationL

            else -> elevationR
        }

        // 对称性采样(双臂都有数据时)
        if (elevationR != null && elevationL != null) {
            symmetrySamples.add(kotlin.math.abs(elevationR - elevationL).coerceAtMost(180f))
        }

        // 组间休息倒计时(休息中不计数)
        if (restingSecLeft > 0) {
            if (now - lastRestTickMs >= REST_TICK_MS) {
                restingSecLeft = (restingSecLeft - 1).coerceAtLeast(0)
                lastRestTickMs = now
            }
            if (restingSecLeft == 0) {
                beginNextSet()
                return
            }
            _state.update {
                it.copy(
                    restingSecLeft = restingSecLeft,
                    restingTotalSec = restingTotalSec,
                    tracking = effectiveStatus,
                    demoMode = src.isDemo,
                    lastMessage = "第 ${setIndex + 1} 组完成,休息一下",
                )
            }
            return
        }

        // 反馈等级(不写入状态机,只用于颜色/文案)
        val feedback = when {
            effectiveStatus == TrackingStatus.PERMISSION_REQUIRED && targetSide == null ->
                FeedbackLevel.WAITING

            targetSide == null -> FeedbackLevel.WAITING
            effectiveStatus == TrackingStatus.LOST -> FeedbackLevel.WAITING
            counter.phase == cn.armpal.rehab.analysis.RepPhase.HOLD -> FeedbackLevel.HOLDING
            targetSide >= ex.targetElevationDeg -> FeedbackLevel.GOOD
            targetSide >= ex.targetElevationDeg * PARTIAL_RATIO -> FeedbackLevel.PARTIAL
            else -> FeedbackLevel.TOO_LOW
        }

        var message = ""
        if (sessionRecorded) {
            // 全部组数已完成并落库:停止计数,只保留实时反馈
            _state.update { prev ->
                prev.copy(
                    tracking = effectiveStatus,
                    trackingLost = effectiveStatus == TrackingStatus.LOST,
                    demoMode = src.isDemo,
                    elevationR = elevationR,
                    elevationL = elevationL,
                    feedback = feedback,
                    phase = counter.phase,
                )
            }
            return
        }
        if (targetSide != null && effectiveStatus != TrackingStatus.LOST) {
            if (!isNeck && counter.phase != cn.armpal.rehab.analysis.RepPhase.IDLE && head != null) {
                // 存肩部相对偏移,而不是世界坐标。头在转时肩也在动,
                // 用结束那一帧的肩去减整段世界轨迹,做对了也会被打成几分。
                val leftSide = ex.targetJoint.endsWith("_L", ignoreCase = true)
                val wrist = if (leftSide) frame.wristLWorld else frame.wristRWorld
                if (wrist != null) {
                    val body = estimator.estimate(head, frame.headYawRad)
                    val shoulder = if (leftSide) body.shoulderL else body.shoulderR
                    repTrajectory.add(wrist - shoulder)
                    if (repTrajectory.size > TRAJECTORY_CAP) repTrajectory.removeAt(0)
                }
            }

            val event = counter.onFrame(targetSide, now)
            if (event is RepEvent.RepCompleted) {
                totalReps++
                message = "第 $totalReps 次完成,最高 ${event.peakDeg.toInt()}°"
                scoreRepQuality(ex, event.peakDeg)

                val setDone = counter.count >= ex.reps
                val hasMoreSets = setIndex + 1 < ex.sets
                if (setDone && hasMoreSets) {
                    restingSecLeft = ex.restSec.coerceAtLeast(1)
                    restingTotalSec = restingSecLeft
                    lastRestTickMs = now
                    message = "第 ${setIndex + 1} 组完成!"
                } else if (setDone) {
                    finishSession(ex, src)
                    message = "全部 ${ex.sets} 组完成,真棒!"
                }
            }
        }

        if (targetSide != null && targetSide > maxElevation) maxElevation = targetSide

        _state.update { prev ->
            prev.copy(
                tracking = effectiveStatus,
                trackingLost = effectiveStatus == TrackingStatus.LOST,
                demoMode = src.isDemo,
                elevationR = elevationR,
                elevationL = elevationL,
                targetDeg = ex.targetElevationDeg,
                repsDone = counter.count,
                targetReps = ex.reps,
                setIndex = setIndex,
                totalSets = ex.sets,
                peakDeg = counter.peakDeg,
                feedback = feedback,
                phase = counter.phase,
                lastMessage = if (message.isNotEmpty()) message else prev.lastMessage,
                restingSecLeft = restingSecLeft,
                restingTotalSec = restingTotalSec,
                totalReps = totalReps,
                sessionAvgQuality = sessionAvgQuality(),
                sessionCompleted = sessionRecorded,
                headWorld = frame.headWorld,
                headSwingDeg = if (isNeck) targetSide else null,
                demoSessionsToday = demoSessionsToday,
            )
        }
    }

    private fun beginNextSet() {
        val counter = counter ?: return
        counter.reset()
        setIndex++
        restingSecLeft = 0
        restingTotalSec = 0
        _state.update {
            it.copy(
                restingSecLeft = 0,
                restingTotalSec = 0,
                setIndex = setIndex,
                repsDone = 0,
                phase = cn.armpal.rehab.analysis.RepPhase.IDLE,
                feedback = FeedbackLevel.WAITING,
                lastMessage = "开始第 ${setIndex + 1} 组",
            )
        }
    }

    private fun sampleCalibration(frame: cn.armpal.rehab.tracking.TrackingFrame, now: Long) {
        if (calibrationEndMs == 0L) return
        val head = frame.headWorld
        val right = frame.wristRWorld
        val left = frame.wristLWorld
        if (head != null && right != null && left != null) {
            calibrationHead = head
            calibrationWristR = right
            calibrationWristL = left
            calibrationYaw = frame.headYawRad
            calibrationSamples++
        }
        val remaining = (calibrationEndMs - now).coerceAtLeast(0L)
        val progress = 1f - remaining.toFloat() / CALIBRATION_MS
        if (now < calibrationEndMs) {
            _state.update {
                it.copy(calibration = CalibrationPhase.SAMPLING, calibrationProgress = progress)
            }
            return
        }
        calibrationEndMs = 0L
        val sampledHead = calibrationHead
        val sampledRight = calibrationWristR
        val sampledLeft = calibrationWristL
        val ok = calibrationSamples >= 10 && sampledHead != null && sampledRight != null &&
            sampledLeft != null &&
            estimator.calibrateFromTPose(sampledHead, sampledRight, sampledLeft, calibrationYaw)
        if (ok) {
            val json = estimator.toJson()
            storedCalibrationJson = json
            calibrationSink?.invoke(json)
        }
        _state.update {
            it.copy(
                calibration = if (ok) CalibrationPhase.OK else CalibrationPhase.FAILED,
                calibrationProgress = if (ok) 1f else 0f,
                lastMessage = if (ok) "肩位已校准" else "这次没测准,按原来的肩位继续",
            )
        }
    }

    /**
     * 对刚完成的一次重复做质量评分,并清空轨迹缓冲。
     * 模板用理想抬臂弧,不用 exercises.json 里那条和角度语义不一致的折线。
     */
    private fun scoreRepQuality(ex: ExerciseTemplate, peakDeg: Float) {
        val samples = repTrajectory.toList()
        val arm = if (samples.isEmpty()) 0f
        else (samples.sumOf { it.length.toDouble() } / samples.size).toFloat()
        val forward = (templatePoints.maxOfOrNull { kotlin.math.abs(it.z) } ?: 0f) >
            (templatePoints.maxOfOrNull { kotlin.math.abs(it.x) } ?: 0f)
        val shape = if (arm < 0.2f) -1f else RepQualityScorer.score(
            template = RepQualityScorer.idealArc(
                targetDeg = ex.targetElevationDeg,
                left = ex.targetJoint.endsWith("_L", ignoreCase = true),
                forward = forward,
            ),
            actualWorld = samples,
            shoulder = Vec3(0f, 0f, 0f),
            armLength = arm,
        )
        val q = RepQualityScorer.penalizeShortfall(shape, peakDeg, ex.targetElevationDeg)
        if (q >= 0f) qualitySamples.add(q)
        repTrajectory.clear()
    }

    private fun sessionAvgQuality(): Float {
        if (qualitySamples.isEmpty()) return -1f
        return qualitySamples.sum() / qualitySamples.size
    }

    private fun avgSymmetry(): Float {
        if (symmetrySamples.isEmpty()) return -1f
        return symmetrySamples.sum() / symmetrySamples.size
    }

    /** 全部组数完成:构建会话记录并落库。 */
    private fun finishSession(ex: ExerciseTemplate, src: TrackingSource) {
        emitRecord(ex, src, finalize = true, reason = "complete")
        _state.update { it.copy(sessionCompleted = true) }
    }

    /** 退出/重置时,若本场有有效次数且未落库,按部分完成落库。 */
    private fun flushSessionIfPending(reason: String) {
        val ex = exercise ?: return
        val src = source ?: return
        emitRecord(ex, src, finalize = false, reason = reason)
    }

    /** 暂停时只把新增次数落库,本场仍可继续。 */
    private fun checkpoint(reason: String) {
        val ex = exercise ?: return
        val src = source ?: return
        emitRecord(ex, src, finalize = false, reason = reason)
    }

    /**
     * 只写出 [persistedReps] 之后新增的次数。
     * finalize 为 true 时本场不再继续计数;没有新次数则什么都不写。
     */
    private fun emitRecord(
        ex: ExerciseTemplate,
        src: TrackingSource,
        finalize: Boolean,
        reason: String,
    ) {
        val delta = totalReps - persistedReps
        val startedAt = _state.value.sessionStartedAtMs
        val durationSec = ((SystemClock.elapsedRealtime() - startedAt) / 1000L).toInt().coerceAtLeast(0)
        val deltaDuration = (durationSec - persistedDurationSec).coerceAtLeast(0)
        if (delta > 0) {
            val record = SessionRecord(
                exerciseId = ex.id,
                exerciseName = ex.name,
                reps = delta,
                targetReps = ex.reps * ex.sets,
                maxElevationDeg = maxElevation,
                avgQuality = sessionAvgQuality(),
                symmetryDeg = avgSymmetry(),
                durationSec = deltaDuration,
                setsDone = setIndex + if ((counter?.count ?: 0) > 0) 1 else 0,
                demoMode = src.isDemo,
                createdAtMs = System.currentTimeMillis(),
            )
            sessionSink?.invoke(record)
            persistedReps = totalReps
            persistedDurationSec = durationSec
            if (record.demoMode && !demoNoted) {
                demoSessionsToday++
                demoNoted = true
            }
            Log.i(TAG, "session $reason: delta=${record.reps}")
        }
        if (finalize) sessionRecorded = true
    }

    private const val TAG = "TrainingSession"
    private const val FRAME_INTERVAL_MS = 33L
    private const val CALIBRATION_MS = 3000L
    private const val LOST_GRACE_MS = 500L
    private const val REST_TICK_MS = 1000L
    private const val TRAJECTORY_CAP = 150

    /** 接近目标的下限(0.6×目标角)用黄色提示"再抬一点"。 */
    private const val PARTIAL_RATIO = 0.6f
}
