package com.smartisan.music.domain;

/**
 * [架构升级] domain 层第一块：把散落在播放/设置层的「用户开关 → 走什么路径」业务规则收敛到这里。
 * 纯 Java，不依赖 Android / Hilt，由 app 侧 Hilt Module 提供实例。
 */
public final class PlaybackPolicy {
    /**
     * 顺序播放尊重歌曲自带淡入淡出/尾部静音，不叠加包络；
     * 只有随机播放且用户开了智能过渡时才做淡入淡出。
     */
    public boolean shouldUseGapless(boolean shuffleEnabled, boolean crossfadeEnabled) {
        return !shuffleEnabled || !crossfadeEnabled;
    }
}
