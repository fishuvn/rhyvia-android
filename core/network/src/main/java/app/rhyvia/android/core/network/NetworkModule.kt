package app.rhyvia.android.core.network

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideJson(): Json = MetaApiClient.DefaultJson

    @Provides
    @Singleton
    fun provideHttpClient(json: Json): HttpClient =
        HttpClient(OkHttp) {
            install(ContentNegotiation) {
                json(json)
            }
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
            }
        }

    @Provides
    @Singleton
    fun provideMetaApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): MetaApiClient = MetaApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideCatalogApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): CatalogApiClient = CatalogApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideCatalogRemoteDataSource(client: CatalogApiClient): CatalogRemoteDataSource = client

    @Provides
    @Singleton
    fun provideVenueApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): VenueApiClient = VenueApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideVenueRemoteDataSource(client: VenueApiClient): VenueRemoteDataSource = client

    @Provides
    @Singleton
    fun provideContributionApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): ContributionApiClient = ContributionApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideContributionRemoteDataSource(client: ContributionApiClient): ContributionRemoteDataSource = client

    @Provides
    @Singleton
    fun provideNotificationApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): NotificationApiClient = NotificationApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideNotificationRemoteDataSource(client: NotificationApiClient): NotificationRemoteDataSource = client

    @Provides
    @Singleton
    fun provideForumApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): ForumApiClient = ForumApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideForumRemoteDataSource(client: ForumApiClient): ForumRemoteDataSource = client

    @Provides
    @Singleton
    fun provideProfileAndAccountApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): ProfileAndAccountApiClient = ProfileAndAccountApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideProfileRemoteDataSource(client: ProfileAndAccountApiClient): ProfileRemoteDataSource = client

    @Provides
    @Singleton
    fun provideAccountLifecycleSource(client: ProfileAndAccountApiClient): AccountLifecycleRemoteDataSource = client

    @Provides
    @Singleton
    fun provideModerationApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): ModerationApiClient = ModerationApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideModerationRemoteDataSource(client: ModerationApiClient): ModerationRemoteDataSource = client

    @Provides
    @Singleton
    fun provideMediaApiClient(
        httpClient: HttpClient,
        environment: RhyviaEnvironment,
        @Named("appVersionName") appVersionName: String,
        json: Json,
    ): MediaApiClient = MediaApiClient(httpClient, environment, appVersionName, json)

    @Provides
    @Singleton
    fun provideMediaRemoteDataSource(client: MediaApiClient): MediaRemoteDataSource = client
}
