package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.dao.SchoolDao
import com.example.data.local.entity.AttendanceEntity
import com.example.data.local.entity.SchoolClassEntity
import com.example.data.local.entity.StudentEntity
import java.io.File

@Database(
    entities = [SchoolClassEntity::class, StudentEntity::class, AttendanceEntity::class],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun schoolDao(): SchoolDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS students_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        studentUid TEXT NOT NULL,
                        fullName TEXT NOT NULL,
                        className TEXT NOT NULL,
                        gender TEXT NOT NULL,
                        isActive INTEGER NOT NULL,
                        avatarColorHex INTEGER NOT NULL,
                        badgeCode TEXT NOT NULL,
                        encryptedFaceEmbedding TEXT,
                        embeddingModelVersion TEXT,
                        embeddingDimension INTEGER NOT NULL,
                        faceEnrolledAt INTEGER,
                        biometricConsent INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO students_new (
                        id, studentUid, fullName, className, gender, isActive,
                        avatarColorHex, badgeCode, encryptedFaceEmbedding,
                        embeddingModelVersion, embeddingDimension, faceEnrolledAt,
                        biometricConsent, createdAt
                    )
                    SELECT
                        id, 'stu-' || id || '-' || createdAt, fullName, className, gender, isActive,
                        avatarColorHex, badgeCode, NULL,
                        NULL, 0, NULL,
                        biometricConsent, createdAt
                    FROM students
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE students")
                db.execSQL("ALTER TABLE students_new RENAME TO students")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE students ADD COLUMN profilePhotoUri TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Remove legacy pre-seeded test records without touching any enrolled student profiles
                db.execSQL(
                    """
                    DELETE FROM attendance_records
                    WHERE studentId IN (
                        SELECT id FROM students
                        WHERE badgeCode LIKE 'HORIZON-0%'
                        AND encryptedFaceEmbedding IS NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    DELETE FROM students
                    WHERE badgeCode LIKE 'HORIZON-0%'
                    AND encryptedFaceEmbedding IS NULL
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    DELETE FROM school_classes
                    WHERE teacherName IN ('Mme Laurent', 'M. Moreau', 'Mme Girard', 'Mme Petit', 'M. Bernard', 'Mme Rahmani')
                    AND NOT EXISTS (SELECT 1 FROM students WHERE students.className = school_classes.name)
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                runCatching {
                    File(context.applicationContext.filesDir, "avatars").deleteRecursively()
                }
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ecole_horizon_canteen.db"
                )
                    .setJournalMode(JournalMode.TRUNCATE)
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
