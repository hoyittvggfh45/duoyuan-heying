# 🔞演员库 Koreplay VPM 插件

目标宿主是 Koreplay（鲸落新源码），不是鸿蒙视界。清单
`bottomTab=true`：安装后底栏可选区（历史/收藏，开了
才显）之后、设置正前方出演员库页签（底栏没有「我的」
项，设置就是末位那个位置并保持最后；多个 bottomTab
时演员库排组内最后、紧贴设置），卸载连页签一起没、
数据保留；
扩展页三列网格里也可打开。

- 入口 `com.fanren.actress.ActressModule`，sdk 12，abi any，
  纯 dex 无 native，包内不带数据库。
- 页面：首页作品流（全部/女优/2026榜单/女优榜单/本地数据库
  页签）、女优名单（动态分类、男优置顶）、女优详情
  （有码/无码拆分）、搜索、标签/分类/厂牌、榜单、2026榜、
  作品详情与鸿蒙视界播放详情页对齐（1.1.6：16:9 海报墙
  固定播放区进详情自动页内播、概览行、演员照片卡、相关
  分类胶囊、信息卡番号点复制、剧照+全部网格、播放线路
  来源行只显来源名隐藏链接当前高亮、磁力点复制、简介
  展开/收起、相关推荐、收藏作品；线路带 Referer/UA、
  失败自动换线明示、全失败自动补链，须宿主 2027.01.02
  页内播放契约）、数据库
  管理、收藏、历史。无播放链接作品不显示，计数口径与现行
  演员库一致（作品/女优/播放链接、女优作品数只数有链接）。
- 数据库：在线导入与鸿蒙视界通用同一条链
  （fanren index.json 的 `com.fanren.plugin.data.actress_db`，
  FXPK 内 `actress_library_slim.db.gz`），只升不降、
  自导入不被自动覆盖；手动导入（.db/.gz/FXPK）与在线共用
  同一导入槽；挂载库只读并入总流。库文件落插件数据目录
  `actress/library.db`（宿主 `noBackupFilesDir/vpm/data/<id>`），
  卸载保留、重装认回。
- 补全补链爬虫随插件：123AV/PH/18AV/MissAV + 懒查
  Jable/潮流，字段补全 JavBus/JavLibrary/1wk/JavDB/DMM，
  详情自动补链写回覆盖层，磁力补全保留原文。
  8k/yk 服务端合库与 who's/8k 一键爬取不进插件。
  Koreplay 无磁力边下边播/115 引擎，磁力行明示不假装能播。
- 成人门：Koreplay 无宿主成人门，清单 `adult=true` +
  🔞 名；插件管理页有本地成人内容开关（默认显示，
  管理页本身不走门以便关后能打开）。
- 市场：Koreplay 内置第二市场源
  `fanren-apk-plugins/main/koreplay/catalog.json`
  （schemaVersion 1，kind=vpm，moduleId=com.fanren.actress），
  与 JLPlay 主源合并列出；fanren index.json 同步条目
  `com.fanren.plugin.vpm.actress`，数据库条目不动。

构建：`python3 build.py`（javac + d8 + RSA 签名清单）。
签名私钥不进仓，环境变量 `ACTRESS_VPM_SIGNING_KEY`
指向 PKCS8 PEM；同一发布者后续版本必须同钥。
校验：`python3 verify.py`（包验签/宿主仿真/真库 SQL）。
真机未验：底栏挂载、导入、海报键真播与失败换线、卸载摘页签。
