package com.obes.app.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        StudentAccountEntity::class,
        EnrollmentEntity::class,
        GradeEntity::class,
        ScheduleSlotEntity::class,
        AttendanceEntity::class,
        AcademicTermEntity::class,
    ],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
    exportSchema = true,
)
abstract class ObesDatabase : RoomDatabase() {
    abstract fun studentDataDao(): StudentDataDao
}
