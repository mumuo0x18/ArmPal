package cn.armpal.rehab.content

import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.armpal.rehab.audio.SpatialCue
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

/**
 * 脚边的训练位圆圈。
 *
 * Full Space 里 SpatialView 的原点在头显正下方,圆圈落在地面附近、略偏前方,
 * 而不是画在某一块窗口上。装配失败就什么都不画,训练本身不受影响。
 */
@Composable
fun TrainingSpotRing() {
    val context = LocalContext.current
    SpatialView(modifier = Modifier.fillMaxSize()) { content, _ ->
        val beads = runCatching { placeRing { content.addEntity(it) } }.getOrNull() ?: return@SpatialView
        val cue = runCatching { placeCue(context) { content.addEntity(it) } }
            .onFailure { Log.w("TrainingSpot", "cue anchor skipped", it) }
            .getOrNull()
        try {
            while (true) delay(1_000)
        } finally {
            SpatialCue.release()
            cue?.let { runCatching { it.destroy(recursively = true) } }
            beads.forEach { runCatching { it.destroy(recursively = true) } }
        }
    }
}

/** 提示音挂在身体左侧,和纠正侧窗同一边。挂不上就没有声音。 */
private fun placeCue(context: android.content.Context, register: (Entity) -> Unit): Entity {
    val anchor = Entity()
    anchor.components[TransformComponent::class.java] = TransformComponent(
        Vector3(-0.55f, 1.15f, -0.9f),
        EulerAngles(0f, 0f, 0f),
        Vector3(0.02f, 0.02f, 0.02f),
    )
    register(anchor)
    SpatialCue.attach(context, anchor)
    return anchor
}

private fun placeRing(register: (Entity) -> Unit): List<Entity> {
    val mesh = MeshResource.createBox(Vector3(1f, 1f, 1f), 0f)
    val material = UnlitMaterial.create(BlendingMode.OPAQUE)
    runCatching { material.setBaseColor(Color4(0.95f, 0.72f, 0.25f, 1f)) }
    val radius = 0.42f
    val center = Vector3(0f, 0.02f, -0.85f)
    return (0 until 18).map { i ->
        val a = (Math.PI * 2.0 * i / 18.0).toFloat()
        val e = Entity()
        e.components[ModelComponent::class.java] = ModelComponent(mesh, material)
        e.components[TransformComponent::class.java] = TransformComponent(
            Vector3(center.x + cos(a) * radius, center.y, center.z + sin(a) * radius),
            EulerAngles(0f, 0f, 0f),
            Vector3(0.045f, 0.012f, 0.045f),
        )
        register(e)
        e
    }
}
