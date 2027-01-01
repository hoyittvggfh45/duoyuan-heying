package com.github.tvbox.osc.mobile.plugins.vpm

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.fongmi.vodplus.module.ExternalResult
import com.fongmi.vodplus.module.ModuleEnvironment
import com.fongmi.vodplus.module.ModulePage
import com.fongmi.vodplus.module.PageHost
import com.fongmi.vodplus.module.PageWidgets
import com.fongmi.vodplus.module.VpnControl
import com.fongmi.vodplus.module.content.ContentHost
import com.fongmi.vodplus.module.detail.DetailHost
import com.fongmi.vodplus.module.media.ModuleMedia
import com.fongmi.vodplus.module.navigation.NavigationEntry
import com.fongmi.vodplus.module.navigation.NavigationHost
import com.fongmi.vodplus.module.player.PlayerLayout
import com.fongmi.vodplus.module.player.PlayerSurface
import com.fongmi.vodplus.module.slot.SlotHost
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.function.BiConsumer
import java.util.function.Consumer
import java.util.function.IntConsumer
import org.json.JSONArray
import org.json.JSONObject

/** 主题色板发放规则：普通二级页/面板/插槽始终给，一级页按 inheritHostTheme。 */
internal enum class VpmThemeMode { ALWAYS, INHERIT_ONLY }

/**
 * PageHost 全量实现，独立页（VpmPageActivity）与内嵌页（插槽/皮肤首页/
 * 详情内容/内容页）共用。页面销毁时 [close] 释放监听、插槽会话与系统栏。
 */
internal class VpmPageHost(
    private val activity: Activity,
    private val moduleId: String,
    private val moduleName: String,
    private val instance: String,
    private val environment: ModuleEnvironment,
    private val selectionData: JSONObject,
    private val detailHost: DetailHost?,
    private val contentHost: ContentHost?,
    private val path: Set<String>,
    private val inlineSlot: Boolean,
    private val vodHome: Boolean,
    private val themeMode: VpmThemeMode,
    private val inheritHostTheme: Boolean,
    private val systemBarsAllowed: Boolean,
    private val isSheet: Boolean,
    private var backAction: () -> Unit,
) : PageHost {

    /**
     * 内嵌页栈导航口（bottomTab 页签容器注入）：非空时 openPage/
     * openSheet 在当前页签内压栈切换，不再推独立全屏页（底栏
     * 常驻）。返回 true 表示已在页内处理；false 回落独立页。
     * 独立页/插槽/皮肤首页不注入，行为不变。
     */
    internal var embeddedNavigator: ((String, String) -> Boolean)? = null

    /** 页签容器复用时刷新根页返回动作（闭包捕获的 tab 状态以最新为准）。 */
    internal fun updateBackAction(action: () -> Unit) {
        backAction = action
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool { action ->
        Thread(action, "VPM-Page").apply { isDaemon = true }
    }
    private val closables = mutableListOf<AutoCloseable>()
    private val slotSessions = mutableListOf<VpmSlotSession>()
    private val insetsListeners = mutableListOf<Consumer<Rect>>()
    private var widgets: VpmWidgets? = null
    private var navigation: VpmNavigationHost? = null

    @Volatile
    var closed = false
        private set

    @Volatile
    var visible = false
        private set

    /** 容器在 createView 前按 page.edgeToEdge() 设置。 */
    var edgeToEdgeEnabled = false

    /** 独立页工具栏操作区容器；无工具栏时 setToolbarActions 返回 false。 */
    var toolbarContainer: FrameLayout? = null

    private var insets = Rect()
    private var barsSnapshot: BarsSnapshot? = null

    private class BarsSnapshot(
        val status: Int,
        val navigation: Int,
        val lightStatus: Boolean,
        val lightNavigation: Boolean,
    )

    /**
     * 模块建 View 的上下文：官方协议要求宿主为 ModuleUi 提供 Material 主题，
     * 内嵌页（插槽/皮肤首页/详情内容）宿主 Activity 是 AppCompat 主题，
     * 故统一包一层 Material3 主题；独立页 Activity 本身已是该主题，重复包无副作用。
     */
    private val themedContext: Context by lazy {
        ContextThemeWrapper(activity, com.github.tvbox.osc.mobile.R.style.VpmModuleTheme)
    }

    override fun context(): Context = themedContext

    override fun moduleViewContext(): Context = VpmRuntime.moduleViewContext(moduleId, activity)

    override fun themeColors(): Map<String, Int> = when (themeMode) {
        VpmThemeMode.ALWAYS -> VpmUiBridge.themeColors.value
        VpmThemeMode.INHERIT_ONLY ->
            if (inheritHostTheme) VpmUiBridge.themeColors.value else emptyMap()
    }

    override fun environment(): ModuleEnvironment = environment
    override fun instanceId(): String = instance
    override fun isVodHome(): Boolean = vodHome
    override fun isInlineSlot(): Boolean = inlineSlot

    override fun safeInsets(): Rect = if (edgeToEdgeEnabled) Rect(insets) else Rect()

    override fun onSafeInsetsChanged(listener: Consumer<Rect>): AutoCloseable {
        synchronized(insetsListeners) { insetsListeners.add(listener) }
        runCatching { listener.accept(safeInsets()) }
        return AutoCloseable { synchronized(insetsListeners) { insetsListeners.remove(listener) } }
    }

    internal fun updateInsets(rect: Rect) {
        insets = Rect(rect)
        val targets = synchronized(insetsListeners) { insetsListeners.toList() }
        val snapshot = safeInsets()
        for (target in targets) runCatching { target.accept(Rect(snapshot)) }
    }

    override fun setToolbarActions(actions: View): Boolean {
        val container = toolbarContainer ?: return false
        (actions.parent as? ViewGroup)?.removeView(actions)
        container.removeAllViews()
        container.addView(
            actions,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL or Gravity.END,
            ),
        )
        return true
    }

    override fun slots(media: JSONObject?): SlotHost {
        val snapshot = media ?: detailHost?.let { runCatching { it.media() }.getOrNull() }
        val session = VpmSlotSession(
            activity = activity,
            path = path,
            media = snapshot,
            detail = detailHost,
            parentVisible = { visible && !closed },
            onClosed = { synchronized(slotSessions) { slotSessions.remove(it) } },
        )
        synchronized(slotSessions) { slotSessions.add(session) }
        if (closed) session.close()
        return session
    }

    override fun openPage(route: String, instanceId: String) {
        // bottomTab 页签内下钻：当前页面内压栈，底栏不消失。
        if (embeddedNavigator?.invoke(route, instanceId) == true) return
        VpmRuntime.openModulePage(
            activity, moduleId, route, instanceId, selectionData,
            sheet = false, slotPath = path, detail = detailHost,
        )
    }

    override fun openSheet(route: String, instanceId: String) {
        if (embeddedNavigator?.invoke(route, instanceId) == true) return
        VpmRuntime.openModulePage(
            activity, moduleId, route, instanceId, selectionData,
            sheet = true, slotPath = path, detail = detailHost,
        )
    }

    override fun back() {
        mainHandler.post { runCatching { backAction() } }
    }

    override fun content(): ContentHost? = contentHost

    override fun openDetail(sourceKey: String, mediaId: String, title: String, poster: String) {
        VpmUiBridge.requestOpenDetail(sourceKey, mediaId, title, poster)
        revealHost()
    }

    /**
     * 宿主详情/播放器开在 MainActivity 上；当前页是模块独立页时
     * 必须关掉全部模块页露出宿主，否则播放被压在插件页下无反应。
     * 内嵌页（底栏页签等，activity 即 MainActivity）不关。
     */
    private fun revealHost() {
        if (activity is VpmPageActivity) VpmPageActivity.finishAllPages()
    }

    override fun openContent(item: JSONObject) {
        if (VpmRuntime.openContent(activity, item)) return
        VpmUiBridge.requestOpenDetail(
            item.optString("site"), item.optString("id"),
            item.optString("title"), item.optString("poster"),
        )
        revealHost()
    }

    override fun play(url: String, title: String) {
        if (url.isBlank()) {
            message("播放失败：地址为空")
            return
        }
        VpmUiBridge.requestPlayUrl(url, title)
        revealHost()
    }

    override fun playTrailer(url: String, title: String): Boolean {
        val handled = VpmUiBridge.requestTrailer(url, title)
        if (handled && isSheet) back()
        return handled
    }

    override fun selection(): JSONObject =
        runCatching { JSONObject(selectionData.toString()) }.getOrDefault(JSONObject())

    override fun navigation(): NavigationHost =
        navigation ?: VpmNavigationHost(moduleId).also { navigation = it }

    override fun openMedia(media: ModuleMedia) {
        runCatching { VpmMedia.open(moduleId, moduleName, media, activity) }
            .onSuccess { revealHost() }
            .onFailure { error ->
                VpmRuntime.log(moduleId, "openMedia 失败：${error.javaClass.simpleName}")
                message("播放失败：" + (error.message ?: "媒体推送失败"))
            }
    }

    override fun isCatalogLoading(): Boolean = VpmUiBridge.catalogLoading.value

    override fun listen(event: String, callback: Runnable): AutoCloseable {
        if (closed) return AutoCloseable {}
        val registration = VpmEvents.listen(event) {
            if (!closed) runCatching { callback.run() }
        }
        synchronized(closables) { closables.add(registration) }
        return AutoCloseable {
            registration.close()
            synchronized(closables) { closables.remove(registration) }
        }
    }

    override fun systemBars(status: Int, navigation: Int, darkIcons: Boolean): Boolean {
        if (!systemBarsAllowed || closed || activity.isFinishing || activity.isDestroyed) {
            return false
        }
        val window = activity.window ?: return false
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (barsSnapshot == null) {
            @Suppress("DEPRECATION")
            barsSnapshot = BarsSnapshot(
                window.statusBarColor, window.navigationBarColor,
                controller.isAppearanceLightStatusBars,
                controller.isAppearanceLightNavigationBars,
            )
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = status
        @Suppress("DEPRECATION")
        window.navigationBarColor = navigation
        controller.isAppearanceLightStatusBars = darkIcons
        controller.isAppearanceLightNavigationBars = darkIcons
        return true
    }

    internal fun restoreSystemBars() {
        val snapshot = barsSnapshot ?: return
        barsSnapshot = null
        val window = activity.window ?: return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        @Suppress("DEPRECATION")
        window.statusBarColor = snapshot.status
        @Suppress("DEPRECATION")
        window.navigationBarColor = snapshot.navigation
        controller.isAppearanceLightStatusBars = snapshot.lightStatus
        controller.isAppearanceLightNavigationBars = snapshot.lightNavigation
    }

    override fun musicPlayer(): PlayerSurface = VpmMusicSurface

    override fun message(message: String) {
        mainHandler.post {
            if (!activity.isDestroyed) {
                Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun image(url: String, target: ImageView) {
        VpmImages.load(activity, url, target)
    }

    override fun artwork(url: String, target: ImageView) {
        VpmImages.artwork(activity, url, target)
    }

    override fun style(view: View) {
        vpmStyleView(activity, view)
    }

    override fun widgets(): PageWidgets = widgets ?: VpmWidgets(activity).also { widgets = it }

    private var vpnControl: VpnControl? = null

    override fun vpn(): VpnControl = vpnControl ?: VpmVpnControl(
        moduleId = moduleId,
        alive = { !closed && !activity.isDestroyed },
        visible = { visible && !closed },
        launch = { intent, result -> launch(intent, result) },
        message = { message(it) },
    ).also { vpnControl = it }

    override fun launch(intent: Intent, result: Consumer<ExternalResult>) {
        if (closed) {
            runCatching { result.accept(ExternalResult(Activity.RESULT_CANCELED, null)) }
            return
        }
        VpmResultActivity.launch(activity, intent) { external ->
            if (!closed) runCatching { result.accept(external) }
        }
    }

    override fun permissions(
        permissions: Array<String>,
        result: Consumer<Map<String, Boolean>>,
    ) {
        if (closed) {
            runCatching { result.accept(permissions.associateWith { false }) }
            return
        }
        VpmResultActivity.permissions(activity, permissions) { granted ->
            if (!closed) runCatching { result.accept(granted) }
        }
    }

    override fun showDialog(name: String): Boolean = VpmUiBridge.requestShowDialog(name)

    override fun showCategories(
        types: JSONArray,
        current: Int,
        selected: IntConsumer,
    ): Boolean {
        if (types.length() == 0 || activity.isFinishing) return false
        val labels = Array(types.length()) { index ->
            val item = types.optJSONObject(index)
            item?.optString("name")?.ifBlank { item.optString("type_name") }
                ?: types.optString(index)
        }
        mainHandler.post {
            if (closed || activity.isDestroyed) return@post
            AlertDialog.Builder(activity)
                .setTitle("分类")
                .setSingleChoiceItems(labels, current.coerceIn(0, labels.size - 1)) { dialog, which ->
                    dialog.dismiss()
                    runCatching { selected.accept(which) }
                }
                .setNegativeButton("取消", null)
                .show()
        }
        return true
    }

    override fun showFilters(
        filters: JSONArray,
        active: Map<String, String>,
        selected: BiConsumer<String, String>,
    ): Boolean {
        if (filters.length() == 0 || activity.isFinishing) return false
        mainHandler.post {
            if (closed || activity.isDestroyed) return@post
            val groups = (0 until filters.length()).mapNotNull { filters.optJSONObject(it) }
            if (groups.isEmpty()) return@post
            val labels = groups.map { group ->
                val name = group.optString("name").ifBlank { group.optString("key") }
                val value = active[group.optString("key")].orEmpty()
                if (value.isBlank()) name else "$name：$value"
            }.toTypedArray()
            AlertDialog.Builder(activity)
                .setTitle("筛选")
                .setItems(labels) { _, which ->
                    val group = groups[which]
                    val key = group.optString("key")
                    val values = group.optJSONArray("values") ?: JSONArray()
                    val options = mutableListOf<Pair<String, String>>("全部" to "")
                    for (i in 0 until values.length()) {
                        val option = values.optJSONObject(i) ?: continue
                        options.add(
                            option.optString("name").ifBlank { option.optString("n") } to
                                option.optString("value").ifBlank { option.optString("v") }
                        )
                    }
                    AlertDialog.Builder(activity)
                        .setTitle(group.optString("name").ifBlank { key })
                        .setItems(options.map { it.first }.toTypedArray()) { _, optionIndex ->
                            runCatching { selected.accept(key, options[optionIndex].second) }
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        return true
    }

    override fun dialog(title: String, content: View, action: String, confirm: Runnable?) {
        mainHandler.post {
            if (closed || activity.isDestroyed) return@post
            (content.parent as? ViewGroup)?.removeView(content)
            val builder = AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(content)
            if (confirm != null) {
                builder.setPositiveButton(action.ifBlank { "确定" }) { _, _ ->
                    runCatching { confirm.run() }
                }
                builder.setNegativeButton("取消", null)
            } else {
                builder.setPositiveButton(action.ifBlank { "关闭" }, null)
            }
            builder.show()
        }
    }

    override fun actions(
        title: String,
        items: Array<String>,
        icons: Array<android.graphics.drawable.Drawable>?,
        selected: IntConsumer,
    ) {
        mainHandler.post {
            if (closed || activity.isDestroyed) return@post
            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val dialogRef = arrayOfNulls<AlertDialog>(1)
            items.forEachIndexed { index, label ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val pad = vpmDp(activity, 16)
                    setPadding(pad, vpmDp(activity, 12), pad, vpmDp(activity, 12))
                    isClickable = true
                    isFocusable = true
                }
                val icon = icons?.getOrNull(index)
                if (icon != null) {
                    val image = ImageView(activity)
                    image.setImageDrawable(icon)
                    val size = vpmDp(activity, 24)
                    val params = LinearLayout.LayoutParams(size, size)
                    params.marginEnd = vpmDp(activity, 12)
                    row.addView(image, params)
                }
                row.addView(TextView(activity).apply {
                    text = label
                    textSize = 15f
                    setTextColor(VpmColors.get(activity, "onSurface"))
                })
                row.setOnClickListener {
                    dialogRef[0]?.dismiss()
                    runCatching { selected.accept(index) }
                }
                column.addView(row)
            }
            dialogRef[0] = AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(ScrollView(activity).apply { addView(column) })
                .setNegativeButton("取消", null)
                .show()
        }
    }

    override fun choose(title: String, items: Array<String>, selected: IntConsumer) {
        mainHandler.post {
            if (closed || activity.isDestroyed) return@post
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setItems(items) { _, which -> runCatching { selected.accept(which) } }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    override fun requestDesktopShortcut() {
        if (!VpmRuntime.requestDesktopShortcut(activity, moduleId)) {
            message("当前启动器不支持桌面入口")
        }
    }

    override fun <T> request(
        action: Callable<T>,
        success: Consumer<T>,
        failure: Consumer<Throwable>,
    ) {
        if (closed) {
            mainHandler.post {
                runCatching { failure.accept(IllegalStateException("页面已关闭")) }
            }
            return
        }
        val loader = VpmRuntime.loaderOf(moduleId)
        executor.execute {
            try {
                val value = if (loader != null) {
                    ModuleCalls.call(loader) { action.call() }
                } else {
                    action.call()
                }
                mainHandler.post {
                    if (!closed) runCatching { success.accept(value) }
                }
            } catch (error: Exception) {
                mainHandler.post {
                    if (!closed) runCatching { failure.accept(error) }
                }
            } catch (error: LinkageError) {
                mainHandler.post {
                    if (!closed) runCatching { failure.accept(error) }
                }
            }
        }
    }

    internal fun setVisible(value: Boolean) {
        visible = value
        if (!value) restoreSystemBars()
        val sessions = synchronized(slotSessions) { slotSessions.toList() }
        for (session in sessions) session.onParentVisibilityChanged()
    }

    internal fun close() {
        if (closed) return
        closed = true
        visible = false
        restoreSystemBars()
        val sessions = synchronized(slotSessions) {
            val copy = slotSessions.toList()
            slotSessions.clear()
            copy
        }
        for (session in sessions) runCatching { session.close() }
        val registrations = synchronized(closables) {
            val copy = closables.toList()
            closables.clear()
            copy
        }
        for (registration in registrations) runCatching { registration.close() }
        synchronized(insetsListeners) { insetsListeners.clear() }
        executor.shutdownNow()
    }
}

/** 音乐胶囊外观：布局请求转发给 UI 层小窗。 */
private object VpmMusicSurface : PlayerSurface {
    override fun available(): Boolean = VpmUiBridge.musicState.value.active

    override fun apply(layout: PlayerLayout): Boolean {
        VpmUiBridge.setMiniLayout(layout)
        return true
    }

    override fun reset() {
        VpmUiBridge.setMiniLayout(null)
    }

    override fun observe(listener: Consumer<PlayerSurface.Viewport>): AutoCloseable {
        runCatching { listener.accept(PlayerSurface.Viewport(0, 0, 0, false)) }
        return AutoCloseable {}
    }
}

/** NavigationHost：宿主入口 + 已启用模块 tabs，open 经桥或模块页分发。 */
internal class VpmNavigationHost(private val moduleId: String) : NavigationHost {

    private val hostEntries = listOf(
        "host.home" to "首页",
        "host.vod" to "点播",
        "host.live" to "直播",
        "host.search" to "搜索",
        "host.history" to "历史",
        "host.favorites" to "收藏",
        "host.settings" to "设置",
        "host.modules" to "扩展模块",
        "host.files" to "文件",
        "host.reset" to "原始首页",
        "host.exit" to "退出",
    )

    override fun entries(): List<NavigationEntry> {
        val current = VpmUiBridge.currentEntry()
        val result = mutableListOf<NavigationEntry>()
        for ((id, title) in hostEntries) {
            result.add(NavigationEntry(id, title, "", "", id == current))
        }
        for ((owner, tab) in VpmRuntime.moduleTabs()) {
            val id = "module:$owner:${tab.id}"
            result.add(NavigationEntry(id, tab.title, owner, tab.iconPath, id == current))
        }
        return result
    }

    override fun open(id: String) {
        if (id.startsWith("module:")) {
            val rest = id.removePrefix("module:")
            val owner = rest.substringBeforeLast(":")
            val tabId = rest.substringAfterLast(":")
            val tab = VpmRuntime.moduleTabs()
                .firstOrNull { it.first == owner && it.second.id == tabId }?.second
            if (tab != null) {
                VpmRuntime.openModulePage(
                    VpmRuntime.appContext(), owner, tab.route, "", null, sheet = false,
                )
                return
            }
        }
        VpmUiBridge.requestOpenEntry(id)
    }

    override fun openLive(group: String, channel: String) {
        VpmUiBridge.requestOpenLive(group, channel)
    }

    override fun showAll() {
        VpmUiBridge.requestShowAll()
    }

    override fun isDefaultHome(): Boolean = VpmRuntime.isDefaultHome(moduleId)

    override fun setDefaultHome(enabled: Boolean) {
        VpmRuntime.setDefaultHome(moduleId, enabled)
    }
}

/**
 * 内嵌模块页的一层：页面 + 其 PageHost + 根视图 + 路由键。
 * 页栈内每层独立 host（instanceId/selection/launch 各归各层），
 * 与独立页 VpmPageActivity 一层一个 host 同口径。
 */
internal class VpmStackEntry(
    val page: ModulePage,
    val host: VpmPageHost,
    val view: View,
    val route: String,
    val instanceId: String,
) {
    val key: String get() = route + '\n' + instanceId
}

/**
 * 内嵌模块页容器：attach/detach 驱动栈顶 onVisible/onHidden，
 * 模块停用/卸载或 Activity 销毁时逐层 destroy 并撤下视图。
 *
 * bottomTab 页签容器带页栈（[entryFactory] 非空）：模块内
 * openPage/openSheet 在当前页签内压栈切换内容，底栏常驻、
 * 不推独立全屏页；返回先问栈顶 page.onBack()（详情全屏先退
 * 全屏），再逐级弹栈，弹到根页后返回才离开模块。压栈时下层
 * onHidden（详情页内播放器停播），弹栈销毁栈顶（播放器释放）、
 * 下层 onVisible 复显原列表状态；切走底栏 tab 整栈 onHidden，
 * 切回原栈复显。非页签内嵌（插槽/皮肤首页）不带页栈，单页
 * 行为不变，openPage 仍走独立页。
 *
 * 顶部安全区归容器管（与独立页 VpmPageActivity 同口径）：非沉浸
 * （edgeToEdge=false）页面默认宿主已让开状态栏，safeInsets() 恒
 * 为空、页面自己不垫。独立页靠 Activity 根视图 setPadding 让位，
 * 内嵌页此前只把 inset 转发给 host、从不落 padding，底栏页签
 * （bottomTab 演员库）与皮肤首页的标题/按钮直接顶进状态栏
 * （2026-12-31 真机实报）。全高内嵌（底栏页签/皮肤首页）在此按
 * 系统实际 statusBars/displayCutout top inset 自适应下移，不写死
 * 高度；沉浸页仍全屏铺满、自己吃 safeInsets()；详情插槽内嵌在
 * 已让位的宿主页里，不再垫免双份。左右/底部由 tab 壳
 * （tabContentPadding/底栏留白）负责，此处只管顶部。
 */
internal class VpmEmbeddedPageView(
    private val activity: Activity,
    private val moduleId: String,
    rootPage: ModulePage,
    rootHost: VpmPageHost,
    content: View,
    private val fillHeight: Boolean,
    rootRoute: String = "",
    rootInstanceId: String = "",
    private val entryFactory: ((String, String, () -> Unit) -> VpmStackEntry?)? = null,
    private val onClosed: (() -> Unit)? = null,
) : FrameLayout(activity) {

    private val stack = VpmPageStack(
        VpmStackEntry(rootPage, rootHost, content, rootRoute, rootInstanceId),
    ) { it.key }

    /** 容器所属 Activity（页签容器缓存复用时核对，防跨 Activity 复用）。 */
    internal val ownerActivity: Activity get() = activity

    internal val isDestroyed: Boolean get() = destroyed

    /** 当前栈深（根页=1），诊断/测试口。 */
    internal val stackDepth: Int get() = stack.depth

    private var shown = false
    private var destroyed = false
    private var lastInsets = Rect()
    private val moduleListener = Runnable {
        if (!VpmRuntime.isModuleEnabled(moduleId)) close()
    }
    private var listenerRegistration: AutoCloseable? = null
    private val application: Application? = activity.application
    private val activityCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        override fun onActivityDestroyed(destroyed: Activity) {
            if (destroyed === this@VpmEmbeddedPageView.activity) close()
        }
    }

    /** 全高非沉浸内嵌页：容器吃状态栏高度，页面整行下移避开信号/电量区。 */
    private fun applyTopInset(): Boolean {
        val top = stack.top()
        return fillHeight && !top.host.isInlineSlot() && !top.host.edgeToEdgeEnabled
    }

    init {
        showEntry(stack.top())
        if (entryFactory != null) {
            stack.top().host.embeddedNavigator = { route, instanceId ->
                push(route, instanceId)
            }
        }
        listenerRegistration = VpmRuntime.addModuleListener(moduleListener)
        application?.registerActivityLifecycleCallbacks(activityCallbacks)
        addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                setShown(true)
                // Compose 祖先可能已消费 inset、派发不到 AndroidView 子树
                // （卓易通容器下更不能假设）：attach 时直接读 decor 的
                // rootWindowInsets 兜底，与 Compose statusBarsPadding 同源。
                applyTopInsetFromWindow()
                post { applyTopInsetFromWindow() }
                androidx.core.view.ViewCompat.requestApplyInsets(this@VpmEmbeddedPageView)
            }

            override fun onViewDetachedFromWindow(view: View) = setShown(false)
        })
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val safe = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout() or
                    androidx.core.view.WindowInsetsCompat.Type.ime()
            )
            lastInsets = Rect(safe.left, safe.top, safe.right, safe.bottom)
            // 栈内各层 host 同步 inset，弹栈复显的下层不吃旧值。
            for (entry in stack.entries()) entry.host.updateInsets(Rect(lastInsets))
            if (applyTopInset()) {
                val top = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.statusBars() or
                        androidx.core.view.WindowInsetsCompat.Type.displayCutout()
                ).top
                if (paddingTop != top) setPadding(0, top, 0, 0)
            } else if (paddingTop != 0) {
                setPadding(0, 0, 0, 0)
            }
            insets
        }
    }

    /** 把一层挂为当前显示层（摘旧层视图但保留其页面状态）。 */
    private fun showEntry(entry: VpmStackEntry) {
        removeAllViews()
        (entry.view.parent as? ViewGroup)?.removeView(entry.view)
        // 透明根视图的下钻页垫宿主背景，防透出下层/壁纸串页。
        if (entry.view.background == null && stack.depth > 1) {
            entry.view.setBackgroundColor(VpmColors.get(activity, "background"))
        }
        addView(
            entry.view,
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (fillHeight) ViewGroup.LayoutParams.MATCH_PARENT
                else ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        entry.host.updateInsets(Rect(lastInsets))
        if (applyTopInset()) {
            applyTopInsetFromWindow()
        } else if (paddingTop != 0) {
            setPadding(0, 0, 0, 0)
        }
    }

    /**
     * 页签内压栈下钻。建页失败返回 false，调用方回落独立页，
     * 不让下钻无反应。连点同一条目（栈顶同 route+instance）
     * 视为已处理，不叠相同页。
     */
    internal fun push(route: String, instanceId: String): Boolean {
        val factory = entryFactory ?: return false
        if (destroyed) return false
        if (Looper.myLooper() != Looper.getMainLooper()) {
            post { push(route, instanceId) }
            return true
        }
        if (stack.top().key == route + '\n' + instanceId) return true
        val entry = factory(route, instanceId) { popFromHost() } ?: return false
        val previous = stack.top()
        if (!stack.push(entry)) {
            // 理论上已被上方同 key 拦截；兜底释放刚建的层。
            entry.host.close()
            ModuleCalls.run(moduleId, "page.destroy") { entry.page.destroy() }
            return true
        }
        entry.host.embeddedNavigator = { nextRoute, nextInstance ->
            push(nextRoute, nextInstance)
        }
        hideKeyboardFrom(previous.view)
        if (shown) {
            previous.host.setVisible(false)
            ModuleCalls.run(moduleId, "page.onHidden") { previous.page.onHidden() }
        }
        showEntry(entry)
        if (shown) {
            entry.host.setVisible(true)
            ModuleCalls.run(moduleId, "page.onVisible") { entry.page.onVisible() }
        }
        return true
    }

    /** 页面自己调 host.back()：直接弹一层（根层走根返回动作）。 */
    private fun popFromHost() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            post { popFromHost() }
            return
        }
        pop()
    }

    /**
     * 系统返回分发（MobileRoot 在 bottomTab 页签时先问这里）：
     * 栈顶 onBack 消费（如详情退全屏）或成功弹一层返回 true；
     * 只剩根页且未消费返回 false，调用方离开模块回首页 tab。
     */
    internal fun handleBack(): Boolean {
        if (destroyed) return false
        val top = stack.top()
        var consumed = false
        ModuleCalls.run(moduleId, "page.onBack") { consumed = top.page.onBack() }
        if (consumed) return true
        return pop()
    }

    /** 离开一层时收键盘（搜索页返回列表不残留输入法）。 */
    private fun hideKeyboardFrom(view: View) {
        val focused = view.findFocus() ?: return
        focused.clearFocus()
        val imm = activity.getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(focused.windowToken, 0)
    }

    /** 弹栈顶并销毁（播放器随 destroy 释放），下层复显。 */
    private fun pop(): Boolean {
        val leaving = stack.pop() ?: return false
        hideKeyboardFrom(leaving.view)
        if (shown) {
            leaving.host.setVisible(false)
            ModuleCalls.run(moduleId, "page.onHidden") { leaving.page.onHidden() }
        }
        leaving.host.close()
        ModuleCalls.run(moduleId, "page.destroy") { leaving.page.destroy() }
        val current = stack.top()
        showEntry(current)
        if (shown) {
            current.host.setVisible(true)
            ModuleCalls.run(moduleId, "page.onVisible") { current.page.onVisible() }
        }
        return true
    }

    /** 页签容器复用时刷新根层返回动作。 */
    internal fun updateRootBackAction(action: () -> Unit) {
        stack.entries().firstOrNull()?.host?.updateBackAction(action)
    }

    /** 从 Activity 窗口根 inset 读状态栏/挖孔顶部高度并落 padding（幂等）。 */
    private fun applyTopInsetFromWindow() {
        if (!applyTopInset() || destroyed) return
        val decor = activity.window?.decorView ?: return
        val insets = androidx.core.view.ViewCompat.getRootWindowInsets(decor)
            ?: return
        val top = insets.getInsets(
            androidx.core.view.WindowInsetsCompat.Type.statusBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout()
        ).top
        if (paddingTop != top) setPadding(0, top, 0, 0)
    }

    private fun setShown(value: Boolean) {
        if (destroyed || shown == value) return
        shown = value
        val top = stack.top()
        top.host.setVisible(value)
        ModuleCalls.run(moduleId, if (value) "page.onVisible" else "page.onHidden") {
            if (value) top.page.onVisible() else top.page.onHidden()
        }
    }

    fun close() {
        if (destroyed) return
        destroyed = true
        val entries = stack.drainTopDown()
        entries.forEachIndexed { index, entry ->
            if (shown && index == 0) {
                ModuleCalls.run(moduleId, "page.onHidden") { entry.page.onHidden() }
            }
            entry.host.close()
            ModuleCalls.run(moduleId, "page.destroy") { entry.page.destroy() }
        }
        shown = false
        listenerRegistration?.let { runCatching { it.close() } }
        listenerRegistration = null
        application?.unregisterActivityLifecycleCallbacks(activityCallbacks)
        removeAllViews()
        (parent as? ViewGroup)?.removeView(this)
        onClosed?.invoke()
    }
}
