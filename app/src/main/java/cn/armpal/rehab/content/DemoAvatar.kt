package cn.armpal.rehab.content

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.armpal.rehab.session.TrainingSessionController
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

private const val UPPER_LEN = 0.24f
private const val FORE_LEN = 0.22f

/** 视口内整体缩放。 */
private const val K = 0.15f

/**
 * 3D 示范者:
 * - 蓝臂按目标角自己做一轮(抬起、保持、放下),不跟着用户
 * - 白臂才是用户当前的抬举角
 * - 做对时两臂重合,做错时分开。这是「教练」,不是镜子
 */
@Composable
fun DemoAvatarInline(
    width: androidx.compose.ui.unit.Dp = 460.dp,
    height: androidx.compose.ui.unit.Dp = 330.dp,
) {
    com.pico.spatial.ui.foundation.content.SpatialView(
        modifier = Modifier
            .width(width)
            .height(height),
    ) { content, _ ->
        val rig = runCatching { AvatarParts.load(Vector3(0f, -0.06f, 0f)) { content.addEntity(it) } }
            .onFailure { android.util.Log.w("DemoAvatar", "load failed, avatar disabled", it) }
            .getOrNull() ?: return@SpatialView

        try {
            var eR = 5f
            var eL = 5f
            while (true) {
                val state = TrainingSessionController.current
                val target = state.targetDeg.coerceIn(30f, 150f)
                val leftExercise = state.exercise?.targetJoint?.endsWith("_L", ignoreCase = true) == true
                val coach = coachElevation(target)
                val userR = state.elevationR ?: 6f
                val userL = state.elevationL ?: 6f
                eR += (userR - eR) * 0.12f
                eL += (userL - eL) * 0.12f
                rig.setCoach(
                    rightDeg = if (leftExercise) 6f else coach,
                    leftDeg = if (leftExercise) coach else 6f,
                )
                rig.setUser(eR, eL)
                delay(33)
            }
        } finally {
            rig.destroy()
        }
    }
}

/** 4 秒一轮:抬到目标角,停一下,再放下。和用户抬得快慢无关。 */
private fun coachElevation(targetDeg: Float): Float {
    val p = (android.os.SystemClock.elapsedRealtime() % 4000L) / 4000f
    return when {
        p < 0.40f -> lerp(6f, targetDeg, p / 0.40f)
        p < 0.65f -> targetDeg
        else -> lerp(targetDeg, 6f, (p - 0.65f) / 0.35f)
    }
}

private fun lerp(from: Float, to: Float, t: Float): Float =
    from + (to - from) * t.coerceIn(0f, 1f)

private class ArmSegments(
    val upper: Entity,
    val fore: Entity,
    val shoulder: Vector3,
    val sideSign: Float,
    val thickness: Float,
)

private class AvatarParts(
    val entities: List<Entity>,
    private val userR: ArmSegments,
    private val userL: ArmSegments,
    private val coachR: ArmSegments,
    private val coachL: ArmSegments,
) {
    fun setUser(eRightDeg: Float, eLeftDeg: Float) {
        updateArm(userR, eRightDeg)
        updateArm(userL, eLeftDeg)
    }

    fun setCoach(rightDeg: Float, leftDeg: Float) {
        updateArm(coachR, rightDeg)
        updateArm(coachL, leftDeg)
    }

    private fun updateArm(arm: ArmSegments, elevationDeg: Float) {
        val rad = Math.toRadians(elevationDeg.toDouble()).toFloat()
        val dx = arm.sideSign * sin(rad)
        val dy = -cos(rad)
        val s = arm.shoulder
        val thick = arm.thickness
        setTransform(
            arm.upper,
            Vector3(s.x + dx * UPPER_LEN * K / 2f, s.y + dy * UPPER_LEN * K / 2f, s.z),
            quatZ(rad * arm.sideSign),
            Vector3(thick * K, UPPER_LEN * K, thick * K),
        )
        setTransform(
            arm.fore,
            Vector3(
                s.x + dx * (UPPER_LEN * K + FORE_LEN * K / 2f),
                s.y + dy * (UPPER_LEN * K + FORE_LEN * K / 2f),
                s.z,
            ),
            quatZ(rad * arm.sideSign),
            Vector3(thick * 0.85f * K, FORE_LEN * K, thick * 0.85f * K),
        )
    }

    private fun quatZ(rad: Float): Quat = Quat(0f, 0f, sin(rad / 2f), cos(rad / 2f))

    private fun setTransform(e: Entity, position: Vector3, q: Quat, scale: Vector3) {
        runCatching {
            e.components[TransformComponent::class.java] = TransformComponent(position, q, scale)
        }
    }

    fun destroy() {
        entities.forEach { runCatching { it.destroy(recursively = true) } }
    }

    companion object {
        fun load(origin: Vector3, register: (Entity) -> Unit): AvatarParts {
            val mesh = com.pico.spatial.core.ecs.resource.MeshResource.createBox(Vector3(1f, 1f, 1f), 0f)
            val bodyMat = colored(0.93f, 0.95f, 0.97f)
            val coachMat = colored(0.25f, 0.55f, 1f)

            fun part(position: Vector3, scale: Vector3, material: UnlitMaterial): Entity {
                val e = Entity()
                e.components[ModelComponent::class.java] = ModelComponent(mesh, material)
                e.components[TransformComponent::class.java] = TransformComponent(
                    Vector3(origin.x + position.x * K, origin.y + position.y * K, origin.z + position.z * K),
                    EulerAngles(0f, 0f, 0f),
                    scale * K,
                )
                register(e)
                return e
            }

            val torso = part(Vector3(0f, 0.22f, 0f), Vector3(0.30f, 0.44f, 0.16f), bodyMat)
            val head = part(Vector3(0f, 0.56f, 0f), Vector3(0.20f, 0.20f, 0.20f), bodyMat)

            fun arm(sideSign: Float, material: UnlitMaterial, thickness: Float): ArmSegments {
                val shoulder = Vector3(sideSign * 0.19f * K, 0.40f * K, 0f)
                val upper = part(Vector3(shoulder.x, shoulder.y - UPPER_LEN * K / 2f, shoulder.z), Vector3(thickness, UPPER_LEN, thickness), material)
                val fore = part(
                    Vector3(shoulder.x, shoulder.y - (UPPER_LEN + FORE_LEN / 2f) * K, shoulder.z),
                    Vector3(thickness * 0.85f, FORE_LEN, thickness * 0.85f),
                    material,
                )
                return ArmSegments(upper, fore, shoulder, sideSign, thickness)
            }

            // 教练先注册,用户臂盖在上面;教练更粗,角度不一致时蓝臂露在外面
            val coachR = arm(1f, coachMat, 0.11f)
            val coachL = arm(-1f, coachMat, 0.11f)
            val userR = arm(1f, bodyMat, 0.07f)
            val userL = arm(-1f, bodyMat, 0.07f)
            return AvatarParts(
                listOf(torso, head, coachR.upper, coachR.fore, coachL.upper, coachL.fore, userR.upper, userR.fore, userL.upper, userL.fore),
                userR, userL, coachR, coachL,
            )
        }

        private fun colored(r: Float, g: Float, b: Float): UnlitMaterial {
            val material = UnlitMaterial.create(BlendingMode.OPAQUE)
            runCatching { material.setBaseColor(Color4(r, g, b, 1f)) }
            return material
        }
    }
}
