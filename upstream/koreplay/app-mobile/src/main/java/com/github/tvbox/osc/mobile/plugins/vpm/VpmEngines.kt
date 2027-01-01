package com.github.tvbox.osc.mobile.plugins.vpm

import com.fongmi.vodplus.module.CrawlerEngine
import com.fongmi.vodplus.module.ModuleSource
import com.fongmi.vodplus.module.SourceRequest
import com.github.catvod.crawler.Spider
import com.github.catvod.crawler.SpiderApi
import com.github.tvbox.osc.api.ApiConfig
import com.github.tvbox.osc.base.App
import com.github.tvbox.osc.bean.SourceBean

/**
 * VPM 内容源引擎分发（第二批 2a）。
 *
 * 经 core 的 [ApiConfig.ModuleEngineBridge] 反向桥接接入：
 * 配置加载时先问各已启用模块 normalizeConfig，站源创建时按模块顺序
 * supports→create，返回 null 继续后续模块与内置 js/py/jar 加载器。
 * 模块异常只记日志环，不拖垮宿主主流程、不为缺失引擎弹窗。
 */
internal object VpmEngines : ApiConfig.ModuleEngineBridge {

    /** 已登记的代理引擎（protocol 分发在第三批接管，此处先登记备查）。 */
    private val proxyEngines = LinkedHashMap<String, CrawlerEngine>()

    fun register() {
        ApiConfig.get().setModuleEngineBridge(this)
    }

    override fun findModuleSource(key: String): SourceBean? = VpmRuntime.registeredSource(key)

    private val normalizing = ThreadLocal.withInitial { false }

    override fun normalizeConfig(content: String, sourceUrl: String): String? {
        if (normalizing.get()) return null
        normalizing.set(true)
        try {
            return normalizeInner(content, sourceUrl)
        } finally {
            normalizing.set(false)
        }
    }

    private fun normalizeInner(content: String, sourceUrl: String): String? {
        for ((id, engine, loader) in VpmRuntime.engineSnapshot()) {
            val normalized: String? = runCatching {
                ModuleCalls.call(loader) { engine.normalizeConfig(content, sourceUrl) }
            }.onFailure { VpmRuntime.log(id, "normalizeConfig 异常：${it.javaClass.simpleName}") }
                .getOrNull()
            if (!normalized.isNullOrBlank()) return normalized
        }
        return null
    }

    override fun createSpider(sourceBean: SourceBean): Spider? {
        // 媒体推送合成站源优先于模块引擎分发。
        VpmMedia.spiderFor(sourceBean)?.let { return it }
        // 911爆料整站停写：身份命中直接不创建、不登记，其余站源照常。
        if (isBlockedSource(sourceBean)) {
            VpmRuntime.log("keyun-guard", "已拦截停写站源登记")
            return null
        }
        val request = SourceRequest(
            sourceBean.key,
            sourceBean.api,
            sourceBean.ext,
            sourceBean.jar,
            languageOf(sourceBean),
        )
        if (sourceBean.key.startsWith("module:")) {
            val moduleId = sourceBean.key.removePrefix("module:").substringBefore(':')
            val record = VpmRuntime.recordFor(moduleId)
            if (record != null && record.enabled) {
                val created = runCatching {
                    val pair = VpmRuntime.engineOf(moduleId) ?: return@runCatching null
                    ModuleCalls.call<Spider?>(pair.second) { pair.first.create(request) }
                }.onFailure { VpmRuntime.log(moduleId, "module source create 异常：${it.javaClass.simpleName}") }
                    .getOrNull()
                if (created != null) {
                    created.siteKey = sourceBean.key
                    runCatching {
                        created.initApi(SpiderApi())
                        created.init(App.getInstance(), sourceBean.ext)
                    }
                    return created
                }
            }
        }
        for ((id, engine, loader) in VpmRuntime.enabledEngines()) {
            val supported = runCatching {
                ModuleCalls.call<Boolean>(loader) { engine.supports(request) == true }
            }.onFailure { VpmRuntime.log(id, "supports 异常：${it.javaClass.simpleName}") }
                .getOrDefault(false)
            if (!supported) continue
            val spider = runCatching {
                ModuleCalls.call<Spider?>(loader) { engine.create(request) }
            }.onFailure { VpmRuntime.log(id, "create 异常：${it.javaClass.simpleName}") }
                .getOrNull() ?: continue
            spider.siteKey = sourceBean.key
            runCatching {
                spider.initApi(SpiderApi())
                spider.init(App.getInstance(), sourceBean.ext)
            }.onFailure { VpmRuntime.log(id, "Spider init 异常：${it.javaClass.simpleName}") }
            return spider
        }
        return null
    }

    override fun clearEngines() {
        for ((id, engine, loader) in VpmRuntime.engineSnapshot()) {
            runCatching { ModuleCalls.call(loader) { engine.clear() } }
                .onFailure { VpmRuntime.log(id, "engine clear 异常：${it.javaClass.simpleName}") }
        }
        synchronized(proxyEngines) { proxyEngines.clear() }
    }

    override fun loadModuleConfig(apiUrl: String): String? = VpmConfigStore.load(apiUrl)

    /**
     * 本地流代理分发：protocol 为 /proxy 的 do 参数。按已启用模块顺序
     * 调用 engine.proxy，返回 null 继续后续模块与宿主 jar 链路；
     * 参数只透传不落日志（可能含播放地址与令牌）。
     */
    override fun proxyLocal(protocol: String, param: MutableMap<String, String>): Array<Any?>? {
        for ((id, engine, loader) in VpmRuntime.enabledEngines()) {
            val result = runCatching {
                ModuleCalls.call(loader) { engine.proxy(protocol, param) }
            }.onFailure { VpmRuntime.log(id, "engine proxy 异常：${it.javaClass.simpleName}") }
                .getOrNull()
            if (result != null) return result
        }
        return null
    }

    /** 停用/卸载时释放单个模块的引擎实例。 */
    fun releaseModule(moduleId: String) {
        val (engine, loader) = VpmRuntime.engineOf(moduleId) ?: return
        runCatching { ModuleCalls.call(loader) { engine.clear() } }
            .onFailure { VpmRuntime.log(moduleId, "engine clear 异常：${it.javaClass.simpleName}") }
        synchronized(proxyEngines) { proxyEngines.remove(moduleId) }
    }

    /** 站源被移除/换配置时按 key 释放。 */
    fun releaseKey(key: String) {
        for ((id, engine, loader) in VpmRuntime.loadedEngines()) {
            runCatching { ModuleCalls.call(loader) { engine.release(key) } }
                .onFailure { VpmRuntime.log(id, "engine release 异常：${it.javaClass.simpleName}") }
        }
    }

    /** 登记可提供 proxy() 的引擎；实际代理接管在第三批。 */
    fun noteProxyEngine(moduleId: String, engine: CrawlerEngine) {
        synchronized(proxyEngines) { proxyEngines[moduleId] = engine }
    }

    fun proxyEngineIds(): List<String> = synchronized(proxyEngines) { proxyEngines.keys.toList() }

    /**
     * 语言标记：js/py 之外补客运站四引擎。
     * api 本身是语言名（guo/iduanju/hghubx/hpp）或 ext 是对应包文本时认领，
     * i短剧与 HGhubX 按 manifest.id 前缀分工，避免双登记抢源。
     */
    private fun languageOf(sourceBean: SourceBean): String {
        val api = sourceBean.api.orEmpty().trim().lowercase()
        val ext = sourceBean.ext.orEmpty().trim()
        when {
            sourceBean.key.startsWith("module:com.keyun.engine.guo:") -> return "guo"
            sourceBean.key.startsWith("module:com.keyun.engine.iduanju:") -> return "iduanju"
            sourceBean.key.startsWith("module:com.keyun.engine.hghubx:") -> return "hghubx"
            api == "guo" || api.endsWith(".guo") -> return "guo"
            api == "iduanju" || api.endsWith(".iduanju") -> return "iduanju"
            api == "hghubx" || api.endsWith(".hghubx") -> return "hghubx"
            api == "hpp" || api.endsWith(".hpp") -> return "hpp"
            ext.startsWith("hghubx-src://") -> return "hghubx"
        }
        if (ext.startsWith("{")) {
            val obj = runCatching { org.json.JSONObject(ext) }.getOrNull()
            if (obj != null) {
                if (obj.optBoolean("guoWrapper", false) && obj.has("code")) return "guo"
                val manifest = obj.optJSONObject("manifest")
                val manifestId = manifest?.optString("id").orEmpty()
                if (manifestId.startsWith("com.iduanju.")) return "iduanju"
                if (manifest != null && obj.has("code")) return "hghubx"
            }
        }
        if (ext.contains("__hppMeta") || ext.contains("__hppFactory") ||
            (ext.contains("export const meta") && ext.contains("export default"))
        ) return "hpp"
        return when {
            api.contains(".js") -> "js"
            api.contains(".py") -> "py"
            else -> ""
        }
    }

    /** 911爆料身份守卫：key/api/name 或包内 manifest.id/name/hosts 命中即停写。 */
    private fun isBlockedSource(sourceBean: SourceBean): Boolean {
        fun blocked(value: String?): Boolean {
            val normalized = value.orEmpty().lowercase().replace(Regex("[\\s_\\-./:]+"), "")
            return normalized.contains("911爆料") || normalized.contains("爆料911") ||
                normalized == "911" || normalized.contains("911baoliao")
        }
        if (blocked(sourceBean.key) || blocked(sourceBean.api) || blocked(sourceBean.name)) return true
        val ext = sourceBean.ext.orEmpty().trim()
        if (!ext.startsWith("{")) return false
        val obj = runCatching { org.json.JSONObject(ext) }.getOrNull() ?: return false
        val manifest = obj.optJSONObject("manifest")
        if (manifest != null && (blocked(manifest.optString("id")) || blocked(manifest.optString("name")))) return true
        return blocked(obj.optString("id")) || blocked(obj.optString("name")) ||
            blocked(obj.optString("moduleId")) || blocked(obj.optString("moduleName")) ||
            blocked(obj.opt("hosts")?.toString())
    }

    /** ModuleSource 落到现有站源体系的稳定 key。 */
    fun sourceKey(source: ModuleSource): String =
        "module:${source.moduleId}:${source.instanceId}"

    fun sourceKeyPrefix(moduleId: String): String = "module:$moduleId:"

    private fun sanitize(value: String): String =
        value.replace(Regex("[^A-Za-z0-9_]"), "_")

    fun toSourceBean(source: ModuleSource): SourceBean = SourceBean().apply {
        key = sourceKey(source)
        name = source.name.ifBlank { source.instanceId }
        api = source.api
        ext = source.extension
        type = 3
        setSearchable(1)
        setQuickSearch(1)
        setFilterable(1)
        setChangeable(1)
    }
}
