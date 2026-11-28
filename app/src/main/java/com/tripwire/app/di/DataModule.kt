package com.tripwire.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.tripwire.app.core.time.SystemTimeSource
import com.tripwire.app.core.time.TimeSource
import com.tripwire.app.data.db.TripwireDatabase
import com.tripwire.app.data.db.UsageDao
import com.tripwire.app.data.rules.RulesDocument
import com.tripwire.app.data.rules.RulesSerializer
import com.tripwire.app.data.usage.AndroidUsageEventSource
import com.tripwire.app.data.usage.UsageEventSource
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun rulesStore(@ApplicationContext context: Context): DataStore<RulesDocument> =
        DataStoreFactory.create(
            serializer = RulesSerializer,
            // An unreadable file falls back to defaults instead of crashing the app.
            corruptionHandler = ReplaceFileCorruptionHandler { RulesDocument() },
            produceFile = { File(context.filesDir, "datastore/rules.json") },
        )

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): TripwireDatabase =
        Room.databaseBuilder<TripwireDatabase>(context, context.getDatabasePath("tripwire.db").absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .build()

    @Provides
    fun usageDao(db: TripwireDatabase): UsageDao = db.usageDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds
    abstract fun timeSource(impl: SystemTimeSource): TimeSource

    @Binds
    abstract fun usageEventSource(impl: AndroidUsageEventSource): UsageEventSource
}
