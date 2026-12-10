package com.obes.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.room.Room
import com.obes.app.data.local.ObesDatabase
import com.obes.app.data.local.StudentDataDao
import com.obes.app.data.local.localAveragesMigration
import com.obes.app.data.local.examStatisticsMigration
import com.obes.app.data.local.examPostBackMigration
import com.obes.app.data.local.announcementsMigration
import com.obes.app.data.session.EncryptedSessionSerializer
import com.obes.app.data.session.EncryptedCredentialSerializer
import com.obes.app.data.session.EncryptedCredentialStore
import com.obes.app.data.session.SessionState
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ObesDatabase =
        Room.databaseBuilder(context, ObesDatabase::class.java, "obes.db")
            .addMigrations(localAveragesMigration, examStatisticsMigration, examPostBackMigration, announcementsMigration).build()

    @Provides
    fun provideStudentDataDao(database: ObesDatabase): StudentDataDao = database.studentDataDao()

    @Provides
    @Singleton
    fun provideSessionStore(@ApplicationContext context: Context): DataStore<SessionState> =
        DataStoreFactory.create(
            serializer = EncryptedSessionSerializer(),
            produceFile = { context.noBackupFilesDir.resolve("obs-sessions.dat") },
        )

    @Provides
    @Singleton
    fun provideCredentials(@ApplicationContext context: Context): EncryptedCredentialStore {
        val serializer = EncryptedCredentialSerializer()
        return EncryptedCredentialStore(DataStoreFactory.create(
            serializer = serializer,
            produceFile = { context.noBackupFilesDir.resolve("obs-credentials.dat") },
        ), serializer)
    }
}
