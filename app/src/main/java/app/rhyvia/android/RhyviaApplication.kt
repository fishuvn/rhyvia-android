package app.rhyvia.android

import android.app.Application
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthTokenRefresher
import app.rhyvia.android.core.auth.LocalCacheWiper
import app.rhyvia.android.core.auth.SessionStorage
import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.database.CacheDao
import app.rhyvia.android.core.network.RhyviaEnvironment
import app.rhyvia.android.media.MediaImageCache
import app.rhyvia.android.notifications.RhyviaNotificationChannels
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton

@HiltAndroidApp
class RhyviaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RhyviaNotificationChannels.ensureCreated(this)
    }
}

@Module
@InstallIn(SingletonComponent::class)
object AppConfigModule {
    @Provides
    @Singleton
    fun provideRhyviaEnvironment(): RhyviaEnvironment =
        RhyviaEnvironment(
            name = BuildConfig.RHYVIA_ENV_NAME,
            webOrigin = BuildConfig.RHYVIA_WEB_ORIGIN,
            supabaseUrl = BuildConfig.SUPABASE_URL,
            supabaseAnonKey = BuildConfig.SUPABASE_ANON_KEY,
            oauthCallbackScheme = BuildConfig.OAUTH_CALLBACK_SCHEME,
            supportUrl = BuildConfig.SUPPORT_URL,
            supportEmail = BuildConfig.SUPPORT_EMAIL,
        )

    @Provides
    @Singleton
    @Named("appVersionName")
    fun provideAppVersionName(): String = BuildConfig.VERSION_NAME

    @Provides
    @Singleton
    fun provideMediaImageCache(): MediaImageCache = MediaImageCache()

    @Provides
    @Singleton
    fun provideAuthSessionCoordinator(
        sessionStorage: SessionStorage,
        cacheDao: CacheDao,
        mediaImageCache: MediaImageCache,
    ): AuthSessionCoordinator =
        AuthSessionCoordinator(
            storage = sessionStorage,
            refresher =
                object : AuthTokenRefresher {
                    override suspend fun refresh(refreshToken: String): StoredAuthSession? = null
                },
            cacheWiper =
                object : LocalCacheWiper {
                    override suspend fun wipeAccountScopedCaches() {
                        cacheDao.clearAccountScopedProfile()
                        mediaImageCache.clearAll()
                    }
                },
        )
}
