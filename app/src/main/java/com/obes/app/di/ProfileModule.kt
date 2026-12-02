package com.obes.app.di

import com.obes.app.data.profile.BundledUniversityProfiles
import com.obes.app.domain.profile.UniversityProfiles
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
interface ProfileModule {
    @Binds
    fun bindUniversityProfiles(profiles: BundledUniversityProfiles): UniversityProfiles
}
