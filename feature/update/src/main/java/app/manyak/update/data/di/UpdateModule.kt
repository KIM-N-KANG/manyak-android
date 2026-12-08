package app.manyak.update.data.di

import app.manyak.network.data.di.DataLayerConfig
import app.manyak.network.data.di.PlainClient
import app.manyak.network.data.retrofit
import app.manyak.network.domain.AppUpdateRequiredSignal
import app.manyak.update.data.DataStoreRecommendationDismissalStore
import app.manyak.update.data.RecommendationDismissalStore
import app.manyak.update.data.api.AppVersionPolicyApi
import app.manyak.update.data.repository.AppUpdateRepositoryImpl
import app.manyak.update.domain.AppUpdateRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class UpdateModule {
    @Binds
    @Singleton
    abstract fun bindAppUpdateRepository(impl: AppUpdateRepositoryImpl): AppUpdateRepository

    @Binds
    @Singleton
    abstract fun bindAppUpdateRequiredSignal(impl: AppUpdateRepositoryImpl): AppUpdateRequiredSignal

    @Binds
    @Singleton
    abstract fun bindRecommendationDismissalStore(
        impl: DataStoreRecommendationDismissalStore,
    ): RecommendationDismissalStore

    companion object {
        /** 로그인 전에도 부르고 토큰 재발급과 엮이지 않도록 토큰을 싣지 않는다. */
        @Provides
        @Singleton
        fun provideAppVersionPolicyApi(
            @PlainClient client: OkHttpClient,
            config: DataLayerConfig,
            json: Json,
        ): AppVersionPolicyApi = retrofit(client, config, json).create(AppVersionPolicyApi::class.java)
    }
}
