package com.fongmi.vodplus.module.player;

import java.util.function.Consumer;

/**
 * 页内播放契约（宿主与 VPM 插件编译期对齐的单一事实源）。
 *
 * module-sdk 在本仓只有 jar（app-mobile/libs/module-sdk.jar）没有源码，
 * 本接口以源码形式放在宿主 app-mobile 源码树、包名归 SDK 命名空间
 * com.fongmi.vodplus.module.*：宿主直接编译进本体，插件 build.py 把
 * 同一个源文件纳入 javac。运行时 ModuleClassLoader 对
 * com.fongmi.vodplus.module.* 父优先加载，插件包内那份副本永不被
 * 加载，两侧拿到的是宿主同一份类型，强转成立。
 *
 * 此前插件逐方法反射调用宿主 VpmInlinePlayerView，R8 看不见反射
 * 引用把 setLines/playLine 等全裁掉，真机 NoSuchMethodException
 * 黑屏。契约接口化后宿主实现类被接口引用钉住，另有 proguard
 * keep 与 @Keep 双保险，方法不许再被裁剪或改名。
 *
 * 事件经 setEventListener 以 JSON 字符串回调：
 * {"type":"line","index":0,"message":"线路名"} 切线/起播
 * {"type":"playing","index":0,"message":"标题"} 真出画开始播
 * {"type":"error","index":0,"message":"中文原因"} 全部线路失败
 * {"type":"ended","index":0,"message":"标题"} 播完
 */
public interface InlinePlayer {

    /** 注册事件回调；传 null 解除。 */
    void setEventListener(Consumer<String> listener);

    /**
     * 设置全部线路并从 startIndex 起播。linesJson 为
     * [{"label":"线路名","url":"https://…","headers":{"User-Agent":"…"}}]，
     * 失败自动换下一条并在播放器角标明示，全部失败发 error 事件。
     */
    void setLines(String linesJson, int startIndex, String title);

    /** 页内切到第 index 条线路真播（单条切线）。 */
    void playLine(int index);

    /** 播放/暂停切换。 */
    void togglePlay();

    /** 返回/离开页面停播（保留线路，可再点播）。 */
    void stopPlayback();

    /** 页面销毁彻底释放播放器。 */
    void releasePlayer();

    /** 全屏中返回键先退全屏；返回 true 表示已消费这次返回。 */
    boolean exitFullscreenIfNeeded();

    /** 当前是否全屏。 */
    boolean isFullscreen();
}
