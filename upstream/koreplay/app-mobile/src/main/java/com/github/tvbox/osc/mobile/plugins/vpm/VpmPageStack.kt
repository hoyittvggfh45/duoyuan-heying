package com.github.tvbox.osc.mobile.plugins.vpm

/**
 * bottomTab 内嵌模块页的页栈纯逻辑（无 Android 依赖，可单测）。
 *
 * 底栏页签是模块的当前页面：模块内下钻（openPage）压栈在页签内
 * 切换内容，底栏常驻；返回逐级弹栈，弹到根页后再返回才离开
 * 模块（由 MobileRoot 回首页 tab）。同一 route+instance 已在
 * 栈顶时拒绝重复压栈（防连点同一条目叠两层相同页）；栈中
 * 更深处同名页不拦（作品→女优→作品这类往返下钻合法）。
 */
internal class VpmPageStack<T>(
    root: T,
    private val keyOf: (T) -> String,
) {
    private val entries = mutableListOf(root)

    val depth: Int get() = entries.size

    fun top(): T = entries.last()

    /** 自底向上的全表快照（容器同步 inset 等用）。 */
    fun entries(): List<T> = entries.toList()

    /** 压栈；与栈顶同 key 时不压并返回 false（已处理，勿再开独立页）。 */
    fun push(entry: T): Boolean {
        if (keyOf(entries.last()) == keyOf(entry)) return false
        entries.add(entry)
        return true
    }

    /** 弹栈顶；只剩根页时返回 null（调用方据此离开模块）。 */
    fun pop(): T? {
        if (entries.size <= 1) return null
        return entries.removeAt(entries.lastIndex)
    }

    /** 自顶向下排空（含根页），容器销毁时逐页释放用。 */
    fun drainTopDown(): List<T> {
        val drained = entries.asReversed().toList()
        entries.clear()
        return drained
    }
}
