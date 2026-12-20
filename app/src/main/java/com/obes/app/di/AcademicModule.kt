package com.obes.app.di

import com.obes.app.data.academic.AcademicSyncRepository
import com.obes.app.data.academic.BundledDemoAcademicSource
import com.obes.app.data.academic.ProlizObsAcademicSource
import com.obes.app.data.academic.ProlizAnnouncementSource
import com.obes.app.data.academic.RoomAcademicCache
import com.obes.app.domain.academic.AcademicRepository
import com.obes.app.data.remote.reportSyncDiagnostic
import com.obes.app.data.remote.reportAnnouncementDiagnostic
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal object AcademicModule {
    @Provides
    @Singleton
    fun provideAcademicRepository(
        cache: RoomAcademicCache,
        remote: ProlizObsAcademicSource,
        demo: BundledDemoAcademicSource,
        announcements: ProlizAnnouncementSource,
        calendar: com.obes.app.data.academic.PublicCalendar,
        web: com.obes.app.data.academic.UniversityAnnouncementSource,
    ): AcademicRepository = AcademicSyncRepository(cache, remote, demo, report = ::reportSyncDiagnostic,
        announcements = announcements, calendars = calendar, publicAnnouncements = web, reportAnnouncements = ::reportAnnouncementDiagnostic)
}
