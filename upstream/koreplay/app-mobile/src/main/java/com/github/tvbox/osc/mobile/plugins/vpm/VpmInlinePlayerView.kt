package com.github.tvbox.osc.mobile.plugins.vpm

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.util.function.Consumer

/**
 * 插件页内播放器（宿主侧）：VPM 插件详情页内嵌播放，不跳宿主播放器页、
 * 不关插件页。演员库作品详情海报区即播放区走这里。
 *
 * 插件 SDK（module-sdk.jar）没有页内播放口，插件经父类加载器反射
 * 实例化本类（公开构造与公开方法即契约，不要改名）：
 * - [setEventListener] 收 JSON 事件字符串：
 *   {"type":"line","index":0,"label":"MissAV"} 切线/起播
 *   {"type":"playing","index":0} 真出画开始播
 *   {"type":"error","index":0,"message":"中文原因"} 全部线路失败
 *   {"type":"ended","index":0} 播完
 * - [setLines] 传线路 JSON 数组 [{"label","url","headers":{}}] 与起播下标
 * - [playLine] 页内切单条线路；[stopPlayback]/[releasePlayer] 返回/销毁停播
 * - [exitFullscreenIfNeeded] 全屏时先退全屏（插件 onBack 先问它）
 *
 * 内核复用宿主现行 media3 ExoPlayer（与点播/听书同一套），带线路
 * headers、失败自动换下一条、PlayerView 控制器给播放/暂停/进度/全屏。
 */
class VpmInlinePlayerView(context: Context) : FrameLayout(context) {

    private data class Line(
        val label: String,
        val url: String,
        val headers: Map<String, String>,
    )

    private val playerView = PlayerView(context).apply {
        useController = true
        controllerShowTimeoutMs = 3500
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        setBackgroundColor(Color.BLACK)
    }
    private val lineBadge = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 12f
        setPadding(dp(10), dp(4), dp(10), dp(4))
        setBackgroundColor(0x66000000)
        visibility = View.GONE
    }

    private var player: ExoPlayer? = null
    private var lines: List<Line> = emptyList()
    private var currentIndex = -1
    private var title: String = ""
    private var listener: Consumer<String>? = null
    private var released = false

    private var fullscreen = false
    private var savedParent: ViewGroup? = null
    private var savedIndex = -1
    private var savedParams: ViewGroup.LayoutParams? = null
    private var savedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    init {
        setBackgroundColor(Color.BLACK)
        keepScreenOn = true
        addView(
            playerView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(
            lineBadge,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = dp(8)
                leftMargin = dp(8)
            },
        )
        playerView.setFullscreenButtonClickListener { wantFullscreen ->
            if (wantFullscreen) enterFullscreen() else exitFullscreen()
        }
    }

    fun setEventListener(listener: Consumer<String>?) {
        this.listener = listener
    }

    /** 设置全部线路并从 [startIndex] 起播。JSON 解析失败明示事件不静默。 */
    fun setLines(linesJson: String, startIndex: Int, title: String) {
        this.title = title
        val parsed = runCatching {
            val array = JSONArray(linesJson)
            List(array.length()) { i ->
                val item = array.getJSONObject(i)
                val headers = mutableMapOf<String, String>()
                item.optJSONObject("headers")?.let { obj ->
                    obj.keys().forEach { key -> headers[key] = obj.optString(key) }
                }
                Line(
                    label = item.optString("label", "线路" + (i + 1)),
                    url = item.optString("url"),
                    headers = headers,
                )
            }.filter { it.url.isNotBlank() }
        }.getOrElse { error ->
            emit("error", -1, "播放失败：线路数据损坏（${error.javaClass.simpleName}）")
            return
        }
        if (parsed.isEmpty()) {
            emit("error", -1, "播放失败：没有可播线路")
            return
        }
        lines = parsed
        playLine(startIndex.coerceIn(0, parsed.lastIndex))
    }

    /** 页内切到第 [index] 条线路真播。 */
    fun playLine(index: Int) {
        if (released || index !in lines.indices) return
        currentIndex = index
        val line = lines[index]
        lineBadge.text = "线路 ${index + 1}/${lines.size} · ${line.label}"
        lineBadge.visibility = View.VISIBLE
        emit("line", index, line.label)
        val exo = ensurePlayer()
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        if (line.headers.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(line.headers)
            line.headers.entries
                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                ?.let { httpFactory.setUserAgent(it.value) }
        }
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(line.url))
            .setMediaId("vpm-inline-$index")
            .build()
        val source = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(httpFactory)
            .createMediaSource(mediaItem)
        exo.setMediaSource(source)
        exo.prepare()
        exo.playWhenReady = true
    }

    fun togglePlay() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause() else exo.play()
    }

    /** 返回/离开页面停播（保留线路，可再点播）。 */
    fun stopPlayback() {
        player?.let {
            it.playWhenReady = false
            it.stop()
        }
        if (fullscreen) exitFullscreen()
    }

    /** 页面销毁彻底释放。 */
    fun releasePlayer() {
        released = true
        if (fullscreen) exitFullscreen()
        playerView.player = null
        player?.release()
        player = null
        listener = null
    }

    /** 全屏中返回键先退全屏。返回 true 表示已消费这次返回。 */
    fun exitFullscreenIfNeeded(): Boolean {
        if (!fullscreen) return false
        exitFullscreen()
        return true
    }

    fun isFullscreen(): Boolean = fullscreen

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        // 与宿主播放内核同口径：ffmpeg 扩展解码开（默认 OFF 会少解很多音轨），
        // 建播放器时把 TCCL 切到宿主类加载器，保证扩展渲染器能被发现
        val thread = Thread.currentThread()
        val previousLoader = thread.contextClassLoader
        thread.contextClassLoader = VpmInlinePlayerView::class.java.classLoader
        val exo = try {
            ExoPlayer.Builder(context.applicationContext)
                .setRenderersFactory(
                    DefaultRenderersFactory(context.applicationContext)
                        .setExtensionRendererMode(
                            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                        )
                )
                .build()
        } finally {
            thread.contextClassLoader = previousLoader
        }.apply {
            setHandleAudioBecomingNoisy(true)
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) emit("playing", currentIndex, title)
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) {
                        emit("ended", currentIndex, title)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    val failed = currentIndex
                    val label = lines.getOrNull(failed)?.label ?: "线路"
                    if (failed in 0 until lines.lastIndex) {
                        // 失败自动换下一条，页内续播不退回列表
                        lineBadge.text = "$label 播放失败，自动换下一条…"
                        playLine(failed + 1)
                    } else {
                        emit(
                            "error", failed,
                            "播放失败：全部 ${lines.size} 条线路都播不了" +
                                "（${error.errorCodeName}），请补链或换一部",
                        )
                    }
                }
            })
        }
        player = exo
        playerView.player = exo
        return exo
    }

    private fun enterFullscreen() {
        if (fullscreen) return
        val activity = findActivity() ?: return
        val parent = parent as? ViewGroup ?: return
        savedParent = parent
        savedIndex = parent.indexOfChild(this)
        savedParams = layoutParams
        savedOrientation = activity.requestedOrientation
        parent.removeView(this)
        activity.window.decorView.let { decor ->
            (decor as ViewGroup).addView(
                this,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        fullscreen = true
    }

    private fun exitFullscreen() {
        if (!fullscreen) return
        fullscreen = false
        val activity = findActivity()
        (parent as? ViewGroup)?.removeView(this)
        val target = savedParent
        if (target != null) {
            val index = savedIndex.coerceIn(0, target.childCount)
            target.addView(this, index, savedParams)
        }
        activity?.requestedOrientation = savedOrientation
        savedParent = null
        savedParams = null
    }

    private fun findActivity(): Activity? {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    private fun emit(type: String, index: Int, message: String) {
        val event = JSONObject()
            .put("type", type)
            .put("index", index)
            .put("message", message)
            .toString()
        runCatching { listener?.accept(event) }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
