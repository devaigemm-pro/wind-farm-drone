package com.coreinsight.drone.di

import com.coreinsight.drone.BuildConfig
import com.coreinsight.drone.data.remote.SupabaseAuthApi
import com.coreinsight.drone.data.remote.SupabaseRestApi
import com.coreinsight.drone.data.remote.SupabaseStorageApi
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.data.remote.TokenAuthenticator
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideGson(): Gson = GsonBuilder()
        .setDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSSSS")
        .create()

    private fun loggingInterceptor() = HttpLoggingInterceptor().apply {
        level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BODY
        else HttpLoggingInterceptor.Level.NONE
    }

    private fun OkHttpClient.Builder.withCommonConfig(): OkHttpClient.Builder = this
        .addInterceptor(loggingInterceptor())
        .addInterceptor { chain ->
            // apikey + content-type on every request
            val request = chain.request().newBuilder()
                .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
                .addHeader("Content-Type", "application/json")
                .build()
            chain.proceed(request)
        }
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // Hard cap on the TOTAL duration of a call. Key protection for intermittent
        // networks / captive portals where isOnline may report true misleadingly.
        .callTimeout(20, TimeUnit.SECONDS)

    /**
     * Bare client used ONLY by [TokenAuthenticator] to perform the refresh call.
     * It carries no authenticator, so a refresh can never recurse into itself.
     */
    @Provides
    @Singleton
    @Named("refresh")
    fun provideRefreshOkHttpClient(): OkHttpClient =
        OkHttpClient.Builder().withCommonConfig().build()

    @Provides
    @Singleton
    fun provideOkHttpClient(
        authenticator: TokenAuthenticator,
        tokenStorage: TokenStorage,
    ): OkHttpClient =
        OkHttpClient.Builder()
            .withCommonConfig()
            // Attach the bearer token to every request centrally, so endpoints no longer
            // need an @Header("Authorization") parameter. Storage endpoints that upload
            // files still work: this only adds a header when a token is present.
            .addInterceptor { chain ->
                val bearer = tokenStorage.getBearerToken()
                val request = if (bearer != null) {
                    chain.request().newBuilder().header("Authorization", bearer).build()
                } else {
                    chain.request()
                }
                chain.proceed(request)
            }
            // On 401, refresh the token and retry the original request once.
            .authenticator(authenticator)
            .build()

    @Provides
    @Singleton
    fun provideRetrofit(okHttpClient: OkHttpClient, gson: Gson): Retrofit {
        return Retrofit.Builder()
            .baseUrl(BuildConfig.SUPABASE_URL + "/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }

    @Provides
    @Singleton
    fun provideSupabaseAuthApi(retrofit: Retrofit): SupabaseAuthApi {
        return retrofit.create(SupabaseAuthApi::class.java)
    }

    @Provides
    @Singleton
    fun provideSupabaseRestApi(retrofit: Retrofit): SupabaseRestApi {
        return retrofit.create(SupabaseRestApi::class.java)
    }

    /**
     * Storage uploads send multi-MB photos in ONE call, so the 20s total cap of the shared
     * client cuts them off on weak networks (they fail, retry and never finish). Derive a
     * client for Storage only: same interceptors/authenticator/connection pool, but NO total
     * cap (callTimeout 0): a slow upload that keeps making progress is allowed to finish,
     * however long it takes (a fixed cap would always cut photos above a size/speed ratio).
     * A STALLED transfer is still detected: connect 10s + read/write 60s without progress.
     * Short JSON calls keep the strict 20s cap and still fail fast.
     */
    @Provides
    @Singleton
    @Named("storage")
    fun provideStorageOkHttpClient(okHttpClient: OkHttpClient): OkHttpClient =
        okHttpClient.newBuilder()
            .callTimeout(0, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    fun provideSupabaseStorageApi(
        retrofit: Retrofit,
        @Named("storage") storageClient: OkHttpClient
    ): SupabaseStorageApi {
        return retrofit.newBuilder()
            .client(storageClient)
            .build()
            .create(SupabaseStorageApi::class.java)
    }

    @Provides
    @Singleton
    fun provideSupabaseRepairApi(retrofit: Retrofit): com.coreinsight.drone.data.remote.SupabaseRepairApi {
        return retrofit.create(com.coreinsight.drone.data.remote.SupabaseRepairApi::class.java)
    }

    @Provides
    @Singleton
    fun provideSupabaseCleaningApi(retrofit: Retrofit): com.coreinsight.drone.data.remote.SupabaseCleaningApi {
        return retrofit.create(com.coreinsight.drone.data.remote.SupabaseCleaningApi::class.java)
    }

    @Provides
    @Singleton
    fun provideSupabaseProgressApi(retrofit: Retrofit): com.coreinsight.drone.data.remote.SupabaseProgressApi {
        return retrofit.create(com.coreinsight.drone.data.remote.SupabaseProgressApi::class.java)
    }

    @Provides
    @Singleton
    fun provideSupabaseHoistCertApi(retrofit: Retrofit): com.coreinsight.drone.data.remote.SupabaseHoistCertApi {
        return retrofit.create(com.coreinsight.drone.data.remote.SupabaseHoistCertApi::class.java)
    }
}
