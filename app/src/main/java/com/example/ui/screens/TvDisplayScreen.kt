package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.cast.LOCAL_TV_PORT
import com.example.cast.TvCastEvent
import com.example.data.local.AppSettings
import com.example.data.local.entity.AttendanceEntity
import com.example.data.local.entity.StudentEntity
import com.example.ui.components.ResultSunbeamBackdrop
import com.example.ui.components.ResultTone
import com.example.ui.components.StudentAvatar
import com.example.ui.components.TvCampusBackdrop
import com.example.ui.i18n.LocalHorizonStrings
import com.example.ui.i18n.localizedTvTexts
import com.example.ui.theme.AcceptedGreenDark
import com.example.ui.theme.AcceptedGreenMid
import com.example.ui.theme.ErrorRedDark
import com.example.ui.theme.ErrorRedMid
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.PacificoScriptFamily
import com.example.ui.theme.PrimaryViolet
import com.example.ui.theme.SidebarNavyTop
import com.example.ui.theme.TextPrimaryNavy
import com.example.ui.theme.TextSecondarySlate
import com.example.ui.theme.WarningOrangeDark
import com.example.ui.theme.WarningOrangeMid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun TvDisplayScreen(
    settings: AppSettings,
    fullDate: String,
    currentTime: String,
    presentCount: Int,
    remainingCount: Int,
    latestAttendance: AttendanceEntity?,
    latestStudent: StudentEntity?,
    activeOverlayEvent: TvCastEvent?,
    remoteLiveStreamUrl: String?,
    isReceiverListening: Boolean,
    localIpAddress: String,
    onStartReceiver: () -> Unit,
    onStopReceiver: () -> Unit,
    onExitTvMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onExitTvMode() }

    val strings = LocalHorizonStrings.current
    val resolvedSchoolName = settings.schoolName.ifBlank { strings.appName }
    val (welcomeTitle, welcomeSubtitle, footerMessage) = localizedTvTexts(
        settings.tvWelcomeTitle,
        settings.tvWelcomeSubtitle,
        settings.tvFooterMessage,
        strings
    )

    var liveFrameBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(remoteLiveStreamUrl) {
        val urlString = remoteLiveStreamUrl
        if (urlString.isNullOrBlank()) {
            liveFrameBitmap = null
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
            while (isActive) {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2000
                        readTimeout = 2000
                        requestMethod = "GET"
                    }
                    val stream = BufferedInputStream(conn.inputStream, 16_384)
                    while (isActive) {
                        val contentLength = readMjpegFrameLength(stream) ?: break
                        if (contentLength <= 0 || contentLength > 4_000_000) break
                        val jpegBytes = ByteArray(contentLength)
                        var offset = 0
                        while (offset < contentLength) {
                            val read = stream.read(jpegBytes, offset, contentLength - offset)
                            if (read <= 0) break
                            offset += read
                        }
                        if (offset == contentLength) {
                            val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                            if (decoded != null) {
                                liveFrameBitmap = decoded.asImageBitmap()
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // Retry cleanly while remote stream URL remains active
                } finally {
                    runCatching { conn?.disconnect() }
                }
                delay(400L)
            }
        }
    }

    DisposableEffect(Unit) {
        onStartReceiver()
        onDispose { onStopReceiver() }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0A1647))
            .testTag("tv_display_screen"),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isPortraitPhone = maxWidth < maxHeight
            val containerModifier = if (isPortraitPhone) {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .align(Alignment.Center)
            } else {
                Modifier.fillMaxSize()
            }

            Box(modifier = containerModifier) {
                val activeLive = liveFrameBitmap
                if (activeLive != null && !remoteLiveStreamUrl.isNullOrBlank()) {
                    Image(
                        bitmap = activeLive,
                        contentDescription = strings.tvLiveStreamBadge,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.45f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(16.dp)
                            .clip(CircleShape)
                            .testTag("tv_exit_button")
                            .clickable { onExitTvMode() }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = strings.tvExitDesc,
                            tint = Color.White,
                            modifier = Modifier
                                .padding(10.dp)
                                .size(22.dp)
                        )
                    }
                } else {
                    TvCampusBackdrop()

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .let { if (!isPortraitPhone) it.statusBarsPadding().navigationBarsPadding() else it },
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // Top bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = if (isPortraitPhone) 12.dp else 24.dp,
                                vertical = if (isPortraitPhone) 8.dp else 14.dp
                            ),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.School,
                                    contentDescription = resolvedSchoolName,
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isPortraitPhone) 22.dp else 44.dp)
                                )
                                Spacer(modifier = Modifier.width(if (isPortraitPhone) 6.dp else 12.dp))
                                Column {
                                    Text(
                                        text = resolvedSchoolName,
                                        color = Color.White,
                                        fontSize = if (isPortraitPhone) 13.sp else 26.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = strings.schoolSubtitle,
                                        color = Color.White.copy(alpha = 0.88f),
                                        fontSize = if (isPortraitPhone) 9.sp else 15.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                            if (isReceiverListening && !isPortraitPhone) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color.Black.copy(alpha = 0.30f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Wifi,
                                            contentDescription = null,
                                            tint = AcceptedGreenMid,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = String.format(strings.tvReceiverActiveFmt, localIpAddress, LOCAL_TV_PORT),
                                            color = Color.White,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = fullDate,
                                    color = Color.White,
                                    fontSize = if (isPortraitPhone) 9.sp else 18.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = currentTime,
                                    color = Color.White,
                                    fontSize = if (isPortraitPhone) 16.sp else 40.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    lineHeight = if (isPortraitPhone) 18.sp else 42.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(if (isPortraitPhone) 6.dp else 12.dp))
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.28f),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .testTag("tv_exit_button")
                                    .clickable { onExitTvMode() }
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = strings.tvExitDesc,
                                    tint = Color.White,
                                    modifier = Modifier
                                        .padding(if (isPortraitPhone) 6.dp else 8.dp)
                                        .size(if (isPortraitPhone) 16.dp else 20.dp)
                                )
                            }
                        }
                    }

                    // Middle Hero
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = if (isPortraitPhone) 12.dp else 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1.1f),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = welcomeTitle,
                                fontFamily = if (strings.languageCode == "AR") MaterialTheme.typography.displayLarge.fontFamily else PacificoScriptFamily,
                                fontWeight = if (strings.languageCode == "AR") FontWeight.ExtraBold else FontWeight.Normal,
                                color = Color.White,
                                fontSize = if (isPortraitPhone) 24.sp else 58.sp,
                                lineHeight = if (isPortraitPhone) 28.sp else 68.sp
                            )
                            Canvas(
                                modifier = Modifier
                                    .width(if (isPortraitPhone) 100.dp else 240.dp)
                                    .height(if (isPortraitPhone) 8.dp else 14.dp)
                            ) {
                                val path = Path().apply {
                                    moveTo(0f, size.height * 0.7f)
                                    quadraticTo(
                                        size.width * 0.45f,
                                        0f,
                                        size.width,
                                        size.height * 0.55f
                                    )
                                }
                                drawPath(
                                    path = path,
                                    color = GoldAccent,
                                    style = Stroke(width = (if (isPortraitPhone) 3.dp else 5.dp).toPx(), cap = StrokeCap.Round)
                                )
                            }
                            Spacer(modifier = Modifier.height(if (isPortraitPhone) 2.dp else 4.dp))
                            Text(
                                text = welcomeSubtitle,
                                color = Color.White,
                                fontSize = if (isPortraitPhone) 11.sp else 24.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.width(if (isPortraitPhone) 8.dp else 16.dp))

                        AnimatedContent(
                            targetState = latestAttendance,
                            transitionSpec = {
                                (fadeIn(tween(260)) + scaleIn(
                                    initialScale = 0.90f,
                                    animationSpec = spring()
                                )).togetherWith(fadeOut(tween(150)))
                            },
                            label = "tvLatestCheckIn",
                            modifier = Modifier.weight(1f)
                        ) { latest ->
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = Color(0xFFFFFBEB).copy(alpha = 0.92f),
                                shadowElevation = 10.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(
                                        horizontal = if (isPortraitPhone) 12.dp else 20.dp,
                                        vertical = if (isPortraitPhone) 10.dp else 16.dp
                                    )
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = PrimaryViolet,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = strings.tvLatestCheckIn,
                                            color = TextSecondarySlate,
                                            fontSize = if (isPortraitPhone) 11.sp else 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    if (latest != null) {
                                        val isGirl = latest.gender == "F"
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            StudentAvatar(
                                                student = latestStudent,
                                                size = if (isPortraitPhone) 36.dp else 72.dp,
                                                borderColor = Color.White,
                                                borderWidth = if (isPortraitPhone) 2.dp else 3.dp
                                            )
                                            Spacer(modifier = Modifier.width(if (isPortraitPhone) 8.dp else 12.dp))
                                            Column {
                                                Text(
                                                    text = latest.studentName,
                                                    color = TextPrimaryNavy,
                                                    fontSize = if (isPortraitPhone) 11.sp else 21.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (settings.tvShowClass) {
                                                    Text(
                                                        text = latest.className,
                                                        color = TextSecondarySlate,
                                                        fontSize = if (isPortraitPhone) 10.sp else 16.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                                Spacer(modifier = Modifier.height(if (isPortraitPhone) 3.dp else 6.dp))
                                                Surface(
                                                    shape = RoundedCornerShape(50),
                                                    color = AcceptedGreenMid
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(
                                                            horizontal = if (isPortraitPhone) 7.dp else 10.dp,
                                                            vertical = if (isPortraitPhone) 2.dp else 4.dp
                                                        ),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Check,
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(if (isPortraitPhone) 10.dp else 14.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = if (isGirl) strings.presentFemaleShort else strings.presentMaleShort,
                                                            color = Color.White,
                                                            fontSize = if (isPortraitPhone) 9.sp else 13.sp,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        Text(
                                            text = strings.tvWaitingFirstStudent,
                                            color = TextSecondarySlate,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bottom Counters + Footer Ticker
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = if (isPortraitPhone) 12.dp else 24.dp,
                                    vertical = if (isPortraitPhone) 4.dp else 10.dp
                                ),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TvCounterPill(
                                count = presentCount,
                                label = strings.tvCheckedInToday,
                                compact = isPortraitPhone
                            )
                            if (settings.tvShowRemainingCount) {
                                Spacer(modifier = Modifier.width(if (isPortraitPhone) 10.dp else 18.dp))
                                TvCounterPill(
                                    count = remainingCount,
                                    label = strings.tvRemaining,
                                    compact = isPortraitPhone
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SidebarNavyTop.copy(alpha = 0.92f))
                                .padding(vertical = if (isPortraitPhone) 4.dp else 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = null,
                                    tint = GoldAccent,
                                    modifier = Modifier.size(if (isPortraitPhone) 12.dp else 16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = footerMessage,
                                    color = Color.White,
                                    fontSize = if (isPortraitPhone) 10.sp else 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = null,
                                    tint = GoldAccent,
                                    modifier = Modifier.size(if (isPortraitPhone) 12.dp else 16.dp)
                                )
                            }
                        }
                    }
                }
                }

                // Full-screen animated TV Result Overlay matching Section 5
                AnimatedVisibility(
                    visible = activeOverlayEvent != null,
                    enter = fadeIn(tween(240)) + scaleIn(initialScale = 0.94f, animationSpec = spring()),
                    exit = fadeOut(tween(260))
                ) {
                    activeOverlayEvent?.let { ev ->
                        TvFullScreenEventOverlay(
                            event = ev,
                            showClass = settings.tvShowClass,
                            compact = isPortraitPhone
                        )
                    }
                }
            }
        }
    }
}

private fun readMjpegFrameLength(stream: BufferedInputStream): Int? {
    var contentLength: Int? = null
    while (true) {
        val line = readAsciiLine(stream) ?: return null
        if (line.isEmpty()) {
            if (contentLength != null) return contentLength
        } else if (line.startsWith("Content-Length:", ignoreCase = true)) {
            contentLength = line.substringAfter(':').trim().toIntOrNull()
        }
    }
}

private fun readAsciiLine(stream: BufferedInputStream): String? {
    val sb = StringBuilder(64)
    while (true) {
        val b = stream.read()
        if (b == -1) return null
        if (b == '\n'.code) {
            if (sb.isNotEmpty() && sb.last() == '\r') {
                sb.deleteCharAt(sb.length - 1)
            }
            return sb.toString()
        }
        sb.append(b.toChar())
    }
}

@Composable
private fun TvFullScreenEventOverlay(
    event: TvCastEvent,
    showClass: Boolean,
    compact: Boolean
) {
    val strings = LocalHorizonStrings.current
    val tone = when (event.type) {
        "ACCEPTED" -> ResultTone.ACCEPTED
        "ALREADY_CHECKED_IN" -> ResultTone.ALREADY_CHECKED_IN
        else -> ResultTone.UNKNOWN
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("tv_event_overlay_${event.type}"),
        contentAlignment = Alignment.Center
    ) {
        ResultSunbeamBackdrop(tone = tone)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            when (event.type) {
                "ACCEPTED" -> {
                    Box(
                        modifier = Modifier
                            .size(if (compact) 68.dp else 98.dp)
                            .shadow(14.dp, CircleShape)
                            .clip(CircleShape)
                            .background(Brush.verticalGradient(listOf(Color(0xFF4ADE80), AcceptedGreenDark)))
                            .border(4.dp, Color.White, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(if (compact) 40.dp else 56.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = strings.tvOverlayWelcome,
                        fontSize = if (compact) 28.sp else 48.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = AcceptedGreenDark,
                        letterSpacing = 2.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = Color.White.copy(alpha = 0.90f),
                        shadowElevation = 6.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 36.dp, vertical = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = event.displayName,
                                fontSize = if (compact) 22.sp else 34.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimaryNavy
                            )
                            if (showClass && event.className.isNotBlank()) {
                                Text(
                                    text = event.className,
                                    fontSize = if (compact) 15.sp else 22.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextSecondarySlate
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(shape = RoundedCornerShape(50), color = AcceptedGreenMid) {
                        Text(
                            text = strings.tvOverlayAccepted,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (compact) 15.sp else 22.sp,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
                        )
                    }
                }

                "ALREADY_CHECKED_IN" -> {
                    val alreadyStudent = remember(event.displayName, event.className, event.gender, event.profilePhotoUri) {
                        StudentEntity(
                            fullName = event.displayName,
                            className = event.className,
                            badgeCode = "",
                            gender = event.gender.ifBlank { "F" },
                            profilePhotoUri = event.profilePhotoUri
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(if (compact) 76.dp else 104.dp)
                            .shadow(16.dp, CircleShape, ambientColor = WarningOrangeDark)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.96f))
                            .border(4.dp, WarningOrangeMid, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "😝",
                            fontSize = if (compact) 44.sp else 62.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(modifier = Modifier.height(if (compact) 10.dp else 14.dp))
                    Text(
                        text = strings.tvOverlayAlready,
                        fontSize = if (compact) 24.sp else 42.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = WarningOrangeDark,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(if (compact) 10.dp else 16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        StudentAvatar(
                            student = alreadyStudent,
                            size = if (compact) 76.dp else 136.dp,
                            borderColor = WarningOrangeMid,
                            borderWidth = if (compact) 3.dp else 5.dp,
                            modifier = Modifier.shadow(12.dp, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(if (compact) 14.dp else 28.dp))
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = Color.White.copy(alpha = 0.92f),
                            shadowElevation = 6.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(
                                    horizontal = if (compact) 18.dp else 32.dp,
                                    vertical = if (compact) 12.dp else 18.dp
                                ),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (event.displayName.isNotBlank()) {
                                    Text(
                                        text = event.displayName,
                                        fontSize = if (compact) 18.sp else 32.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TextPrimaryNavy,
                                        textAlign = TextAlign.Center
                                    )
                                }
                                if (showClass && event.className.isNotBlank()) {
                                    Text(
                                        text = event.className,
                                        fontSize = if (compact) 13.sp else 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextSecondarySlate
                                    )
                                }
                                Spacer(modifier = Modifier.height(if (compact) 4.dp else 8.dp))
                                val timePart = if (event.timeFormatted.isNotBlank()) {
                                    String.format(strings.tvOverlayAlreadyAtFmt, event.timeFormatted)
                                } else ""
                                Text(
                                    text = String.format(strings.tvOverlayAlreadyBody, timePart),
                                    fontSize = if (compact) 12.sp else 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimaryNavy,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = strings.tvOverlayEnjoyMeal,
                                    fontSize = if (compact) 11.sp else 16.sp,
                                    color = TextSecondarySlate,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .size(if (compact) 84.dp else 118.dp)
                            .shadow(16.dp, CircleShape, ambientColor = ErrorRedDark)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.96f))
                            .border(4.dp, ErrorRedMid, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "😔",
                            fontSize = if (compact) 48.sp else 70.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = strings.tvOverlayVerificationRequired,
                        fontSize = if (compact) 24.sp else 40.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = ErrorRedDark,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White.copy(alpha = 0.92f)
                    ) {
                        Text(
                            text = strings.tvOverlayContactSupervisor,
                            fontSize = if (compact) 14.sp else 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimaryNavy,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvCounterPill(
    count: Int,
    label: String,
    compact: Boolean
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.White.copy(alpha = 0.90f),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 14.dp else 24.dp,
                vertical = if (compact) 8.dp else 12.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Groups,
                contentDescription = null,
                tint = PrimaryViolet,
                modifier = Modifier.size(if (compact) 22.dp else 30.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "$count",
                    color = TextPrimaryNavy,
                    fontSize = if (compact) 18.sp else 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = if (compact) 20.sp else 30.sp
                )
                Text(
                    text = label,
                    color = TextSecondarySlate,
                    fontSize = if (compact) 10.sp else 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
