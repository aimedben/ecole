package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
@Entity(tableName = "students")
data class StudentEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val studentUid: String = UUID.randomUUID().toString(),
    val fullName: String,
    val className: String,
    val gender: String = "F", // "F" or "M" for French grammar ("Présente" / "Présent")
    val isActive: Boolean = true,
    val avatarColorHex: Long = 0xFF5E4CE6,
    val profilePhotoUri: String? = null,
    val badgeCode: String,
    val encryptedFaceEmbedding: String? = null,
    val embeddingModelVersion: String? = null,
    val embeddingDimension: Int = 0,
    val faceEnrolledAt: Long? = null,
    val biometricConsent: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
) {
    val hasEnrolledFace: Boolean
        get() = !encryptedFaceEmbedding.isNullOrBlank() && embeddingDimension > 0
}
