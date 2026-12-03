package com.example.data.repository

import android.content.Context
import com.example.data.local.AppDatabase
import com.example.data.local.AppSettings
import com.example.data.local.ProfilePhotoStorage
import com.example.data.local.SettingsStore
import com.example.data.local.entity.AttendanceEntity
import com.example.data.local.entity.SchoolClassEntity
import com.example.data.local.entity.StudentEntity
import com.example.data.security.ArchiveInspectionResult
import com.example.data.security.BiometricCryptoManager
import com.example.data.security.EncryptedArchivePayload
import com.example.data.security.ExportedStudentProfile
import com.example.vision.FaceRecognitionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface CheckInOutcome {
    data class Accepted(val student: StudentEntity, val record: AttendanceEntity) : CheckInOutcome
    data class AlreadyCheckedIn(val student: StudentEntity, val existingRecord: AttendanceEntity) : CheckInOutcome
    data object Unknown : CheckInOutcome
}

data class LocalBackupSummary(
    val fileName: String,
    val timestampMillis: Long,
    val studentCount: Int,
    val sizeBytes: Long
)

class CanteenRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val settingsStore: SettingsStore,
    val cryptoManager: BiometricCryptoManager = BiometricCryptoManager()
) {
    private val dao = database.schoolDao()

    val allClasses: Flow<List<SchoolClassEntity>> = dao.observeClasses()
    val allStudents: Flow<List<StudentEntity>> = dao.observeAllStudents()
    val activeStudents: Flow<List<StudentEntity>> = dao.observeActiveStudents()
    val allAttendance: Flow<List<AttendanceEntity>> = dao.observeAllAttendance()
    val settingsFlow: Flow<AppSettings> = settingsStore.settingsFlow

    fun observeAttendanceForDate(dateKey: String): Flow<List<AttendanceEntity>> =
        dao.observeAttendanceByDate(dateKey)

    fun observeLatestAttendanceForDate(dateKey: String): Flow<AttendanceEntity?> =
        dao.observeLatestAttendanceForDate(dateKey)

    suspend fun getAllStudentsOnce(): List<StudentEntity> = dao.getAllStudentsOnce()

    suspend fun getStudentById(id: Int): StudentEntity? = dao.getStudentById(id)

    suspend fun getStudentByBadgeCode(badgeCode: String): StudentEntity? =
        dao.getStudentByBadgeCode(badgeCode)

    fun getFastInitialSettings(): AppSettings = settingsStore.getFastInitialSettings()

    suspend fun saveSettings(settings: AppSettings) = settingsStore.saveSettings(settings)

    suspend fun performCheckIn(
        student: StudentEntity,
        method: String,
        dateKey: String = currentDateKey()
    ): CheckInOutcome {
        if (!student.isActive) return CheckInOutcome.Unknown
        val existing = dao.getAttendanceForStudentOnDate(student.id, dateKey)
        if (existing != null) {
            return CheckInOutcome.AlreadyCheckedIn(student, existing)
        }
        val now = System.currentTimeMillis()
        val newRecord = AttendanceEntity(
            studentId = student.id,
            studentName = student.fullName,
            className = student.className,
            gender = student.gender,
            dateKey = dateKey,
            timestampMillis = now,
            timeFormatted = SimpleDateFormat("HH:mm", Locale.FRANCE).format(Date(now)),
            method = method,
            status = "PRESENT"
        )
        val id = dao.insertAttendance(newRecord).toInt()
        return CheckInOutcome.Accepted(student, newRecord.copy(id = id))
    }

    suspend fun upsertStudent(student: StudentEntity): Long {
        return if (student.id == 0) {
            dao.insertStudent(student)
        } else {
            val previous = dao.getStudentById(student.id)
            if (previous?.profilePhotoUri != null && previous.profilePhotoUri != student.profilePhotoUri) {
                ProfilePhotoStorage.deletePhotoIfManaged(context, previous.profilePhotoUri)
            }
            dao.updateStudent(student)
            student.id.toLong()
        }
    }

    suspend fun enrollStudentEmbedding(studentId: Int, encryptedEmbedding: String): StudentEntity? {
        val current = dao.getStudentById(studentId) ?: return null
        val updated = current.copy(
            encryptedFaceEmbedding = encryptedEmbedding,
            embeddingModelVersion = FaceRecognitionEngine.MODEL_VERSION,
            embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
            faceEnrolledAt = System.currentTimeMillis(),
            biometricConsent = true
        )
        dao.updateStudent(updated)
        return updated
    }

    suspend fun deleteStudent(student: StudentEntity) {
        ProfilePhotoStorage.deletePhotoIfManaged(context, student.profilePhotoUri)
        dao.deleteStudent(student)
    }

    suspend fun insertClass(schoolClass: SchoolClassEntity): Long = dao.insertClass(schoolClass)

    suspend fun updateClass(oldName: String, updatedClass: SchoolClassEntity) =
        dao.renameClassAndPropagate(oldName, updatedClass)

    suspend fun deleteClass(schoolClass: SchoolClassEntity) = dao.deleteClass(schoolClass)

    suspend fun createEncryptedBackupArchive(
        password: String,
        includeAttendanceHistory: Boolean
    ): String = withContext(Dispatchers.IO) {
        val classes = dao.getAllClassesOnce()
        val students = dao.getAllStudentsOnce()
        val attendance = if (includeAttendanceHistory) dao.getAllAttendanceOnce() else emptyList()

        val exportedProfiles = students.map { stu ->
            val decryptedVec = stu.encryptedFaceEmbedding?.let { enc ->
                cryptoManager.decryptEmbedding(enc)?.toList()
            }
            ExportedStudentProfile(
                studentUid = stu.studentUid,
                fullName = stu.fullName,
                className = stu.className,
                gender = stu.gender,
                isActive = stu.isActive,
                avatarColorHex = stu.avatarColorHex,
                badgeCode = stu.badgeCode,
                biometricConsent = stu.biometricConsent,
                embeddingModelVersion = if (decryptedVec != null) stu.embeddingModelVersion else null,
                embeddingDimension = if (decryptedVec != null) decryptedVec.size else 0,
                faceVector = decryptedVec,
                faceEnrolledAt = stu.faceEnrolledAt,
                createdAt = stu.createdAt
            )
        }

        val payload = EncryptedArchivePayload(
            exportedAtMillis = System.currentTimeMillis(),
            includesAttendanceHistory = includeAttendanceHistory,
            modelVersion = FaceRecognitionEngine.MODEL_VERSION,
            embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
            classes = classes,
            students = exportedProfiles,
            attendance = attendance
        )
        cryptoManager.encryptArchive(payload, password)
    }

    suspend fun saveEncryptedLocalSnapshot(
        password: String,
        includeAttendanceHistory: Boolean = true
    ): LocalBackupSummary = withContext(Dispatchers.IO) {
        val backupDir = File(context.filesDir, "backups").apply { mkdirs() }
        val studentsCount = dao.getStudentCount()
        val now = System.currentTimeMillis()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))
        val fileName = "horizon_biometric_$stamp.ehbackup"
        val encrypted = createEncryptedBackupArchive(password, includeAttendanceHistory)
        val file = File(backupDir, fileName)
        file.writeText(encrypted)
        LocalBackupSummary(
            fileName = fileName,
            timestampMillis = now,
            studentCount = studentsCount,
            sizeBytes = file.length()
        )
    }

    suspend fun listLocalBackups(): List<LocalBackupSummary> = withContext(Dispatchers.IO) {
        val backupDir = File(context.filesDir, "backups")
        if (!backupDir.exists()) return@withContext emptyList()
        backupDir.listFiles { f -> f.extension == "ehbackup" }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                LocalBackupSummary(
                    fileName = file.name,
                    timestampMillis = file.lastModified(),
                    studentCount = 0,
                    sizeBytes = file.length()
                )
            } ?: emptyList()
    }

    suspend fun readLocalBackupText(fileName: String): String? = withContext(Dispatchers.IO) {
        val backupDir = File(context.filesDir, "backups").canonicalFile
        val target = File(backupDir, fileName).canonicalFile
        if (!target.path.startsWith(backupDir.path + File.separator) || !target.exists()) {
            return@withContext null
        }
        target.readText()
    }

    fun inspectEncryptedArchive(
        rawArchive: String,
        password: String
    ): ArchiveInspectionResult = cryptoManager.decryptAndVerifyArchive(rawArchive, password)

    suspend fun applyValidatedArchive(payload: EncryptedArchivePayload): Int =
        withContext(Dispatchers.IO) {
            val reEncryptedStudents = payload.students.map { profile ->
                val encryptedVector = profile.faceVector?.let { floats ->
                    cryptoManager.encryptEmbedding(floats.toFloatArray())
                }
                StudentEntity(
                    studentUid = profile.studentUid,
                    fullName = profile.fullName,
                    className = profile.className,
                    gender = profile.gender,
                    isActive = profile.isActive,
                    avatarColorHex = profile.avatarColorHex,
                    badgeCode = profile.badgeCode,
                    encryptedFaceEmbedding = encryptedVector,
                    embeddingModelVersion = if (encryptedVector != null) profile.embeddingModelVersion else null,
                    embeddingDimension = if (encryptedVector != null) profile.embeddingDimension else 0,
                    faceEnrolledAt = profile.faceEnrolledAt,
                    biometricConsent = profile.biometricConsent,
                    createdAt = profile.createdAt
                )
            }

            if (payload.includesAttendanceHistory) {
                dao.clearAttendance()
            }
            ProfilePhotoStorage.clearAllManagedPhotos(context)
            dao.clearStudents()
            if (payload.classes.isNotEmpty()) {
                dao.clearClasses()
                dao.insertClasses(payload.classes)
            }
            dao.insertStudents(reEncryptedStudents)

            if (payload.includesAttendanceHistory && payload.attendance.isNotEmpty()) {
                val restoredStudents = dao.getAllStudentsOnce().associateBy { it.fullName }
                val remappedAttendance = payload.attendance.mapNotNull { rec ->
                    val targetStudent = restoredStudents[rec.studentName] ?: return@mapNotNull null
                    rec.copy(id = 0, studentId = targetStudent.id)
                }
                dao.insertAttendances(remappedAttendance)
            }
            reEncryptedStudents.size
        }

    suspend fun createAttendanceCsv(dateKey: String? = null): String =
        withContext(Dispatchers.IO) {
            val records = dao.getAllAttendanceOnce().let { list ->
                if (dateKey != null) list.filter { it.dateKey == dateKey } else list
            }
            buildString {
                appendLine("Date,Heure,Eleve,Classe,Methode,Statut")
                for (r in records) {
                    val safeName = "\"${r.studentName.replace("\"", "\"\"")}\""
                    appendLine("${r.dateKey},${r.timeFormatted},$safeName,${r.className},${r.method},${r.status}")
                }
            }
        }

    suspend fun purgeAllBiometricVectors(): Int = withContext(Dispatchers.IO) {
        val students = dao.getAllStudentsOnce()
        var count = 0
        for (s in students) {
            if (s.encryptedFaceEmbedding != null) {
                dao.updateStudent(
                    s.copy(
                        encryptedFaceEmbedding = null,
                        embeddingModelVersion = null,
                        embeddingDimension = 0,
                        faceEnrolledAt = null
                    )
                )
                count++
            }
        }
        count
    }

    suspend fun verifyZeroStoredPhotos(): Boolean = withContext(Dispatchers.IO) {
        val avatarsDir = File(context.filesDir, "avatars")
        val profilePhotosDir = File(context.filesDir, ProfilePhotoStorage.DIRECTORY_NAME).canonicalFile
        val hasFilesInAvatars = avatarsDir.exists() && (avatarsDir.listFiles()?.isNotEmpty() == true)
        val hasBiometricCameraMedia = context.filesDir.walkTopDown().any { file ->
            val inProfilePhotos = runCatching {
                file.canonicalFile.path.startsWith(profilePhotosDir.path + File.separator) ||
                    file.canonicalFile.path == profilePhotosDir.path
            }.getOrDefault(false)
            !inProfilePhotos &&
                file.isFile &&
                file.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "bmp")
        }
        !hasFilesInAvatars && !hasBiometricCameraMedia
    }

    companion object {
        fun currentDateKey(): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE).format(Date())
    }
}
