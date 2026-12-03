package com.example.ui.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.cast.CastConnectionState
import com.example.cast.DiscoveredTvDevice
import com.example.cast.HorizonTvReceiverServer
import com.example.cast.TvCastEvent
import com.example.cast.TvCastManager
import com.example.cast.TvDisplaySnapshot
import com.example.data.local.AppDatabase
import com.example.data.local.AppSettings
import com.example.data.local.ProfilePhotoStorage
import com.example.data.local.SettingsStore
import com.example.data.local.entity.AttendanceEntity
import com.example.data.local.entity.SchoolClassEntity
import com.example.data.local.entity.StudentEntity
import com.example.data.repository.CanteenRepository
import com.example.data.repository.CheckInOutcome
import com.example.data.repository.LocalBackupSummary
import com.example.data.security.ArchiveInspectionResult
import com.example.data.security.EncryptedArchivePayload
import com.example.ui.i18n.HorizonStrings
import com.example.ui.i18n.stringsForLanguage
import com.example.vision.DetectedFaceBox
import com.example.vision.FaceRecognitionEngine
import com.example.vision.SoundFeedbackPlayer
import com.example.vision.VoiceAssistantPlayer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

sealed interface CheckInScreenState {
    data object Detecting : CheckInScreenState
    data class Accepted(
        val student: StudentEntity,
        val record: AttendanceEntity,
        val countdownSeconds: Int
    ) : CheckInScreenState

    data class AlreadyCheckedIn(
        val student: StudentEntity,
        val existingRecord: AttendanceEntity,
        val countdownSeconds: Int
    ) : CheckInScreenState

    data class Unknown(
        val countdownSeconds: Int
    ) : CheckInScreenState
}

data class DailyTrendPoint(
    val dayLabel: String,
    val count: Int
)

data class ClassShareSlice(
    val level: String,
    val count: Int,
    val percentage: Int,
    val colorHex: Long
)

data class HistorySummary(
    val dateKey: String,
    val presentCount: Int,
    val absentCount: Int,
    val attendanceRatePercent: Int,
    val rows: List<HistoryRow>
)

data class HistoryRow(
    val student: StudentEntity,
    val isPresent: Boolean,
    val timeFormatted: String?,
    val method: String?
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    private val settingsStore = SettingsStore(application)
    val repository = CanteenRepository(application, database, settingsStore)
    val faceEngine = FaceRecognitionEngine(repository.cryptoManager)
    private val voicePlayer = VoiceAssistantPlayer(application)

    val tvCastManager = TvCastManager(application)
    val tvReceiverServer = HorizonTvReceiverServer(application)

    val castState: StateFlow<CastConnectionState> = tvCastManager.state
    val tvReceiverListening: StateFlow<Boolean> = tvReceiverServer.isListening

    private val initialSettings = repository.getFastInitialSettings()

    val settings: StateFlow<AppSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initialSettings)

    val classes: StateFlow<List<SchoolClassEntity>> = repository.allClasses
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val students: StateFlow<List<StudentEntity>> = repository.allStudents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allAttendance: StateFlow<List<AttendanceEntity>> = repository.allAttendance
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val todayKey: String
        get() = CanteenRepository.currentDateKey()

    val todayAttendance: StateFlow<List<AttendanceEntity>> =
        repository.observeAttendanceForDate(todayKey)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val latestTodayAttendance: StateFlow<AttendanceEntity?> =
        repository.observeLatestAttendanceForDate(todayKey)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _currentTime = MutableStateFlow(formatTimeNow())
    val currentTime: StateFlow<String> = _currentTime.asStateFlow()

    private val _currentShortDate = MutableStateFlow(formatShortDate(initialSettings.language))
    val currentShortDate: StateFlow<String> = _currentShortDate.asStateFlow()

    private val _currentFullDate = MutableStateFlow(formatFullDate(initialSettings.language))
    val currentFullDate: StateFlow<String> = _currentFullDate.asStateFlow()

    private val _checkInState = MutableStateFlow<CheckInScreenState>(CheckInScreenState.Detecting)
    val checkInState: StateFlow<CheckInScreenState> = _checkInState.asStateFlow()

    private val _isCameraScanningActive = MutableStateFlow(false)
    val isCameraScanningActive: StateFlow<Boolean> = _isCameraScanningActive.asStateFlow()

    private val _detectedFaceBoxes = MutableStateFlow<List<DetectedFaceBox>>(emptyList())
    val detectedFaceBoxes: StateFlow<List<DetectedFaceBox>> = _detectedFaceBoxes.asStateFlow()

    // Active full-screen TV overlay event (auto-returns to TV welcome home screen after ~4s)
    private val _activeTvOverlayEvent = MutableStateFlow<TvCastEvent?>(null)
    val activeTvOverlayEvent: StateFlow<TvCastEvent?> = _activeTvOverlayEvent.asStateFlow()

    private val _remoteLiveStreamUrl = MutableStateFlow<String?>(null)
    val remoteLiveStreamUrl: StateFlow<String?> = _remoteLiveStreamUrl.asStateFlow()

    private val _zeroPhotosVerified = MutableStateFlow(true)
    val zeroPhotosVerified: StateFlow<Boolean> = _zeroPhotosVerified.asStateFlow()

    private var autoReturnJob: Job? = null
    private var tvOverlayClearJob: Job? = null

    private val _selectedHistoryDate = MutableStateFlow(todayKey)
    val selectedHistoryDate: StateFlow<String> = _selectedHistoryDate.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val selectedDateAttendance = _selectedHistoryDate
        .flatMapLatest { dateKey -> repository.observeAttendanceForDate(dateKey) }

    val historySummary: StateFlow<HistorySummary> = combine(
        students,
        selectedDateAttendance,
        _selectedHistoryDate
    ) { allStudents, records, dateKey ->
        val active = allStudents.filter { it.isActive }
        val byStudentId = records.associateBy { it.studentId }
        val rows = active.map { stu ->
            val rec = byStudentId[stu.id]
            HistoryRow(
                student = stu,
                isPresent = rec != null,
                timeFormatted = rec?.timeFormatted,
                method = rec?.method
            )
        }.sortedWith(
            compareByDescending<HistoryRow> { it.isPresent }
                .thenByDescending { it.timeFormatted ?: "" }
                .thenBy { it.student.fullName }
        )
        val present = rows.count { it.isPresent }
        val absent = (active.size - present).coerceAtLeast(0)
        val rate = if (active.isNotEmpty()) ((present * 100f) / active.size).toInt() else 0
        HistorySummary(
            dateKey = dateKey,
            presentCount = present,
            absentCount = absent,
            attendanceRatePercent = rate,
            rows = rows
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        HistorySummary(todayKey, 0, 0, 0, emptyList())
    )

    val weeklyTrend: StateFlow<List<DailyTrendPoint>> = combine(
        allAttendance,
        settings.map { it.language }.distinctUntilChanged()
    ) { records, language ->
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE)
        val locale = localeForLanguage(language)
        val shortDayFmt = SimpleDateFormat("EEE", locale)
        val countsByDate = records.groupingBy { it.dateKey }.eachCount()
        (6 downTo 0).map { daysAgo ->
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysAgo) }
            val key = dayFmt.format(cal.time)
            val rawLabel = shortDayFmt.format(cal.time).replace(".", "")
            val label = if (language.equals("AR", ignoreCase = true)) {
                rawLabel
            } else {
                rawLabel.replaceFirstChar { it.uppercase() }.take(3)
            }
            DailyTrendPoint(dayLabel = label, count = countsByDate[key] ?: 0)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val classDistribution: StateFlow<List<ClassShareSlice>> = combine(
        students,
        todayAttendance
    ) { allStudents, records ->
        val active = allStudents.filter { it.isActive }
        val levelPalette = mapOf(
            "CP" to 0xFF3B82F6L,
            "CE1" to 0xFF22C55EL,
            "CE2" to 0xFF06B6D4L,
            "CM1" to 0xFFF59E0BL,
            "CM2" to 0xFF8B5CF6L
        )
        val grouped = if (records.isNotEmpty()) {
            records.groupBy { it.className.substringBefore(" ") }
        } else {
            active.groupBy { it.className.substringBefore(" ") }
        }
        val total = grouped.values.sumOf { it.size }.coerceAtLeast(1)
        grouped.entries.sortedByDescending { it.value.size }.map { (level, list) ->
            val pct = ((list.size * 100f) / total).toInt()
            ClassShareSlice(
                level = level,
                count = list.size,
                percentage = pct,
                colorHex = levelPalette[level] ?: 0xFF5E4CE6L
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _backups = MutableStateFlow<List<LocalBackupSummary>>(emptyList())
    val backups: StateFlow<List<LocalBackupSummary>> = _backups.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    init {
        viewModelScope.launch {
            settings.map { it.language }.distinctUntilChanged().collect { lang ->
                tvCastManager.updateLanguage(lang)
                _currentTime.value = formatTimeNow()
                _currentShortDate.value = formatShortDate(lang)
                _currentFullDate.value = formatFullDate(lang)
            }
        }
        viewModelScope.launch {
            while (true) {
                val lang = settings.value.language
                _currentTime.value = formatTimeNow()
                _currentShortDate.value = formatShortDate(lang)
                _currentFullDate.value = formatFullDate(lang)
                delay(10_000L)
            }
        }
        viewModelScope.launch {
            combine(
                settings,
                students,
                todayAttendance,
                latestTodayAttendance
            ) { currentSettings, allStudents, todayList, latestRecord ->
                buildTvSnapshot(
                    currentSettings = currentSettings,
                    allStudents = allStudents,
                    todayList = todayList,
                    latestRecord = latestRecord,
                    activeEvent = _activeTvOverlayEvent.value
                )
            }.collect { snapshot ->
                tvCastManager.updateTvSnapshot(snapshot, pushToActiveCast = false)
            }
        }
        viewModelScope.launch {
            tvReceiverServer.incomingEvents.collect { incoming ->
                if (incoming.type == "STREAM_STATUS") {
                    _remoteLiveStreamUrl.value = incoming.liveStreamUrl
                } else {
                    if (incoming.liveStreamUrl != null) {
                        _remoteLiveStreamUrl.value = incoming.liveStreamUrl
                    }
                    showTvOverlayEvent(incoming)
                }
            }
        }
        refreshBackups()
        verifyPhotoPrivacy()
    }

    private fun currentStrings(): HorizonStrings = stringsForLanguage(settings.value.language)

    fun verifyPhotoPrivacy() {
        viewModelScope.launch {
            _zeroPhotosVerified.value = repository.verifyZeroStoredPhotos()
        }
    }

    fun setCameraScanningActive(active: Boolean) {
        _isCameraScanningActive.value = active
        if (!active) {
            _detectedFaceBoxes.value = emptyList()
        }
        tvCastManager.setCameraStreamingActive(active)
    }

    fun updateLiveCameraFrame(bitmap: Bitmap) {
        if (!_isCameraScanningActive.value || !tvCastManager.isAnyTvConnected()) {
            bitmap.recycle()
            return
        }
        tvCastManager.pushLiveCameraFrame(
            cameraBitmap = bitmap,
            mirror = settings.value.useFrontCamera,
            snapshot = buildTvSnapshot(),
            faceBoxes = _detectedFaceBoxes.value
        )
    }

    fun updateDetectedFaceBoxes(boxes: List<DetectedFaceBox>) {
        if (_detectedFaceBoxes.value.isEmpty() && boxes.isEmpty()) return
        _detectedFaceBoxes.value = boxes
    }

    fun onLiveFaceCaptured(descriptor: FloatArray) {
        if (_checkInState.value !is CheckInScreenState.Detecting) return

        viewModelScope.launch {
            val currentSettings = settings.value
            val all = repository.getAllStudentsOnce()
            val match = faceEngine.findBestMatch(
                probe = descriptor,
                students = all,
                threshold = currentSettings.confidenceThreshold
            )
            if (match != null) {
                processStudentCheckIn(match.student, method = "FACIAL")
            } else {
                triggerUnknownResult()
            }
        }
    }

    fun onQrBadgeScanned(badgeCode: String) {
        if (_checkInState.value !is CheckInScreenState.Detecting) return
        viewModelScope.launch {
            val student = repository.getStudentByBadgeCode(badgeCode.trim())
            if (student != null) {
                processStudentCheckIn(student, method = "QR_BADGE")
            } else {
                triggerUnknownResult()
            }
        }
    }

    fun triggerManualCheckIn(student: StudentEntity, method: String = "MANUEL") {
        viewModelScope.launch {
            processStudentCheckIn(student, method)
        }
    }

    fun triggerUnknownDemo() {
        triggerUnknownResult()
    }

    private suspend fun processStudentCheckIn(student: StudentEntity, method: String) {
        val soundOn = settings.value.soundEnabled
        val delaySecs = settings.value.autoReturnSeconds.coerceIn(2, 6)
        val allActiveCount = repository.getAllStudentsOnce().count { it.isActive }
        when (val outcome = repository.performCheckIn(student, method, todayKey)) {
            is CheckInOutcome.Accepted -> {
                SoundFeedbackPlayer.playAccepted(soundOn)
                voicePlayer.speakStudentGreeting(
                    studentFullName = outcome.student.fullName,
                    enabled = settings.value.voiceAssistantEnabled,
                    voiceLanguage = settings.value.voiceAssistantLanguage
                )
                startAutoReturnCountdown { sec ->
                    CheckInScreenState.Accepted(outcome.student, outcome.record, sec)
                }
                _checkInState.value = CheckInScreenState.Accepted(outcome.student, outcome.record, delaySecs)

                val presentCount = todayAttendance.value.size + 1
                val tvEvent = TvCastEvent(
                    type = "ACCEPTED",
                    displayName = outcome.student.fullName,
                    className = outcome.student.className,
                    gender = outcome.student.gender,
                    timeFormatted = outcome.record.timeFormatted,
                    presentCount = presentCount,
                    remainingCount = (allActiveCount - presentCount).coerceAtLeast(0),
                    profilePhotoUri = outcome.student.profilePhotoUri
                )
                broadcastAndDisplayTvEvent(tvEvent)
            }
            is CheckInOutcome.AlreadyCheckedIn -> {
                SoundFeedbackPlayer.playAlreadyCheckedIn(soundOn)
                startAutoReturnCountdown { sec ->
                    CheckInScreenState.AlreadyCheckedIn(outcome.student, outcome.existingRecord, sec)
                }
                _checkInState.value = CheckInScreenState.AlreadyCheckedIn(
                    outcome.student,
                    outcome.existingRecord,
                    delaySecs
                )

                val presentCount = todayAttendance.value.size
                val tvEvent = TvCastEvent(
                    type = "ALREADY_CHECKED_IN",
                    displayName = outcome.student.fullName,
                    className = outcome.student.className,
                    gender = outcome.student.gender,
                    timeFormatted = outcome.existingRecord.timeFormatted,
                    presentCount = presentCount,
                    remainingCount = (allActiveCount - presentCount).coerceAtLeast(0),
                    profilePhotoUri = outcome.student.profilePhotoUri
                )
                broadcastAndDisplayTvEvent(tvEvent)
            }
            CheckInOutcome.Unknown -> triggerUnknownResult()
        }
    }

    private fun triggerUnknownResult() {
        SoundFeedbackPlayer.playUnknown(settings.value.soundEnabled)
        val delaySecs = settings.value.autoReturnSeconds.coerceIn(2, 6)
        startAutoReturnCountdown { sec ->
            CheckInScreenState.Unknown(sec)
        }
        _checkInState.value = CheckInScreenState.Unknown(delaySecs)

        broadcastAndDisplayTvEvent(
            TvCastEvent(
                type = "UNKNOWN",
                displayName = "",
                className = "",
                presentCount = todayAttendance.value.size
            )
        )
    }

    private fun buildTvSnapshot(
        currentSettings: AppSettings = settings.value,
        allStudents: List<StudentEntity> = students.value,
        todayList: List<AttendanceEntity> = todayAttendance.value,
        latestRecord: AttendanceEntity? = latestTodayAttendance.value,
        activeEvent: TvCastEvent? = _activeTvOverlayEvent.value
    ): TvDisplaySnapshot {
        val activeStudents = allStudents.filter { it.isActive }
        val presentCount = todayList.size
        val remainingCount = (activeStudents.size - presentCount).coerceAtLeast(0)
        val latestStu = latestRecord?.let { rec -> allStudents.find { it.id == rec.studentId } }
        return TvDisplaySnapshot(
            schoolName = currentSettings.schoolName,
            languageCode = currentSettings.language,
            tvWelcomeTitle = currentSettings.tvWelcomeTitle,
            tvWelcomeSubtitle = currentSettings.tvWelcomeSubtitle,
            tvFooterMessage = currentSettings.tvFooterMessage,
            tvShowClass = currentSettings.tvShowClass,
            tvShowRemainingCount = currentSettings.tvShowRemainingCount,
            fullDate = _currentFullDate.value,
            currentTime = _currentTime.value,
            presentCount = presentCount,
            remainingCount = remainingCount,
            latestStudentName = latestRecord?.studentName,
            latestStudentClass = latestRecord?.className,
            latestStudentGender = latestRecord?.gender,
            latestStudentAvatarColorHex = latestStu?.avatarColorHex,
            latestStudentPhotoUri = latestStu?.profilePhotoUri,
            activeEvent = activeEvent
        )
    }

    private fun broadcastAndDisplayTvEvent(event: TvCastEvent) {
        val snapshot = buildTvSnapshot(activeEvent = event)
        tvCastManager.sendCheckInEvent(event, snapshot)
        showTvOverlayEvent(event)
    }

    private fun showTvOverlayEvent(event: TvCastEvent) {
        _activeTvOverlayEvent.value = event
        tvOverlayClearJob?.cancel()
        tvOverlayClearJob = viewModelScope.launch {
            delay(4200L)
            _activeTvOverlayEvent.value = null
            tvCastManager.updateTvSnapshot(buildTvSnapshot(activeEvent = null), pushToActiveCast = true)
        }
    }

    fun sendTestTvBroadcast() {
        val strings = currentStrings()
        val sample = students.value.firstOrNull { it.isActive }
        val event = TvCastEvent(
            type = "ACCEPTED",
            displayName = sample?.fullName ?: strings.tvTestStudentName,
            className = sample?.className ?: strings.tvTestClassName,
            gender = sample?.gender ?: "F",
            timeFormatted = formatTimeNow(),
            presentCount = todayAttendance.value.size,
            remainingCount = (students.value.count { it.isActive } - todayAttendance.value.size).coerceAtLeast(0),
            profilePhotoUri = sample?.profilePhotoUri
        )
        broadcastAndDisplayTvEvent(event)
    }

    fun startCastDiscovery() = tvCastManager.startDiscovery()
    fun stopCastDiscovery() = tvCastManager.stopDiscovery()
    fun connectCastDevice(device: DiscoveredTvDevice) = tvCastManager.connectToDevice(device)
    fun connectCastIp(ip: String) = tvCastManager.connectDirectLocalIp(ip)
    fun disconnectCast() = tvCastManager.disconnect()

    fun startTvReceiverServer() = tvReceiverServer.start()
    fun stopTvReceiverServer() = tvReceiverServer.stop()

    fun getLocalWifiIpAddress(): String {
        return TvCastManager.resolveWifiLanIpv4Address(getApplication()) ?: "Wi-Fi local"
    }

    private fun startAutoReturnCountdown(builder: (Int) -> CheckInScreenState) {
        autoReturnJob?.cancel()
        val total = settings.value.autoReturnSeconds.coerceIn(2, 6)
        autoReturnJob = viewModelScope.launch {
            for (sec in total downTo 1) {
                _checkInState.value = builder(sec)
                delay(1000L)
            }
            _checkInState.value = CheckInScreenState.Detecting
        }
    }

    fun returnToDetection() {
        autoReturnJob?.cancel()
        _checkInState.value = CheckInScreenState.Detecting
    }

    fun pauseAutoReturn() {
        autoReturnJob?.cancel()
    }

    fun setHistoryDate(dateKey: String) {
        _selectedHistoryDate.value = dateKey
    }

    suspend fun savePickedProfilePhoto(sourceUri: Uri): String? =
        ProfilePhotoStorage.savePickedPhoto(getApplication(), sourceUri)

    suspend fun saveStudentAndReturnId(student: StudentEntity): Int {
        val id = repository.upsertStudent(student).toInt()
        _snackbarMessage.value = String.format(currentStrings().snackStudentSavedFmt, student.fullName)
        return id
    }

    fun saveStudent(student: StudentEntity) {
        viewModelScope.launch {
            repository.upsertStudent(student)
            _snackbarMessage.value = String.format(currentStrings().snackStudentSavedFmt, student.fullName)
        }
    }

    fun enrollEncryptedFaceVector(studentId: Int, encryptedEmbedding: String) {
        viewModelScope.launch {
            val updated = repository.enrollStudentEmbedding(studentId, encryptedEmbedding)
            verifyPhotoPrivacy()
            if (updated != null) {
                _snackbarMessage.value = String.format(currentStrings().snackFaceEnrolledFmt, updated.fullName)
            }
        }
    }

    fun clearStudentFaceVector(student: StudentEntity) {
        viewModelScope.launch {
            repository.upsertStudent(
                student.copy(
                    encryptedFaceEmbedding = null,
                    embeddingModelVersion = null,
                    embeddingDimension = 0,
                    faceEnrolledAt = null
                )
            )
            _snackbarMessage.value = String.format(currentStrings().snackFaceClearedFmt, student.fullName)
        }
    }

    fun deleteStudent(student: StudentEntity) {
        viewModelScope.launch {
            repository.deleteStudent(student)
            _snackbarMessage.value = String.format(currentStrings().snackStudentDeletedFmt, student.fullName)
        }
    }

    fun addClass(name: String, level: String, teacherName: String) {
        viewModelScope.launch {
            val color = when (level) {
                "CP" -> 0xFF3B82F6L
                "CE1" -> 0xFF22C55EL
                "CE2" -> 0xFF06B6D4L
                "CM1" -> 0xFFF59E0BL
                else -> 0xFF8B5CF6L
            }
            val strings = currentStrings()
            repository.insertClass(
                SchoolClassEntity(
                    name = name.trim(),
                    level = level.trim(),
                    teacherName = teacherName.trim().ifEmpty { strings.defaultTeacherName },
                    colorHex = color
                )
            )
            _snackbarMessage.value = String.format(strings.snackClassAddedFmt, name)
        }
    }

    fun updateClass(oldClass: SchoolClassEntity, newName: String, newLevel: String, newTeacher: String) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return
        val levelClean = newLevel.trim().ifEmpty { oldClass.level }
        val color = when (levelClean) {
            "CP" -> 0xFF3B82F6L
            "CE1" -> 0xFF22C55EL
            "CE2" -> 0xFF06B6D4L
            "CM1" -> 0xFFF59E0BL
            else -> 0xFF8B5CF6L
        }
        viewModelScope.launch {
            val strings = currentStrings()
            val updated = oldClass.copy(
                name = cleanName,
                level = levelClean,
                teacherName = newTeacher.trim().ifEmpty { strings.defaultTeacherName },
                colorHex = color
            )
            repository.updateClass(oldClass.name, updated)
            _snackbarMessage.value = String.format(strings.snackClassUpdatedFmt, cleanName)
        }
    }

    fun deleteClass(schoolClass: SchoolClassEntity) {
        viewModelScope.launch {
            repository.deleteClass(schoolClass)
            _snackbarMessage.value = String.format(currentStrings().snackClassDeletedFmt, schoolClass.name)
        }
    }

    fun saveSchoolSetup(schoolName: String, language: String) {
        val updated = settings.value.copy(
            schoolName = schoolName.trim(),
            schoolSetupCompleted = true,
            language = language,
            voiceAssistantLanguage = if (language.equals("AR", ignoreCase = true)) "AR" else settings.value.voiceAssistantLanguage
        )
        saveSettings(updated)
    }

    fun saveSettings(newSettings: AppSettings) {
        viewModelScope.launch {
            repository.saveSettings(newSettings)
            tvCastManager.updateLanguage(newSettings.language)
            _currentTime.value = formatTimeNow()
            _currentShortDate.value = formatShortDate(newSettings.language)
            _currentFullDate.value = formatFullDate(newSettings.language)
            tvCastManager.updateTvSnapshot(
                buildTvSnapshot(currentSettings = newSettings, activeEvent = _activeTvOverlayEvent.value),
                pushToActiveCast = true
            )
            _snackbarMessage.value = stringsForLanguage(newSettings.language).snackSettingsSaved
        }
    }

    suspend fun generateEncryptedArchive(
        password: String,
        includeAttendanceHistory: Boolean
    ): String = repository.createEncryptedBackupArchive(password, includeAttendanceHistory)

    fun saveEncryptedLocalSnapshot(password: String, includeAttendanceHistory: Boolean) {
        viewModelScope.launch {
            val summary = repository.saveEncryptedLocalSnapshot(password, includeAttendanceHistory)
            refreshBackups()
            _snackbarMessage.value = String.format(currentStrings().snackLocalBackupCreatedFmt, summary.studentCount)
        }
    }

    fun inspectArchive(rawText: String, password: String): ArchiveInspectionResult =
        repository.inspectEncryptedArchive(rawText, password)

    suspend fun readLocalBackup(fileName: String): String? =
        repository.readLocalBackupText(fileName)

    fun applyValidatedArchive(payload: EncryptedArchivePayload) {
        viewModelScope.launch {
            val restoredCount = repository.applyValidatedArchive(payload)
            verifyPhotoPrivacy()
            _snackbarMessage.value = String.format(currentStrings().snackArchiveImportedFmt, restoredCount)
        }
    }

    fun refreshBackups() {
        viewModelScope.launch {
            _backups.value = repository.listLocalBackups()
        }
    }

    fun purgeBiometrics() {
        viewModelScope.launch {
            val count = repository.purgeAllBiometricVectors()
            _snackbarMessage.value = String.format(currentStrings().snackBiometricsPurgedFmt, count)
        }
    }

    suspend fun generateCsvExport(dateKey: String? = null): String =
        repository.createAttendanceCsv(dateKey)

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        faceEngine.close()
        voicePlayer.release()
        tvCastManager.release()
        tvReceiverServer.stop()
    }

    companion object {
        fun localeForLanguage(languageCode: String): Locale = when (languageCode.uppercase()) {
            "AR" -> Locale.forLanguageTag("ar-u-nu-latn")
            "EN" -> Locale.ENGLISH
            else -> Locale.FRANCE
        }

        fun formatTimeNow(): String =
            SimpleDateFormat("HH:mm", Locale.US).format(Date())

        fun formatShortDate(languageCode: String = "FR"): String {
            val raw = SimpleDateFormat("EEE dd MMM yyyy", localeForLanguage(languageCode)).format(Date())
            return if (languageCode.equals("AR", ignoreCase = true)) {
                raw
            } else {
                raw.split(" ").joinToString(" ") { part ->
                    part.replaceFirstChar { it.uppercase() }
                }
            }
        }

        fun formatFullDate(languageCode: String = "FR"): String {
            val raw = SimpleDateFormat("EEEE d MMM yyyy", localeForLanguage(languageCode)).format(Date())
            return if (languageCode.equals("AR", ignoreCase = true)) {
                raw
            } else {
                raw.split(" ").joinToString(" ") { part ->
                    part.replaceFirstChar { it.uppercase() }
                }
            }
        }
    }
}
