package com.coreinsight.drone.di

import com.coreinsight.drone.BuildConfig
import com.coreinsight.drone.data.remote.SupabaseAuthApi
import com.coreinsight.drone.data.remote.SupabaseRestApi
import com.coreinsight.drone.data.remote.SupabaseStorageApi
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
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideGson(): Gson = GsonBuilder()
        .setDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSSSS")
        .create()

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        val logging = HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        return OkHttpClient.Builder()
            .addInterceptor(logging)
            .addInterceptor { chain ->
                // Add apikey header to all requests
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
            .build()
    }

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

    @Provides
    @Singleton
    fun provideSupabaseStorageApi(retrofit: Retrofit): SupabaseStorageApi {
        return retrofit.create(SupabaseStorageApi::class.java)
    }

    @Provides
    @Singleton
    fun provideSupabaseRepairApi(retrofit: Retrofit): com.coreinsight.drone.data.remote.SupabaseRepairApi {
        return retrofit.create(com.coreinsight.drone.data.remote.SupabaseRepairApi::class.java)
    }
}
