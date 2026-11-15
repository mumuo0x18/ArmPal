package cn.armpal.rehab.tracking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 演示脚本开关。
 *
 * 默认每 15 秒自动轮换。路演时评委要点一个脚本并立刻重来,
 * 否则「故意不够」会在没人注意时自己跳走,看起来像功能坏了。
 */
object DemoScriptControl {

    private val pinnedFlow = MutableStateFlow<DemoScript?>(null)
    val pinned: StateFlow<DemoScript?> = pinnedFlow.asStateFlow()

    private val activeFlow = MutableStateFlow(DemoScript.GOOD)
    val active: StateFlow<DemoScript> = activeFlow.asStateFlow()

    /** 每次切换都加一,数据源据此把动作从头重放。 */
    @Volatile
    var epoch: Int = 0
        private set

    fun pin(script: DemoScript?) {
        pinnedFlow.value = script
        epoch++
    }

    fun noteActive(script: DemoScript) {
        if (activeFlow.value != script) activeFlow.value = script
    }
}
