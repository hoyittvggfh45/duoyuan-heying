package com.github.tvbox.osc.mobile.plugins.vpm

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.tvbox.osc.mobile.ui.theme.KoreplayTheme
import com.github.tvbox.osc.mobile.ui.theme.ThemeState

/**
 * .vpm 文件打开/分享入口：文件管理器点开或其它应用分享 .vpm 时，
 * 直接进入模块管理页的验签与信任确认流程，不静默安装。
 * 深链安装（koreplay://vpm/install?url=...）也落到这里，先弹来源确认再下载。
 */
class VpmInstallActivity : ComponentActivity(), me.jessyan.autosize.internal.CancelAdapt {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showManager(extractUri(intent))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showManager(extractUri(intent))
    }

    private fun showManager(uri: Uri?) {
        val installLink = intent?.getStringExtra(EXTRA_INSTALL_URL)?.let { url ->
            VpmInstallLink(url, intent?.getStringExtra(EXTRA_INSTALL_SHA256))
        }
        setContent {
            val config by ThemeState.config.collectAsStateWithLifecycle()
            KoreplayTheme(config) {
                VpmManagerScreen(
                    onBack = { finish() },
                    initialUri = uri,
                    initialInstallLink = installLink,
                )
            }
        }
    }

    companion object {
        private const val EXTRA_INSTALL_URL = "vpm_install_url"
        private const val EXTRA_INSTALL_SHA256 = "vpm_install_sha256"

        /** 深链安装入口：[link] 已由 [VpmDeepLink.parse] 校验。 */
        internal fun intent(context: android.content.Context, link: VpmInstallLink): Intent =
            Intent(context, VpmInstallActivity::class.java)
                .putExtra(EXTRA_INSTALL_URL, link.url)
                .putExtra(EXTRA_INSTALL_SHA256, link.sha256)
    }

    private fun extractUri(intent: Intent?): Uri? {
        if (intent == null) return null
        intent.data?.let { return it }
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }
    }
}
