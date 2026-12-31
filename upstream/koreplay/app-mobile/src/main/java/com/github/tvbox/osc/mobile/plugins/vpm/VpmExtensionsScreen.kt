package com.github.tvbox.osc.mobile.plugins.vpm

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.tvbox.osc.mobile.data.ApiConfigViewModel
import com.github.tvbox.osc.mobile.data.LocalScriptSourceStore
import com.github.tvbox.osc.mobile.plugins.PluginCard
import com.github.tvbox.osc.mobile.plugins.PluginEmptyState
import com.github.tvbox.osc.mobile.plugins.PluginGlyph
import com.github.tvbox.osc.mobile.plugins.PluginPageHeader
import com.github.tvbox.osc.mobile.ui.local.rememberLocalScriptMultiPicker
import com.github.tvbox.osc.mobile.ui.theme.themedShape

/**
 * 底部导航固定「扩展」tab 的列表页：全部可用 VPM 模块集中在这里，
 * 不再每个模块在底栏占一个按钮。模块三列网格紧凑显示（一排三个，
 * 图标+名称+版本），点击打开其页面（与原模块 tab 相同的
 * openModulePage 路径），长按模块多入口时选入口；「管理模块」内嵌
 * 现有 VpmManagerScreen，可返回列表。
 *
 * 网格首格是「导入 py 源」：选 .py 蜘蛛源文件（同链也认 .js）走
 * LocalScriptSourceStore 登记进聚合「自定义站源」并激活，导入后
 * 在首页/频道按站源使用；已导入的 py 源在本页下方列出可删除，
 * 同一文件重复导入按来源身份替换不重复登记。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VpmExtensionsScreen() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val modules by VpmRuntime.modules.collectAsStateWithLifecycle()
    var showManager by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var tabChooser by remember { mutableStateOf<VpmModuleInfo?>(null) }
    var deletingPy by remember { mutableStateOf<LocalScriptSourceStore.Record?>(null) }
    var pyRevision by remember { mutableIntStateOf(0) }
    val apiVm: ApiConfigViewModel = viewModel()

    if (showManager) {
        VpmManagerScreen(onBack = { showManager = false })
        return
    }

    val available = modules.filter { it.enabled && it.hasEntry }
    // 模块声明的 tab 路由（原底栏入口），按模块分组供列表打开。
    val tabsByModule = remember(available) {
        runCatching { VpmRuntime.moduleTabs() }.getOrDefault(emptyList())
            .groupBy({ it.first }, { it.second })
    }
    val pySources = remember(pyRevision) {
        runCatching { LocalScriptSourceStore.records().filter { it.type == "py" } }
            .getOrDefault(emptyList())
    }

    fun openRoute(module: VpmModuleInfo, route: String) {
        runCatching {
            VpmRuntime.openModulePage(context, module.id, route)
        }.onFailure { message = "打开失败：${it.message ?: it.javaClass.simpleName}" }
    }

    fun openModule(module: VpmModuleInfo) {
        val route = tabsByModule[module.id]?.firstOrNull()?.route
            ?: module.desktopRoute.ifBlank { module.homeRoute }
        when {
            route.isNotBlank() -> openRoute(module, route)
            !VpmRuntime.openModuleSettings(context, module.id) ->
                message = "该模块没有可打开的页面"
        }
    }

    val pickPySources = rememberLocalScriptMultiPicker { uris ->
        val activity = context as? Activity
        if (activity == null) {
            message = "当前页面无法打开文件选择"
            return@rememberLocalScriptMultiPicker
        }
        apiVm.importLocalScripts(activity, uris) { count ->
            pyRevision++
            Toast.makeText(
                context,
                if (count > 0) {
                    "已导入 $count 个 py 源，已切换到自定义站源"
                } else {
                    "未找到可导入的 .py 文件"
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            PluginPageHeader(
                title = "扩展",
                subtitle = buildString {
                    append(if (available.isEmpty()) "VPM 模块" else "VPM 模块 · ${available.size} 个可用")
                    if (pySources.isNotEmpty()) append(" · py 源 ${pySources.size} 个")
                },
                onBack = null,
            ) {
                TextButton(onClick = { showManager = true }) {
                    Text(
                        "管理模块",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.primary,
                    )
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "import-py") {
                    ExtensionGridTile(
                        title = "导入 py 源",
                        subtitle = ".py 蜘蛛源",
                        onClick = pickPySources,
                    ) {
                        PluginGlyph(
                            Icons.Rounded.Add,
                            colors.primary,
                            size = 42.dp,
                            radius = 12.dp,
                        )
                    }
                }
                items(available, key = { it.id }) { module ->
                    val tabs = tabsByModule[module.id].orEmpty()
                    ExtensionGridTile(
                        title = module.name,
                        subtitle = "v${module.version}",
                        onClick = { openModule(module) },
                        onLongClick = if (tabs.size > 1) {
                            { tabChooser = module }
                        } else {
                            null
                        },
                    ) {
                        VpmModuleIcon(module)
                    }
                }
                if (available.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "empty-modules") {
                        PluginCard(Modifier.fillMaxWidth(), radius = 18.dp) {
                            PluginEmptyState(
                                icon = Icons.Rounded.Extension,
                                title = "暂无可用模块",
                                message = "安装并启用 VPM 模块后会显示在这里，也可以先导入 py 源使用。",
                            )
                        }
                    }
                }
                if (pySources.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "py-header") {
                        Text(
                            "已导入 py 源 · ${pySources.size} 个",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(
                        pySources,
                        key = { "py:${it.id}" },
                        span = { GridItemSpan(maxLineSpan) },
                    ) { record ->
                        PluginCard(Modifier.fillMaxWidth(), radius = 14.dp) {
                            Row(
                                Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        pyDisplayName(record.name),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "自定义站源 · 首页/频道可用",
                                        fontSize = 12.sp,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(onClick = { deletingPy = record }) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = "删除${record.name}",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                message?.let { text ->
                    item(span = { GridItemSpan(maxLineSpan) }, key = "message") {
                        Text(
                            text,
                            fontSize = 13.sp,
                            color = colors.error,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }

    tabChooser?.let { module ->
        val tabs = tabsByModule[module.id].orEmpty()
        AlertDialog(
            onDismissRequest = { tabChooser = null },
            title = { Text(module.name) },
            text = {
                Column {
                    tabs.forEach { tab ->
                        TextButton(
                            onClick = {
                                tabChooser = null
                                openRoute(module, tab.route)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(tab.title, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { tabChooser = null }) { Text("取消") }
            },
        )
    }

    deletingPy?.let { record ->
        AlertDialog(
            onDismissRequest = { deletingPy = null },
            title = { Text("删除 py 源") },
            text = { Text("删除「${record.name}」后，自定义站源里不再有这个站。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingPy = null
                        val activity = context as? Activity
                        if (activity == null) {
                            message = "当前页面无法删除"
                        } else {
                            apiVm.deleteCustomSource(activity, record.id) { ok ->
                                pyRevision++
                                Toast.makeText(
                                    context,
                                    if (ok) "已删除 ${record.name}" else "删除失败",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                ) {
                    Text("删除", color = colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingPy = null }) { Text("取消") }
            },
        )
    }
}

/** 扩展页三列网格的紧凑卡：图标在上、名称居中两行、版本一行。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExtensionGridTile(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    icon: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            .height(118.dp)
            .clip(themedShape(18.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Surface(
            Modifier.fillMaxSize(),
            shape = themedShape(18.dp),
            color = colors.surfaceContainer,
        ) {
            Column(
                Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                icon()
                Spacer(Modifier.height(8.dp))
                Text(
                    title,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 成人 py 源显示名前缀 🔞（已带不重复加），只影响本页显示不改登记名。 */
private fun pyDisplayName(name: String): String {
    val trimmed = name.trim()
    if (trimmed.startsWith("🔞")) return trimmed
    val adult = trimmed.contains("成人") || trimmed.contains("[18") ||
        trimmed.contains("18+") || trimmed.contains("🔞")
    return if (adult) "🔞$trimmed" else trimmed
}
