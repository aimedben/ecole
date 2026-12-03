package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.data.local.entity.AttendanceEntity
import com.example.data.local.entity.SchoolClassEntity
import com.example.data.local.entity.StudentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SchoolDao {
    // Classes
    @Query("SELECT * FROM school_classes ORDER BY level ASC, name ASC")
    fun observeClasses(): Flow<List<SchoolClassEntity>>

    @Query("SELECT * FROM school_classes ORDER BY level ASC, name ASC")
    suspend fun getAllClassesOnce(): List<SchoolClassEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClasses(classes: List<SchoolClassEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClass(schoolClass: SchoolClassEntity): Long

    @Update
    suspend fun updateClass(schoolClass: SchoolClassEntity)

    @Query("UPDATE students SET className = :newClassName WHERE className = :oldClassName")
    suspend fun updateStudentsClassName(oldClassName: String, newClassName: String)

    @Query("UPDATE attendance_records SET className = :newClassName WHERE className = :oldClassName")
    suspend fun updateAttendanceClassName(oldClassName: String, newClassName: String)

    @Transaction
    suspend fun renameClassAndPropagate(
        oldName: String,
        updatedClass: SchoolClassEntity
    ) {
        updateClass(updatedClass)
        if (oldName != updatedClass.name) {
            updateStudentsClassName(oldName, updatedClass.name)
            updateAttendanceClassName(oldName, updatedClass.name)
        }
    }

    @Delete
    suspend fun deleteClass(schoolClass: SchoolClassEntity)

    // Students
    @Query("SELECT * FROM students ORDER BY fullName ASC")
    fun observeAllStudents(): Flow<List<StudentEntity>>

    @Query("SELECT * FROM students WHERE isActive = 1 ORDER BY fullName ASC")
    fun observeActiveStudents(): Flow<List<StudentEntity>>

    @Query("SELECT * FROM students ORDER BY fullName ASC")
    suspend fun getAllStudentsOnce(): List<StudentEntity>

    @Query("SELECT * FROM students WHERE id = :id LIMIT 1")
    suspend fun getStudentById(id: Int): StudentEntity?

    @Query("SELECT * FROM students WHERE badgeCode = :badgeCode AND isActive = 1 LIMIT 1")
    suspend fun getStudentByBadgeCode(badgeCode: String): StudentEntity?

    @Query("SELECT COUNT(*) FROM students")
    suspend fun getStudentCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStudent(student: StudentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStudents(students: List<StudentEntity>)

    @Update
    suspend fun updateStudent(student: StudentEntity)

    @Delete
    suspend fun deleteStudent(student: StudentEntity)

    @Query("DELETE FROM students WHERE id = :id")
    suspend fun deleteStudentById(id: Int)

    // Attendance
    @Query("SELECT * FROM attendance_records WHERE dateKey = :dateKey ORDER BY timestampMillis DESC")
    fun observeAttendanceByDate(dateKey: String): Flow<List<AttendanceEntity>>

    @Query("SELECT * FROM attendance_records ORDER BY timestampMillis DESC")
    fun observeAllAttendance(): Flow<List<AttendanceEntity>>

    @Query("SELECT * FROM attendance_records ORDER BY timestampMillis DESC")
    suspend fun getAllAttendanceOnce(): List<AttendanceEntity>

    @Query("SELECT * FROM attendance_records WHERE studentId = :studentId AND dateKey = :dateKey LIMIT 1")
    suspend fun getAttendanceForStudentOnDate(studentId: Int, dateKey: String): AttendanceEntity?

    @Query("SELECT * FROM attendance_records WHERE dateKey = :dateKey ORDER BY timestampMillis DESC LIMIT 1")
    fun observeLatestAttendanceForDate(dateKey: String): Flow<AttendanceEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttendance(record: AttendanceEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttendances(records: List<AttendanceEntity>)

    @Query("DELETE FROM attendance_records WHERE id = :id")
    suspend fun deleteAttendanceById(id: Int)

    // Restore / Wipe for local backup import
    @Query("DELETE FROM attendance_records")
    suspend fun clearAttendance()

    @Query("DELETE FROM students")
    suspend fun clearStudents()

    @Query("DELETE FROM school_classes")
    suspend fun clearClasses()
}
