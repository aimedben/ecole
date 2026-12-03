package com.example

import androidx.compose.ui.unit.dp
import com.example.cast.TvCastEvent
import com.example.cast.TvCastHttpServer
import com.example.data.local.entity.SchoolClassEntity
import com.example.data.local.entity.StudentEntity
import com.example.data.security.ArchiveInspectionResult
import com.example.data.security.BiometricCryptoManager
import com.example.data.security.BiometricKeyProvider
import com.example.data.security.EncryptedArchivePayload
import com.example.data.security.EncryptedBackupEnvelope
import com.example.data.security.ExportedStudentProfile
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.i18n.FrenchStrings
import com.example.ui.i18n.HorizonStrings
import com.example.ui.i18n.localizedMessage
import com.example.ui.i18n.localizedTvTexts
import com.example.ui.i18n.stringsForLanguage
import com.example.ui.theme.HorizonBreakpoints
import com.example.ui.theme.ScreenWidthClass
import com.example.vision.FaceQualityStatus
import com.example.vision.FaceRecognitionEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

private class InMemoryTestKeyProvider : BiometricKeyProvider {
    private val key: SecretKey = SecretKeySpec(ByteArray(32) { i -> (i * 7 + 3).toByte() }, "AES")
    override fun getOrCreateMasterKey(): SecretKey = key
}

class ExampleUnitTest {

    private fun buildTestCryptoAndEngine(): Pair<BiometricCryptoManager, FaceRecognitionEngine> {
        val crypto = BiometricCryptoManager(InMemoryTestKeyProvider())
        val engine = FaceRecognitionEngine(crypto)
        return crypto to engine
    }

    private fun sampleEmbedding(seed: Int): FloatArray {
        val vec = FloatArray(FaceRecognitionEngine.EMBEDDING_DIMENSION) { idx ->
            if (idx == seed % FaceRecognitionEngine.EMBEDDING_DIMENSION) 1f else 0.02f * ((idx + seed) % 5)
        }
        return vec
    }

    @Test
    fun encryptedEmbedding_roundtripAndUniqueCiphertextPerEncryption() {
        val (crypto, _) = buildTestCryptoAndEngine()
        val vec = sampleEmbedding(3)

        val enc1 = crypto.encryptEmbedding(vec)
        val enc2 = crypto.encryptEmbedding(vec)

        assertTrue(enc1.startsWith("KS1:"))
        assertNotEquals("Each AES-GCM encryption must generate a distinct IV", enc1, enc2)

        val dec1 = crypto.decryptEmbedding(enc1)
        val dec2 = crypto.decryptEmbedding(enc2)
        assertNotNull(dec1)
        assertNotNull(dec2)
        assertArrayEquals(vec, dec1!!, 1e-5f)
        assertArrayEquals(vec, dec2!!, 1e-5f)
    }

    @Test
    fun faceRecognitionEngine_matchesClosestEncryptedStudentAboveThreshold() {
        val (crypto, engine) = buildTestCryptoAndEngine()
        val vecA = FloatArray(FaceRecognitionEngine.EMBEDDING_DIMENSION).apply { this[0] = 1f }
        val vecB = FloatArray(FaceRecognitionEngine.EMBEDDING_DIMENSION).apply { this[1] = 1f }

        val students = listOf(
            StudentEntity(
                id = 1,
                fullName = "Inès Benali",
                className = "CP A",
                badgeCode = "HORIZON-001",
                encryptedFaceEmbedding = crypto.encryptEmbedding(vecA),
                embeddingModelVersion = FaceRecognitionEngine.MODEL_VERSION,
                embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
                biometricConsent = true
            ),
            StudentEntity(
                id = 2,
                fullName = "Yanis Bouchareb",
                className = "CP A",
                badgeCode = "HORIZON-002",
                encryptedFaceEmbedding = crypto.encryptEmbedding(vecB),
                embeddingModelVersion = FaceRecognitionEngine.MODEL_VERSION,
                embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
                biometricConsent = true
            )
        )

        val probeNearA = FloatArray(FaceRecognitionEngine.EMBEDDING_DIMENSION).apply {
            this[0] = 0.98f
            this[1] = 0.05f
        }
        val match = engine.findBestMatch(probeNearA, students, 0.72f)
        assertNotNull(match)
        assertEquals("Inès Benali", match?.student?.fullName)

        val unknownProbe = FloatArray(FaceRecognitionEngine.EMBEDDING_DIMENSION).apply { this[25] = 1f }
        val noMatch = engine.findBestMatch(unknownProbe, students, 0.72f)
        assertNull(noMatch)
    }

    @Test
    fun faceRecognitionEngine_respectsConsentActiveStatusAndModelVersion() {
        val (crypto, engine) = buildTestCryptoAndEngine()
        val vec = FloatArray(FaceRecognitionEngine.EMBEDDING_DIMENSION).apply { this[0] = 1f }

        val students = listOf(
            StudentEntity(
                id = 1,
                fullName = "Élève Sans Consentement",
                className = "CP A",
                badgeCode = "HORIZON-010",
                encryptedFaceEmbedding = crypto.encryptEmbedding(vec),
                embeddingModelVersion = FaceRecognitionEngine.MODEL_VERSION,
                embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
                biometricConsent = false
            ),
            StudentEntity(
                id = 2,
                fullName = "Élève Inactif",
                className = "CP A",
                badgeCode = "HORIZON-011",
                encryptedFaceEmbedding = crypto.encryptEmbedding(vec),
                embeddingModelVersion = FaceRecognitionEngine.MODEL_VERSION,
                embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
                isActive = false,
                biometricConsent = true
            ),
            StudentEntity(
                id = 3,
                fullName = "Ancien Modèle",
                className = "CP A",
                badgeCode = "HORIZON-012",
                encryptedFaceEmbedding = crypto.encryptEmbedding(vec),
                embeddingModelVersion = "legacy-v0",
                embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
                biometricConsent = true
            )
        )

        val match = engine.findBestMatch(vec, students, 0.72f)
        assertNull(match)
    }

    @Test
    fun encryptedArchive_exportImportRoundtripAndZeroPhotos() {
        val (crypto, _) = buildTestCryptoAndEngine()
        val vec = sampleEmbedding(7).toList()

        val payload = EncryptedArchivePayload(
            exportedAtMillis = 1_796_290_000_000L,
            includesAttendanceHistory = false,
            modelVersion = FaceRecognitionEngine.MODEL_VERSION,
            embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
            classes = listOf(SchoolClassEntity(id = 1, name = "CP A", level = "CP", teacherName = "Mme Laurent", colorHex = 0xFF3B82F6L)),
            students = listOf(
                ExportedStudentProfile(
                    studentUid = "uid-ines-001",
                    fullName = "Inès Benali",
                    className = "CP A",
                    gender = "F",
                    isActive = true,
                    avatarColorHex = 0xFF5E4CE6L,
                    badgeCode = "HORIZON-001",
                    biometricConsent = true,
                    embeddingModelVersion = FaceRecognitionEngine.MODEL_VERSION,
                    embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
                    faceVector = vec,
                    faceEnrolledAt = 1_796_290_000_000L
                )
            ),
            attendance = emptyList()
        )

        val archiveText = crypto.encryptArchive(payload, "Horizon2026!")
        assertFalse("Archive must be encrypted and not contain plaintext student names", archiveText.contains("Inès Benali"))

        val validResult = crypto.decryptAndVerifyArchive(archiveText, "Horizon2026!")
        assertTrue(validResult is ArchiveInspectionResult.Valid)
        val valid = validResult as ArchiveInspectionResult.Valid
        assertEquals(1, valid.facialProfileCount)
        assertEquals("uid-ines-001", valid.payload.students.first().studentUid)
        assertEquals(FaceRecognitionEngine.EMBEDDING_DIMENSION, valid.payload.students.first().faceVector?.size)
    }

    @Test
    fun encryptedArchive_rejectsWrongPasswordTamperingAndIncompatibleModels() {
        val (crypto, _) = buildTestCryptoAndEngine()
        val vec = sampleEmbedding(2).toList()

        val validPayload = EncryptedArchivePayload(
            exportedAtMillis = 1_796_290_000_000L,
            includesAttendanceHistory = false,
            modelVersion = FaceRecognitionEngine.MODEL_VERSION,
            embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
            classes = emptyList(),
            students = listOf(
                ExportedStudentProfile(
                    studentUid = "uid-1",
                    fullName = "Sara Khelifi",
                    className = "CP B",
                    gender = "F",
                    isActive = true,
                    avatarColorHex = 0xFFEC4899L,
                    badgeCode = "HORIZON-003",
                    biometricConsent = true,
                    embeddingModelVersion = FaceRecognitionEngine.MODEL_VERSION,
                    embeddingDimension = FaceRecognitionEngine.EMBEDDING_DIMENSION,
                    faceVector = vec
                )
            ),
            attendance = emptyList()
        )

        val archiveText = crypto.encryptArchive(validPayload, "MotDePasseValide")

        // 1. Wrong password
        val wrongPwd = crypto.decryptAndVerifyArchive(archiveText, "MauvaisMotDePasse")
        assertTrue(wrongPwd is ArchiveInspectionResult.CorruptedOrWrongPassword)

        // 2. Tampered ciphertext / HMAC rejection
        val envelope = Json { ignoreUnknownKeys = true }.decodeFromString<EncryptedBackupEnvelope>(archiveText)
        val tamperedCipher = envelope.ciphertextBase64.replaceFirstChar {
            if (it == 'A') 'B' else 'A'
        }
        val tamperedJson = Json.encodeToString(envelope.copy(ciphertextBase64 = tamperedCipher))
        val tamperedRes = crypto.decryptAndVerifyArchive(tamperedJson, "MotDePasseValide")
        assertTrue(tamperedRes is ArchiveInspectionResult.CorruptedOrWrongPassword)

        // 3. Incompatible model version
        val oldModelPayload = validPayload.copy(modelVersion = "horizon-face-v0")
        val oldModelArchive = crypto.encryptArchive(oldModelPayload, "MotDePasseValide")
        val oldModelRes = crypto.decryptAndVerifyArchive(oldModelArchive, "MotDePasseValide")
        assertTrue(oldModelRes is ArchiveInspectionResult.IncompatibleModel)

        // 4. Incompatible embedding dimension
        val badDimPayload = validPayload.copy(embeddingDimension = 128)
        val badDimArchive = crypto.encryptArchive(badDimPayload, "MotDePasseValide")
        val badDimRes = crypto.decryptAndVerifyArchive(badDimArchive, "MotDePasseValide")
        assertTrue(badDimRes is ArchiveInspectionResult.IncompatibleDimensions)

        // 5. Invalid format
        val invalidRes = crypto.decryptAndVerifyArchive("{not valid archive}", "MotDePasseValide")
        assertTrue(invalidRes is ArchiveInspectionResult.InvalidFormat)
    }

    @Test
    fun tvCastEvent_serializesExpectedOverlayStatesSafely() {
        val json = Json { ignoreUnknownKeys = true }

        val accepted = TvCastEvent(
            type = "ACCEPTED",
            displayName = "Inès Benali",
            className = "CP A",
            gender = "F",
            timeFormatted = "12:10",
            presentCount = 12,
            remainingCount = 8
        )
        val decodedAccepted = json.decodeFromString<TvCastEvent>(json.encodeToString(accepted))
        assertEquals("ACCEPTED", decodedAccepted.type)
        assertEquals("Inès Benali", decodedAccepted.displayName)

        val unknown = TvCastEvent(type = "UNKNOWN", displayName = "", className = "")
        val decodedUnknown = json.decodeFromString<TvCastEvent>(json.encodeToString(unknown))
        assertEquals("UNKNOWN", decodedUnknown.type)
        assertEquals("", decodedUnknown.displayName)
        assertEquals("", decodedUnknown.className)
    }

    @Test
    fun responsiveBreakpoints_classifyPhonesTabletsAndDesktopsAccurately() {
        // Small, standard, and large phones -> COMPACT (< 600.dp)
        listOf(320.dp, 360.dp, 375.dp, 412.dp, 430.dp, 599.dp).forEach { width ->
            assertEquals("Expected COMPACT for $width", ScreenWidthClass.COMPACT, HorizonBreakpoints.classifyWidth(width))
            assertTrue("Expected phone width for $width", HorizonBreakpoints.isPhoneWidth(width))
        }

        // Tablets -> MEDIUM (600.dp .. 1023.dp)
        listOf(600.dp, 720.dp, 800.dp, 960.dp, 1023.dp).forEach { width ->
            assertEquals("Expected MEDIUM for $width", ScreenWidthClass.MEDIUM, HorizonBreakpoints.classifyWidth(width))
            assertFalse("Tablet width $width must preserve tablet layout", HorizonBreakpoints.isPhoneWidth(width))
        }

        // Large tablets / desktop -> EXPANDED (>= 1024.dp)
        listOf(1024.dp, 1280.dp, 1440.dp).forEach { width ->
            assertEquals("Expected EXPANDED for $width", ScreenWidthClass.EXPANDED, HorizonBreakpoints.classifyWidth(width))
            assertFalse("Desktop width $width must preserve wide layout", HorizonBreakpoints.isPhoneWidth(width))
        }
    }

    @Test
    fun i18n_arabicFrenchEnglishTablesAreCompleteAndDistinct() {
        assertEquals(FrenchStrings, stringsForLanguage("FR"))
        assertEquals(ArabicStrings, stringsForLanguage("AR"))
        assertEquals(ArabicStrings, stringsForLanguage("ar"))
        assertEquals(EnglishStrings, stringsForLanguage("EN"))

        val getters = HorizonStrings::class.java.methods.filter {
            it.parameterCount == 0 && it.returnType == String::class.java && it.name.startsWith("get")
        }
        assertTrue("Expected extensive HorizonStrings getters", getters.size >= 150)

        getters.forEach { getter ->
            val frVal = getter.invoke(FrenchStrings) as String
            val arVal = getter.invoke(ArabicStrings) as String
            val enVal = getter.invoke(EnglishStrings) as String
            assertTrue("French getter ${getter.name} must not be blank", frVal.isNotBlank())
            assertTrue("Arabic getter ${getter.name} must not be blank", arVal.isNotBlank())
            assertTrue("English getter ${getter.name} must not be blank", enVal.isNotBlank())
            if (getter.name !in setOf("getTvButtonLabel", "getCsvButton", "getCastGoogleCastLabel")) {
                assertNotEquals(
                    "Arabic getter ${getter.name} should be translated from French ($frVal)",
                    frVal,
                    arVal
                )
            }
        }

        FaceQualityStatus.entries.forEach { status ->
            assertTrue(status.localizedMessage(ArabicStrings).isNotBlank())
            assertTrue(status.localizedMessage(FrenchStrings).isNotBlank())
            assertTrue(status.localizedMessage(EnglishStrings).isNotBlank())
        }
    }

    @Test
    fun i18n_tvTextsTranslateDefaultsAndPreserveCustomizations() {
        val (arW, arS, arF) = localizedTvTexts(
            rawWelcome = FrenchStrings.tvDefaultWelcome,
            rawSubtitle = FrenchStrings.tvDefaultSubtitle,
            rawFooter = FrenchStrings.tvDefaultFooter,
            strings = ArabicStrings
        )
        assertEquals(ArabicStrings.tvDefaultWelcome, arW)
        assertEquals(ArabicStrings.tvDefaultSubtitle, arS)
        assertEquals(ArabicStrings.tvDefaultFooter, arF)

        val (customW, customS, customF) = localizedTvTexts(
            rawWelcome = "Bon appétit",
            rawSubtitle = FrenchStrings.tvDefaultSubtitle,
            rawFooter = "Menu spécial",
            strings = ArabicStrings
        )
        assertEquals("Bon appétit", customW)
        assertEquals(ArabicStrings.tvDefaultSubtitle, customS)
        assertEquals("Menu spécial", customF)
    }

    @Test
    fun studentEntity_profilePhotoUriDefaultsToNullAndUpdatesCleanly() {
        val student = StudentEntity(
            fullName = "Inès Benali",
            className = "CP A",
            badgeCode = "HORIZON-001"
        )
        assertNull(student.profilePhotoUri)

        val withPhoto = student.copy(profilePhotoUri = "/data/user/0/app/files/profile_photos/photo_1.jpg")
        assertEquals("/data/user/0/app/files/profile_photos/photo_1.jpg", withPhoto.profilePhotoUri)
    }

    @Test
    fun tvCastHttpServer_servesVersionedJpegWithCorsAndStatus() {
        val server = TvCastHttpServer()
        try {
            val port = server.ensureStarted()
            assertTrue("Expected bound port > 0", port > 0)
            assertTrue(server.isRunning)

            // Before a frame is pushed, server responds 503 Service Unavailable cleanly
            val preFrameConn = (java.net.URL("http://127.0.0.1:$port/horizon-tv-0.jpg").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 2000
            }
            assertEquals(503, preFrameConn.responseCode)
            preFrameConn.disconnect()

            val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
            val version = server.updateFrame(fakeJpeg)
            val url = java.net.URL(server.buildFrameUrl("127.0.0.1", version))

            val getConn = (url.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 2000
            }
            assertEquals(200, getConn.responseCode)
            assertEquals("image/jpeg", getConn.contentType)
            assertEquals("*", getConn.getHeaderField("Access-Control-Allow-Origin"))
            val body = getConn.inputStream.use { it.readBytes() }
            assertArrayEquals(fakeJpeg, body)
            getConn.disconnect()

            val headConn = (url.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 2000
                readTimeout = 2000
            }
            assertEquals(200, headConn.responseCode)
            assertEquals("image/jpeg", headConn.contentType)
            headConn.disconnect()

            val optionsConn = (url.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "OPTIONS"
                connectTimeout = 2000
                readTimeout = 2000
            }
            assertEquals(204, optionsConn.responseCode)
            assertEquals("*", optionsConn.getHeaderField("Access-Control-Allow-Origin"))
            optionsConn.disconnect()

            val statusConn = (java.net.URL("http://127.0.0.1:$port/status").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 2000
            }
            assertEquals(200, statusConn.responseCode)
            val statusJson = statusConn.inputStream.bufferedReader().use { it.readText() }
            assertTrue(statusJson.contains("\"version\":$version"))
            statusConn.disconnect()
        } finally {
            server.stop()
            assertFalse(server.isRunning)
        }
    }

    @Test
    fun tvDisplaySnapshot_andCastEventPreserveProfilePhotoAndLanguage() {
        val json = Json { ignoreUnknownKeys = true }
        val ev = TvCastEvent(
            type = "ACCEPTED",
            displayName = "إيناس بن علي",
            className = "CP A",
            gender = "F",
            timeFormatted = "12:35",
            presentCount = 15,
            remainingCount = 5,
            profilePhotoUri = "/data/user/0/app/files/profile_photos/p1.jpg"
        )
        val decoded = json.decodeFromString<TvCastEvent>(json.encodeToString(ev))
        assertEquals("/data/user/0/app/files/profile_photos/p1.jpg", decoded.profilePhotoUri)

        val snapshot = com.example.cast.TvDisplaySnapshot(
            languageCode = "AR",
            schoolName = "متوسطة الإخوة قنيني",
            presentCount = 15,
            remainingCount = 5,
            latestStudentName = decoded.displayName,
            latestStudentPhotoUri = decoded.profilePhotoUri,
            activeEvent = decoded
        )
        assertEquals("AR", snapshot.languageCode)
        assertEquals("متوسطة الإخوة قنيني", snapshot.schoolName)
        assertEquals(decoded, snapshot.activeEvent)
    }

    @Test
    fun voiceAssistantPlayer_buildsExactMarhabanGreetingInFrenchAndArabic() {
        assertEquals(
            "Marhaban Yanis Bouchareb",
            com.example.vision.VoiceAssistantPlayer.buildGreetingPhrase("  Yanis Bouchareb  ", "FR")
        )
        assertEquals(
            "مرحباً إيناس بن علي",
            com.example.vision.VoiceAssistantPlayer.buildGreetingPhrase("إيناس بن علي", "AR")
        )
    }

    @Test
    fun appSettings_defaultsStartWithCleanSchoolSetupAndVoiceEnabled() {
        val defaults = com.example.data.local.AppSettings()
        assertEquals("", defaults.schoolName)
        assertFalse(defaults.schoolSetupCompleted)
        assertTrue(defaults.voiceAssistantEnabled)
        assertEquals("FR", defaults.voiceAssistantLanguage)
    }

    @Test
    fun tvCastHttpServer_servesMjpegLiveStreamWithBoundaryAndJpegChunk() {
        val server = TvCastHttpServer()
        try {
            server.ensureStarted()
            val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 11, 22, 33, 44)
            server.updateFrame(fakeJpeg)

            val streamUrl = java.net.URL(server.buildLiveStreamUrl("127.0.0.1"))
            val conn = (streamUrl.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 2000
            }
            assertEquals(200, conn.responseCode)
            assertEquals(
                "multipart/x-mixed-replace; boundary=${TvCastHttpServer.MJPEG_BOUNDARY}",
                conn.contentType
            )

            val buf = ByteArray(512)
            val bytesRead = conn.inputStream.use { it.read(buf) }
            assertTrue("Expected multipart JPEG chunk bytes", bytesRead > 0)
            val payloadStr = String(buf, 0, bytesRead, Charsets.US_ASCII)
            assertTrue(payloadStr.contains("--${TvCastHttpServer.MJPEG_BOUNDARY}"))
            assertTrue(payloadStr.contains("Content-Type: image/jpeg"))
            assertTrue(payloadStr.contains("Content-Length: ${fakeJpeg.size}"))
            conn.disconnect()
        } finally {
            server.stop()
        }
    }
}
