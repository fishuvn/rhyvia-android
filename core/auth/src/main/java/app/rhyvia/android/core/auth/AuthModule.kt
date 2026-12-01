package app.rhyvia.android.core.auth

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AuthModule {
    @Provides
    @Singleton
    fun provideSessionStorage(
        @ApplicationContext context: Context,
        json: Json,
    ): SessionStorage = TinkDataStoreSessionStorage(context, json)
}
