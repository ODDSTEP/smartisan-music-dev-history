package com.smartisan.music.di;

import android.content.Context;

import com.smartisan.music.domain.PlaybackPolicy;

import dagger.hilt.EntryPoint;
import dagger.hilt.EntryPoints;
import dagger.hilt.InstallIn;
import dagger.hilt.components.SingletonComponent;

/** [架构升级] 供非 Android 入口读取 Hilt 图中的 domain 对象。 */
public final class DomainInjector {
    private DomainInjector() {}

    @EntryPoint
    @InstallIn(SingletonComponent.class)
    public interface PolicyEntryPoint {
        PlaybackPolicy playbackPolicy();
    }

    public static PlaybackPolicy policy(Context context) {
        return EntryPoints.get(context.getApplicationContext(), PolicyEntryPoint.class)
                .playbackPolicy();
    }
}
