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
        ExamEntity::class,
        ScheduleSlotEntity::class,
        AttendanceEntity::class,
        AcademicTermEntity::class,
        AnnouncementEntity::class,
        PublicPageEntity::class,
    ],
    version = 11,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4),
        AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
    ],
    exportSchema = true,
)
abstract class ObesDatabase : RoomDatabase() {
    abstract fun studentDataDao(): StudentDataDao
}

internal val announcementsMigration = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE student_accounts ADD COLUMN lastAnnouncementsSyncAt INTEGER")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS announcements (
                accountId TEXT NOT NULL, externalKey TEXT NOT NULL, title TEXT NOT NULL,
                publishedAtText TEXT, publishedAtEpochMillis INTEGER, sender TEXT, category TEXT,
                summary TEXT, content TEXT, linksJson TEXT NOT NULL, hasDetail INTEGER NOT NULL,
                isRead INTEGER NOT NULL, matchKey TEXT, PRIMARY KEY(accountId, externalKey),
                FOREIGN KEY(accountId) REFERENCES student_accounts(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_announcements_accountId ON announcements (accountId)")
    }
}

internal val examPostBackMigration = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE exams ADD COLUMN postBackTarget TEXT")
        db.execSQL("ALTER TABLE exams ADD COLUMN postBackArgument TEXT")
    }
}

internal val localAveragesMigration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE student_accounts ADD COLUMN gradeFingerprint TEXT")
        db.execSQL("ALTER TABLE student_accounts ADD COLUMN localAveragesJson TEXT")
    }
}

internal val examStatisticsMigration = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS exams (
                enrollmentId TEXT NOT NULL, examId TEXT NOT NULL, label TEXT NOT NULL,
                score REAL, weightPercent REAL, classAverage REAL, hasDetail INTEGER NOT NULL,
                PRIMARY KEY(enrollmentId, examId),
                FOREIGN KEY(enrollmentId) REFERENCES enrollments(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("""
            INSERT INTO exams (enrollmentId, examId, label, score, hasDetail)
            SELECT enrollmentId, 'midterm', 'Vize', midterm, 0 FROM grades WHERE midterm IS NOT NULL
            UNION ALL
            SELECT enrollmentId, 'final', 'Final', finalExam, 0 FROM grades WHERE finalExam IS NOT NULL
            UNION ALL
            SELECT enrollmentId, 'makeup', 'Bütünleme', makeup, 0 FROM grades WHERE makeup IS NOT NULL
        """.trimIndent())
    }
}
