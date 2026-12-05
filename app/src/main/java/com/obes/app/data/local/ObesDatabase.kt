package com.obes.app.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        StudentAccountEntity::class,
        EnrollmentEntity::class,
        GradeEntity::class,
        ScheduleSlotEntity::class,
        AttendanceEntity::class,
        AcademicTermEntity::class,
    ],
    version = 5,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
    exportSchema = true,
)
abstract class ObesDatabase : RoomDatabase() {
    abstract fun studentDataDao(): StudentDataDao
}

internal val localAveragesMigration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE student_accounts ADD COLUMN gradeFingerprint TEXT")
        db.execSQL("ALTER TABLE student_accounts ADD COLUMN localAveragesJson TEXT")
    }
}
