# 鲸落影视（WhaleFall）

鲸落影视是基于 [Koreplay](https://github.com/ingriddaleusag-dotcom/Koreplay)
的修改版，按 GNU Affero General Public License v3.0 分发，许可证全文见
[LICENSE](LICENSE)，上游与第三方来源声明见 [NOTICE](NOTICE)。
本项目不是 Koreplay 官方发行版，与上游作者无隶属关系。

## 与上游的改动

- 更名为鲸落影视，替换应用图标，applicationId 改为 `com.hjdhnx.whalefall`，
  深链 scheme 与原版同为 `koreplay`（旧 `whalefall` scheme 兼容接收），
  可与官方版共存安装，但点 `koreplay://` 链接时系统可能弹选择框。
  支持深链安装 VPM 模块：
  `koreplay://vpm/install?url=<URL 编码的 .vpm 直链>[&sha256=<校验值>]`，
  落地先弹来源确认，下载后验签并展示发布者指纹，不静默安装。
- Android 仅打包 arm64-v8a。
- ui、media3、java、quickjs、python 插件作为 seed 包内置于 APK，
  首启经原有校验流程预装；其余插件由本仓库 Release 提供。
- 构建走本仓库 GitHub CI（`.github/workflows/fork-arm64.yml`），
  使用独立签名；官方插件市场与官方签名插件不兼容。
- Trakt 不内置官方 Client ID，请在设置中填自己的 Trakt 应用。
- 官方市场独有的 `ssh`（SSH 管理）与 `webpages`（网页）扩展源码移植自
  [koreplay-plugin-sdk](https://github.com/ingriddaleusag-dotcom/koreplay-plugin-sdk)
  `plugins/`（AGPL-3.0），落到 `ext/ssh`、`ext/webpages` 与本体同批构建封包，
  不内置、经自有插件市场（hjdhnx/JLPlay-market）分发；ssh 的 JSch 传输层
  构建材料在 `tools/ssh-ext/`，终端页生成物为 `ext/ssh/TerminalPageData.kt`。
- 插件市场默认订阅源内置为自有市场
  `https://raw.githubusercontent.com/hjdhnx/JLPlay-market/main/market/catalog.json`
  （未内置插件与本体同批构建、同一正式签名）；用户自设或清空市场源时以用户设置为准。

对应源码即本仓库 `main` 分支。

## VodPlus VPM 模块系统（第一批：核心运行时）

鲸落影视并行接入 VodPlus VPM 扩展运行环境（SDK 12，兼容 SDK 3–12），
与自有 koreplugin 插件系统互不影响：

- 宿主打包 `app-mobile/libs/module-sdk.jar`（VodPlus module SDK，
  GNU GPL v3.0 授权），混淆保留规则并入 `app-mobile/proguard-rules.pro`。
- 运行时代码位于 `plugins/vpm` 包：安装验签（RSA 清单签名 + 逐文件
  SHA-256）、首次信任确认、同 ID 同发布者或发布者迁移凭证、拒绝降级、
  staging 原子切换、启用/停用/卸载（保留数据）、每模块数据/缓存/偏好隔离、
  生命周期派发（attach/onInstall/onUpdate/onEnable/onHostReady/前后台/
  trim memory/onDisable/onUninstall/close）、托管任务与网络事件。
- `supports()` 本批只声明已实现能力：`lifecycle`、`lifecycle.visibility`、
  `tasks`、`network.events`。内容源分发、详情插槽、皮肤、代理/VPN、
  完整 PageHost 在后续批次接入，未实现能力不声明。
- sample/porting 参考实现移植时改包名为
  `com.github.tvbox.osc.mobile.plugins.vpm`，类加载共享名单中的原宿主包
  前缀改为鲸落影视 VPM 宿主包；模块子进程槽位（ModuleProcessSlot）
  本批未接入，相关意图改写已移除。

## VodPlus VPM 模块系统（第二批 2a：内容源与配置）

- 内容源引擎分发：core `ApiConfig` 新增 `ModuleEngineBridge` 反向桥接
  （沿用 NodeSpiderFactory 模式），`getCSP` 顺序为 Node 源 → VPM 模块
  （supports→create，返回 null 继续）→ 内置 js/py/jar；配置加载
  `parseJson` 前经模块 `normalizeConfig` 归一化；换配置清引擎、
  停用/卸载释放引擎与站源。模块异常只记日志环，不弹窗、不拖垮主流程。
  `proxy()` 引擎先登记，代理接管在第三批。
- 账号站源：`registerSource` 真实落到现有站源体系（key 为
  `vpm_<模块ID>_<实例ID>`，与配置站源合并展示/搜索，配置切换不清掉，
  停用/卸载移除）；独占配置地址 `vpm://模块ID/vod` 由 core 加载时
  经桥接读回落盘内容。
- CatalogHost：sites/home/category/search/detail/recommend 映射现有
  Spider（type 3/Node/VPM）与 type 0 XML / type 1 JSON 站源请求，
  字段按 SDK 10 文档适配；liveGroups/programs/liveLines 映射直播
  分组、EPG 与直播配置列表；history/favorites 映射 Room 历史与收藏。
- ConfigHost：snapshot 与 saveConfig/selectConfig/deleteConfig/
  selectSite/selectVodLine/selectLiveLine/selectParse/selectWallpaper/
  refreshWallpaper/saveLocal/selectLocal/resetLocal 共 12 个动作映射
  接口列表、直播配置、壁纸与本地配置目录；activateAsset/activateJson
  512 KB 上限、记录原选择，停用/卸载/restorePrevious 仅在仍使用
  模块配置时恢复。
- SettingsHost：白名单设置注册表（快速搜索、首页推荐、默认播放器、
  搜索展示、弹幕、历史合并、自动换线）映射现有 Hawk 设置；
  theme/applyTheme/resetTheme 走现有 ThemeState 主题编解码。
- FontHost：用户导入字体存宿主、字体包与模块声明字体从签名清单
  fonts 读取，apply 经 `ui/theme/ModuleFontState` 应用到全局
  Compose 排版，模块停用/卸载时若当前字体来自该模块自动恢复默认。
- `supports()` 新增声明：`catalog`、`catalog.live`、`history`、
  `favorites`、`settings`、`config`、`config.module`、`theme`、`fonts`
  （连同第一批四项）。详情插槽、皮肤、代理/VPN、内容处理器仍未声明。

## VodPlus VPM 模块系统（第二批 2b：详情插槽、播放器、页面与皮肤）

- 详情插槽：14 个标准位置全部落点（toolbar/title/description/
  comment/media/episodes 前后、related 推荐与页签、detail.bottom、
  detail.content 整区替换），legacy DetailProvider 与 SDK 12
  presentations（inline/sheet/page）双路；selection 只含展示字段与
  线路/集名（≤65536 字符，无播放地址/凭据），祖先路径防递归、
  层级上限 3，模块停用/换片/关详情自动释放。manageDetailSlots 时
  皮肤自行布局，宿主不再叠加原生评论行与推荐页签，失败回退原生详情。
- PageHost 全量：openPage/openSheet（底部面板高度规则）/openDetail/
  play/playTrailer/openContent/openMedia、工具栏（showHostToolbar）、
  edgeToEdge 与 safeInsets、systemBars 申请恢复、themeColors
  （inheritHostTheme 规则）、widgets 控件库、dialogs/dialogs.catalog/
  dialogs.detail 宿主面板、navigation entries/showAll、events 事件
  订阅、artwork 取色、桌面快捷方式与「原始首页」动态快捷方式。
- 播放器：DetailHost.playback/control（play/pause/stop/seek/speed/
  fullscreen/inline/next/previous/favorite）、selectEpisode、
  PlayerSurface 布局（inline/floating/left/right、锚点/尺寸/圆角/
  backdrop/动画/visible，全屏与画中画宿主优先）、音乐胶囊面
  （player.music）与 MusicHost（content.music）；播放进度经
  engine.playback 会话上报模块（START/PROGRESS/STOP）。
- 内容处理器：handlers 声明匹配（vod_player/类型别名/标签/mime/
  后缀），内置类型 video/music/novel/pics/short/article 独占仲裁
  （冲突新包保持停用、手动启用提示占用者、已启用冲突更新拒绝）；
  ContentHost 的 queue/detail/resolve/progress/music/openOriginal
  接入现有详情与解析链路。整剧推送 openMedia 经合成隐藏站源
  `vpm_media_<模块ID>` 进入原生详情/播放，动态集经 MediaResolver
  取址与 restore，缓存上限 48 部/12 MiB。
- 皮肤：skin.exclusive 独占仲裁与切换确认、默认首页选择与转移、
  custom/immersive 导航隐藏底栏、原首页回退与桌面「原始首页」、
  ui.bundled 独立资源（runtime-resources.apk，包号 0x7e）上下文、
  模块 tabs 进底栏、长按菜单（menus，首页 vod 位置）。
- `supports()` 新增声明：`slots`、`page.toolbar`、`page.edgeToEdge`、
  `ui.bundled`、`ui.themeColors`、`skin.exclusive`、
  `content.handlers`、`content.music`、`dialogs`、`dialogs.catalog`、
  `dialogs.detail`、`catalog.loading`、`menus`、`media.push.series`、
  `media.resolve`、`navigation`、`home`、`events`、
  `detail.related.tabs`、`detail.recommendations`、
  `detail.comment.actions`、`detail.slots`、`detail.playback`、
  `detail.trailer`、`detail.content`、`detail.sheet`、
  `player.surface`、`player.music`、`artwork.palette`。
  仅 `vpn.restore` 与代理/VPN/浏览器留待第三批，未声明。
- 取舍：vod.sites 只切首页（站源弹窗在首页内部）、openLive 不定位
  频道、长按菜单只接首页、内容匹配因 VodItem 不带 vod_player 靠
  站源类型标签、openMedia 起播靠线路/集排序首位、音乐胶囊布局
  位置以用户拖动为准。

## VodPlus VPM 模块系统（第三批：代理、VPN 与浏览器）

- 内部代理（SDK 8 `env.proxy()`，仅 kind 含 `proxy` 的模块）：
  模块内核在回环端口提供 HTTP 代理并调用 `connected(port, vpn)`
  后，宿主探活端口再接管自有网络栈——爬虫/宿主请求（catvod
  OkHttp、OkGoHelper 客户端）配置 proxy 规则优先、未命中走模块
  代理；播放器（media3 OkHttp 数据源）经专用选择器只走模块代理、
  不叠加配置规则；图片（Coil/Ktor 系统引擎）不经模块代理。
  回环、局域网与模块声明的 bypass/excluded 域名直连；同一时间
  只有一个模块代理生效。停用、卸载、换包或 `disconnected()`
  立即撤销路由并通知 `stopProxy()`；`resumeInternal` 记录的恢复
  意愿在宿主就绪/重新启用时经 `onProxySettingsChanged()` 通知
  模块自行拉起内核，宿主不替模块启动内核、不在后台申请授权。
  无模块代理时网络行为与接入前一致。引擎本地流代理
  `CrawlerEngine.proxy(protocol, params)` 已接入宿主 `/proxy`
  分发（protocol 为 do 参数，js/py/danmu 既有协议不抢占，
  不接管返回 null 继续 jar 链路）。
- 设备 VPN（kind 含 `vpn`）：宿主注册受
  `android.permission.BIND_VPN_SERVICE` 保护的 `VpmVpnService`
  （`android.net.VpnService` intent-filter，Android 14+ 使用
  `systemExempted` 前台服务类型并声明对应权限，低版本普通
  前台服务；targetSdk 28 下通知不强制运行时申请）。模块只实现
  协议与数据转发（`createVpn()` 会话），不注册 Service、不装
  伴生 APK；宿主没有内置服务器、协议或转发算法。系统授权仅在
  用户于可见页面主动点击连接时经 `VpnService.prepare` 申请，
  取消不启动服务；安装、启用、后台恢复都不弹授权、不静默连接，
  不启用系统始终开启 VPN。同一宿主只有一个 VPN 会话，再次连接
  关闭旧会话；通知栏「断开」、页面 stop、停用、卸载与系统撤销
  都会释放 TUN 并串行 close 会话（用户主动断开/撤销先派发
  `onDisconnected()`）。账号密钥只从模块私有存储读取，不进
  日志与通知。
- VPN 恢复（SDK 12 `vpn.restore`，本批新增声明）：仅用户在可见
  页面显式 `allowRestore(true)` 且上次实际成功建立 TUN 的同一
  发布者模块可恢复；`env.vpn().restore()` 在宿主前台、已有系统
  授权、无其它 VPN 占用时才受理，其余返回 DISABLED /
  NOT_AUTHORIZED / NOT_FOREGROUND / BUSY / UNAVAILABLE，禁止
  后台申请授权与循环拉起。主动断开、停用、卸载取消恢复意愿；
  更新换包保留许可。`supports()` 本批仅新增 `vpn.restore`
  （代理/浏览器为 kind 驱动，无能力名）。
- 浏览器会话（SDK 6，kind 含 `browser`）：浏览器运行时与
  Cookie 存储归模块所有，宿主按调用方 owner 登记独立会话并
  执行模块 `tabLimit` 上限；会话不接入宿主 WebView 的
  CookieManager，与宿主嗅探 WebView 不串话，Cookie 隔离由
  模块引擎保证。停用、卸载、换包关闭该模块全部会话。没有已
  启用 browser 模块时不提供会话，宿主保持原有 WebView 链路，
  不伪造隔离。
