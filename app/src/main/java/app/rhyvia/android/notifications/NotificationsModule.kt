package app.rhyvia.android.notifications

import android.content.Context
import app.rhyvia.android.BuildConfig
import app.rhyvia.android.core.model.PushEnvironment
import app.rhyvia.android.core.network.NotificationRemoteDataSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NotificationsModule {
    @Provides
    @Singleton
    fun providePushMetadataStore(
        @ApplicationContext context: Context,
    ): PushMetadataStore = DataStorePushMetadataStore(context)

    @Provides
    @Singleton
    fun providePushTokenProvider(
        @ApplicationContext context: Context,
    ): PushTokenProvider = FcmPushTokenProvider(context)

    @Provides
    @Singleton
    fun providePushPermissionInspector(
        @ApplicationContext context: Context,
    ): PushPermissionInspector = AndroidPushPermissionInspector(context)

    @Provides
    @Singleton
    fun providePushTokenLifecycleManager(
        remote: NotificationRemoteDataSource,
        tokenProvider: PushTokenProvider,
        permissionInspector: PushPermissionInspector,
        metadataStore: PushMetadataStore,
        @Named("appVersionName") appVersionName: String,
    ): PushTokenLifecycleManager {
        val env =
            if (BuildConfig.RHYVIA_ENV_NAME == "prod") {
                PushEnvironment.PRODUCTION
            } else {
                PushEnvironment.SANDBOX
            }
        return PushTokenLifecycleManager(
            remote = remote,
            tokenProvider = tokenProvider,
            permissionInspector = permissionInspector,
            metadataStore = metadataStore,
            config = PushClientConfig(appVersionName = appVersionName, pushEnvironment = env),
        )
    }
}
