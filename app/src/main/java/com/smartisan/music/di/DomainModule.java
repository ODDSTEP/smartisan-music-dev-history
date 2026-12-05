package com.smartisan.music.di;

import com.smartisan.music.domain.PlaybackPolicy;

import dagger.Module;
import dagger.Provides;
import dagger.hilt.InstallIn;
import dagger.hilt.components.SingletonComponent;

import javax.inject.Singleton;

/** [架构升级] 把纯 Java domain 对象接进 Hilt 图。 */
@Module
@InstallIn(SingletonComponent.class)
public final class DomainModule {
    @Provides
    @Singleton
    public static PlaybackPolicy providePlaybackPolicy() {
        return new PlaybackPolicy();
    }
}
