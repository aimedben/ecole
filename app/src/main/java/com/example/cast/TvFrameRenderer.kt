package com.example.cast

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.ui.i18n.HorizonStrings
import com.example.ui.i18n.localizedTvTexts
import com.example.ui.i18n.stringsForLanguage
import com.example.vision.DetectedFaceBox
import java.io.ByteArrayOutputStream
import kotlin.math.max

data class TvDisplaySnapshot(
    val schoolName: String = "",
    val languageCode: String = "FR",
    val tvWelcomeTitle: String = "",
    val tvWelcomeSubtitle: String = "",
    val tvFooterMessage: String = "",
    val tvShowClass: Boolean = true,
    val tvShowRemainingCount: Boolean = true,
    val fullDate: String = "",
    val currentTime: String = "",
    val presentCount: Int = 0,
    val remainingCount: Int = 0,
    val latestStudentName: String? = null,
    val latestStudentClass: String? = null,
    val latestStudentGender: String? = null,
    val latestStudentAvatarColorHex: Long? = null,
    val latestStudentPhotoUri: String? = null,
    val activeEvent: TvCastEvent? = null
)

/**
 * Renders an authentic 1920x1080 JPEG frame of the École Horizon TV screen
 * (welcome campus dashboard or full-screen check-in result overlay) for Google Cast.
 */
class TvFrameRenderer(private val context: Context?) {

    private var cachedBackdrop: Bitmap? = null

    private val jakartaRegular: Typeface by lazy {
        loadFontOrNull(R.font.plus_jakarta_sans) ?: Typeface.SANS_SERIF
    }

    private val pacificoTypeface: Typeface by lazy {
        loadFontOrNull(R.font.pacifico) ?: Typeface.create(Typeface.SERIF, Typeface.ITALIC)
    }

    private fun loadFontOrNull(fontRes: Int): Typeface? {
        val ctx = context ?: return null
        return runCatching { ResourcesCompat.getFont(ctx, fontRes) }.getOrNull()
    }

    fun renderJpegFrame(snapshot: TvDisplaySnapshot): ByteArray {
        val bitmap = Bitmap.createBitmap(TV_WIDTH, TV_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val strings = stringsForLanguage(snapshot.languageCode)

        try {
            val active = snapshot.activeEvent
            if (active != null) {
                drawEventOverlay(canvas, snapshot, active, strings)
            } else {
                drawWelcomeDashboard(canvas, snapshot, strings)
            }

            val out = ByteArrayOutputStream(262_144)
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Renders a fluid 1280x720 live camera frame with HUD, face detection frames,
     * and active check-in status overlay for real-time LAN streaming to the TV.
     */
    fun renderLiveCameraOverlayJpeg(
        cameraBitmap: Bitmap,
        mirror: Boolean,
        snapshot: TvDisplaySnapshot,
        faceBoxes: List<DetectedFaceBox>
    ): ByteArray {
        val w = LIVE_WIDTH.toFloat()
        val h = LIVE_HEIGHT.toFloat()
        val outBitmap = Bitmap.createBitmap(LIVE_WIDTH, LIVE_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBitmap)
        val strings = stringsForLanguage(snapshot.languageCode)
        val isRtl = strings.languageCode.equals("AR", ignoreCase = true)

        try {
            // 1. Center-crop live camera feed into 16:9 TV frame
            canvas.drawColor(Color.rgb(12, 20, 44))
            val srcW = cameraBitmap.width.toFloat().coerceAtLeast(1f)
            val srcH = cameraBitmap.height.toFloat().coerceAtLeast(1f)
            val scale = max(w / srcW, h / srcH)
            val scaledW = srcW * scale
            val scaledH = srcH * scale
            val dx = (w - scaledW) / 2f
            val dy = (h - scaledH) / 2f

            val matrix = Matrix().apply {
                if (mirror) {
                    setScale(-scale, scale)
                    postTranslate(dx + scaledW, dy)
                } else {
                    setScale(scale, scale)
                    postTranslate(dx, dy)
                }
            }
            canvas.drawBitmap(cameraBitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))

            // 2. ML Kit face bounding boxes + cyan corner reticle
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 5f
            paint.strokeCap = Paint.Cap.ROUND
            faceBoxes.forEach { box ->
                val nr = box.normalizedRect
                val left = dx + nr.left * scaledW
                val top = dy + nr.top * scaledH
                val right = dx + nr.right * scaledW
                val bottom = dy + nr.bottom * scaledH
                paint.color = if (box.isCentered) COLOR_ACCEPTED_MID else COLOR_CYAN_FRAME
                canvas.drawRoundRect(RectF(left, top, right, bottom), 14f, 14f, paint)
            }

            // 3. Top HUD bar with School Name, LIVE badge, time & count
            val hudH = 88f
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f, 0f, 0f, hudH + 30f,
                intArrayOf(Color.argb(215, 10, 18, 54), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, hudH + 30f, paint)
            paint.shader = null

            val pad = 36f
            val displaySchool = snapshot.schoolName.ifBlank { strings.appName }
            paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
            paint.color = Color.WHITE
            paint.textSize = 30f
            paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
            canvas.drawText(
                ellipsizeText(displaySchool, paint, w * 0.45f),
                if (isRtl) w - pad else pad,
                44f,
                paint
            )

            paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.NORMAL)
            paint.color = Color.argb(220, 226, 232, 240)
            paint.textSize = 20f
            canvas.drawText(
                "${strings.schoolSubtitle} • ${snapshot.presentCount} ${strings.tvCheckedInToday}",
                if (isRtl) w - pad else pad,
                74f,
                paint
            )

            // LIVE red badge + clock on opposite side
            val clockX = if (isRtl) pad else w - pad
            paint.textAlign = if (isRtl) Paint.Align.LEFT else Paint.Align.RIGHT
            paint.typeface = Typeface.create(jakartaRegular, Typeface.BOLD)
            paint.color = Color.WHITE
            paint.textSize = 36f
            canvas.drawText(snapshot.currentTime, clockX, 46f, paint)

            paint.textSize = 18f
            val liveTextW = paint.measureText(strings.tvLiveStreamBadge)
            val pillW = liveTextW + 46f
            val pillH = 30f
            val pillLeft = if (isRtl) pad else w - pad - pillW
            val pillTop = 56f
            paint.color = Color.argb(215, 220, 38, 38)
            canvas.drawRoundRect(RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH), 15f, 15f, paint)
            paint.color = Color.WHITE
            canvas.drawCircle(pillLeft + 16f, pillTop + pillH / 2f, 5f, paint)
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(strings.tvLiveStreamBadge, pillLeft + 28f, pillTop + 21f, paint)

            // 4. Active check-in overlay banner if a student just scanned
            snapshot.activeEvent?.let { ev ->
                val bannerH = 148f
                val bannerMargin = 36f
                val bannerRect = RectF(
                    bannerMargin,
                    h - bannerH - 28f,
                    w - bannerMargin,
                    h - 28f
                )
                val accentColor = when (ev.type) {
                    "ACCEPTED" -> COLOR_ACCEPTED_MID
                    "ALREADY_CHECKED_IN" -> COLOR_WARNING_MID
                    else -> COLOR_ERROR_MID
                }
                paint.color = Color.argb(236, 255, 255, 255)
                paint.setShadowLayer(16f, 0f, 6f, Color.argb(90, 0, 0, 0))
                canvas.drawRoundRect(bannerRect, 26f, 26f, paint)
                paint.clearShadowLayer()

                paint.color = accentColor
                val stripRect = RectF(
                    if (isRtl) bannerRect.right - 16f else bannerRect.left,
                    bannerRect.top,
                    if (isRtl) bannerRect.right else bannerRect.left + 16f,
                    bannerRect.bottom
                )
                canvas.drawRoundRect(stripRect, 8f, 8f, paint)

                val isRtl = strings.languageCode.equals("AR", ignoreCase = true)
                val hasAvatar = ev.type == "ACCEPTED" || ev.type == "ALREADY_CHECKED_IN"
                val avatarRadius = 48f
                val avatarOffset = if (hasAvatar) 128f else 0f
                if (hasAvatar) {
                    val avatarCx = if (isRtl) bannerRect.right - 36f - avatarRadius else bannerRect.left + 36f + avatarRadius
                    val avatarCy = bannerRect.centerY()
                    drawStudentAvatarCircle(
                        canvas = canvas,
                        cx = avatarCx,
                        cy = avatarCy,
                        radius = avatarRadius,
                        photoUri = ev.profilePhotoUri,
                        isGirl = ev.gender == "F",
                        baseColorInt = accentColor,
                        borderColor = accentColor
                    )
                }

                val headline = when (ev.type) {
                    "ACCEPTED" -> "${strings.tvOverlayWelcome} — ${ev.displayName}"
                    "ALREADY_CHECKED_IN" -> "😝 ${strings.tvOverlayAlready} — ${ev.displayName}"
                    else -> "😔 ${strings.tvOverlayVerificationRequired}"
                }
                val subline = when (ev.type) {
                    "ACCEPTED" -> if (ev.className.isNotBlank()) "${ev.className} • ${strings.tvOverlayAccepted}" else strings.tvOverlayAccepted
                    "ALREADY_CHECKED_IN" -> if (ev.className.isNotBlank()) "${ev.className} • ${strings.tvOverlayEnjoyMeal}" else strings.tvOverlayEnjoyMeal
                    else -> strings.tvOverlayContactSupervisor
                }

                val textX = if (isRtl) bannerRect.right - 42f - avatarOffset else bannerRect.left + 42f + avatarOffset
                paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
                paint.color = accentColor
                paint.textSize = 40f
                canvas.drawText(
                    ellipsizeText(headline, paint, bannerRect.width() - 84f - avatarOffset),
                    textX,
                    bannerRect.top + 64f,
                    paint
                )
                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.NORMAL)
                paint.color = COLOR_TEXT_NAVY
                paint.textSize = 26f
                canvas.drawText(
                    ellipsizeText(subline, paint, bannerRect.width() - 84f - avatarOffset),
                    textX,
                    bannerRect.top + 110f,
                    paint
                )
            }

            val out = ByteArrayOutputStream(98_304)
            outBitmap.compress(Bitmap.CompressFormat.JPEG, 72, out)
            return out.toByteArray()
        } finally {
            outBitmap.recycle()
        }
    }

    private fun drawWelcomeDashboard(
        canvas: Canvas,
        snapshot: TvDisplaySnapshot,
        strings: HorizonStrings
    ) {
        val w = TV_WIDTH.toFloat()
        val h = TV_HEIGHT.toFloat()
        val isRtl = strings.languageCode.equals("AR", ignoreCase = true)

        // 1. Campus photo backdrop + atmospheric navy scrim
        drawCampusBackdrop(canvas, w, h)

        val (welcomeTitle, welcomeSubtitle, footerMessage) = localizedTvTexts(
            snapshot.tvWelcomeTitle,
            snapshot.tvWelcomeSubtitle,
            snapshot.tvFooterMessage,
            strings
        )

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 2. Top bar: School badge + Date/Time
        val sidePad = 64f
        val topY = 48f

        // Graduation/school emblem circle + brand text
        val badgeRadius = 42f
        val badgeCx = if (isRtl) w - sidePad - badgeRadius else sidePad + badgeRadius
        val badgeCy = topY + badgeRadius

        paint.style = Paint.Style.FILL
        paint.color = Color.argb(46, 255, 255, 255)
        canvas.drawCircle(badgeCx, badgeCy, badgeRadius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = Color.argb(120, 255, 255, 255)
        canvas.drawCircle(badgeCx, badgeCy, badgeRadius, paint)
        drawSchoolCapGlyph(canvas, badgeCx, badgeCy, 42f, Color.WHITE)

        paint.style = Paint.Style.FILL
        paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
        paint.color = Color.WHITE
        paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
        val brandX = if (isRtl) badgeCx - badgeRadius - 22f else badgeCx + badgeRadius + 22f
        paint.textSize = 44f
        val schoolDisplay = snapshot.schoolName.ifBlank { strings.appName }
        canvas.drawText(ellipsizeText(schoolDisplay, paint, w * 0.48f), brandX, topY + 42f, paint)

        paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.NORMAL)
        paint.color = Color.argb(225, 255, 255, 255)
        paint.textSize = 26f
        canvas.drawText(strings.schoolSubtitle, brandX, topY + 78f, paint)

        // Date & clock on opposite edge
        paint.textAlign = if (isRtl) Paint.Align.LEFT else Paint.Align.RIGHT
        val clockX = if (isRtl) sidePad else w - sidePad
        paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
        paint.color = Color.argb(235, 255, 255, 255)
        paint.textSize = 30f
        canvas.drawText(snapshot.fullDate, clockX, topY + 34f, paint)

        paint.typeface = Typeface.create(jakartaRegular, Typeface.BOLD)
        paint.color = Color.WHITE
        paint.textSize = 74f
        canvas.drawText(snapshot.currentTime, clockX, topY + 106f, paint)

        // 3. Middle Hero: Welcome Title + Gold Curve + Subtitle | Latest Check-In Card
        val heroCenterY = h * 0.49f
        val heroTextX = if (isRtl) w - sidePad else sidePad

        paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
        if (isRtl) {
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            paint.textSize = 96f
        } else {
            paint.typeface = pacificoTypeface
            paint.textSize = 104f
        }
        paint.color = Color.WHITE
        paint.setShadowLayer(12f, 0f, 4f, Color.argb(140, 10, 22, 71))
        canvas.drawText(welcomeTitle, heroTextX, heroCenterY - 22f, paint)
        paint.clearShadowLayer()

        // Curved gold underline under Welcome title
        val underlineWidth = 420f
        val underlineStartX = if (isRtl) w - sidePad - underlineWidth else sidePad
        val underlineY = heroCenterY + 6f
        val curve = Path().apply {
            moveTo(underlineStartX, underlineY + 14f)
            quadTo(
                underlineStartX + underlineWidth * 0.45f,
                underlineY - 12f,
                underlineStartX + underlineWidth,
                underlineY + 10f
            )
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 9f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = COLOR_GOLD_ACCENT
        canvas.drawPath(curve, paint)

        paint.style = Paint.Style.FILL
        paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
        paint.color = Color.WHITE
        paint.textSize = 42f
        paint.setShadowLayer(8f, 0f, 3f, Color.argb(130, 10, 22, 71))
        canvas.drawText(welcomeSubtitle, heroTextX, heroCenterY + 76f, paint)
        paint.clearShadowLayer()

        // Latest Check-In Card (cream surface matching TvDisplayScreen)
        val cardW = 790f
        val cardH = 300f
        val cardLeft = if (isRtl) sidePad else w - sidePad - cardW
        val cardTop = heroCenterY - cardH / 2f
        val cardRect = RectF(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)

        paint.style = Paint.Style.FILL
        paint.color = Color.argb(238, 255, 251, 235)
        paint.setShadowLayer(22f, 0f, 10f, Color.argb(95, 10, 22, 71))
        canvas.drawRoundRect(cardRect, 40f, 40f, paint)
        paint.clearShadowLayer()

        val cardPad = 36f
        paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
        paint.color = COLOR_TEXT_SLATE
        paint.textSize = 26f
        paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
        val cardTitleX = if (isRtl) cardRect.right - cardPad else cardRect.left + cardPad
        canvas.drawText(strings.tvLatestCheckIn, cardTitleX, cardRect.top + 52f, paint)

        if (!snapshot.latestStudentName.isNullOrBlank()) {
            val avatarRadius = 68f
            val avatarCx = if (isRtl) cardRect.right - cardPad - avatarRadius else cardRect.left + cardPad + avatarRadius
            val avatarCy = cardRect.top + 178f

            drawStudentAvatarCircle(
                canvas = canvas,
                cx = avatarCx,
                cy = avatarCy,
                radius = avatarRadius,
                photoUri = snapshot.latestStudentPhotoUri,
                isGirl = snapshot.latestStudentGender == "F",
                baseColorInt = (snapshot.latestStudentAvatarColorHex?.toInt() ?: 0xFF5E4CE6.toInt()),
                borderColor = Color.WHITE
            )

            val infoX = if (isRtl) avatarCx - avatarRadius - 26f else avatarCx + avatarRadius + 26f
            paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
            paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
            paint.color = COLOR_TEXT_NAVY
            paint.textSize = 38f
            val clippedName = ellipsizeText(snapshot.latestStudentName, paint, cardW - 240f)
            canvas.drawText(clippedName, infoX, cardRect.top + 148f, paint)

            var badgeTop = cardRect.top + 186f
            if (snapshot.tvShowClass && !snapshot.latestStudentClass.isNullOrBlank()) {
                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.NORMAL)
                paint.color = COLOR_TEXT_SLATE
                paint.textSize = 28f
                canvas.drawText(snapshot.latestStudentClass, infoX, cardRect.top + 188f, paint)
                badgeTop = cardRect.top + 208f
            }

            val isGirl = snapshot.latestStudentGender == "F"
            val statusLabel = if (isGirl) strings.presentFemaleShort else strings.presentMaleShort
            paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
            paint.textSize = 24f
            val labelWidth = paint.measureText(statusLabel)
            val pillW = labelWidth + 52f
            val pillH = 44f
            val pillLeft = if (isRtl) infoX - pillW else infoX
            val pillRect = RectF(pillLeft, badgeTop, pillLeft + pillW, badgeTop + pillH)

            paint.color = COLOR_ACCEPTED_MID
            canvas.drawRoundRect(pillRect, 22f, 22f, paint)

            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(statusLabel, pillRect.centerX(), pillRect.centerY() + 8f, paint)
        } else {
            paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.NORMAL)
            paint.color = COLOR_TEXT_SLATE
            paint.textSize = 28f
            paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
            canvas.drawText(strings.tvWaitingFirstStudent, cardTitleX, cardRect.top + 165f, paint)
        }

        // 4. Bottom Counter Pills
        val countersY = h - 208f
        val pillWidth = 360f
        val pillHeight = 110f
        if (snapshot.tvShowRemainingCount) {
            val gap = 36f
            val startX = (w - (pillWidth * 2f + gap)) / 2f
            val firstRect = RectF(startX, countersY, startX + pillWidth, countersY + pillHeight)
            val secondRect = RectF(startX + pillWidth + gap, countersY, startX + pillWidth * 2f + gap, countersY + pillHeight)
            if (isRtl) {
                drawCounterPill(canvas, secondRect, snapshot.presentCount, strings.tvCheckedInToday, strings.languageCode, isRtl = true)
                drawCounterPill(canvas, firstRect, snapshot.remainingCount, strings.tvRemaining, strings.languageCode, isRtl = true)
            } else {
                drawCounterPill(canvas, firstRect, snapshot.presentCount, strings.tvCheckedInToday, strings.languageCode, isRtl = false)
                drawCounterPill(canvas, secondRect, snapshot.remainingCount, strings.tvRemaining, strings.languageCode, isRtl = false)
            }
        } else {
            val centerRect = RectF((w - pillWidth) / 2f, countersY, (w + pillWidth) / 2f, countersY + pillHeight)
            drawCounterPill(canvas, centerRect, snapshot.presentCount, strings.tvCheckedInToday, strings.languageCode, isRtl = isRtl)
        }

        // 5. Footer ticker bar
        val footerH = 68f
        val footerRect = RectF(0f, h - footerH, w, h)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(235, 10, 15, 51)
        canvas.drawRect(footerRect, paint)

        paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
        paint.color = Color.WHITE
        paint.textSize = 28f
        paint.textAlign = Paint.Align.CENTER
        val footerText = "★  $footerMessage  ★"
        canvas.drawText(footerText, w / 2f, h - 24f, paint)
    }

    private fun drawCounterPill(
        canvas: Canvas,
        rect: RectF,
        count: Int,
        label: String,
        languageCode: String,
        isRtl: Boolean
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(235, 255, 255, 255)
        paint.setShadowLayer(14f, 0f, 6f, Color.argb(70, 10, 22, 71))
        canvas.drawRoundRect(rect, 28f, 28f, paint)
        paint.clearShadowLayer()

        // Violet icon dot
        val iconRadius = 24f
        val iconCx = if (isRtl) rect.right - 46f else rect.left + 46f
        val iconCy = rect.centerY()
        paint.color = Color.argb(36, 93, 75, 231)
        canvas.drawCircle(iconCx, iconCy, iconRadius, paint)
        paint.color = COLOR_PRIMARY_VIOLET
        canvas.drawCircle(iconCx - 6f, iconCy - 4f, 6f, paint)
        canvas.drawCircle(iconCx + 6f, iconCy - 4f, 6f, paint)
        canvas.drawOval(RectF(iconCx - 13f, iconCy + 3f, iconCx + 13f, iconCy + 14f), paint)

        val textX = if (isRtl) iconCx - 40f else iconCx + 40f
        paint.textAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
        paint.typeface = Typeface.create(jakartaRegular, Typeface.BOLD)
        paint.color = COLOR_TEXT_NAVY
        paint.textSize = 44f
        canvas.drawText("$count", textX, rect.top + 52f, paint)

        paint.typeface = Typeface.create(fontForLanguage(languageCode), Typeface.BOLD)
        paint.color = COLOR_TEXT_SLATE
        paint.textSize = 22f
        val clippedLabel = ellipsizeText(label, paint, rect.width() - 108f)
        canvas.drawText(clippedLabel, textX, rect.top + 86f, paint)
    }

    private fun drawEventOverlay(
        canvas: Canvas,
        snapshot: TvDisplaySnapshot,
        event: TvCastEvent,
        strings: HorizonStrings
    ) {
        val w = TV_WIDTH.toFloat()
        val h = TV_HEIGHT.toFloat()

        val (c1, c2, c3) = when (event.type) {
            "ACCEPTED" -> Triple(COLOR_ACCEPTED_DARK, COLOR_ACCEPTED_MID, COLOR_ACCEPTED_LIGHT)
            "ALREADY_CHECKED_IN" -> Triple(COLOR_WARNING_DARK, COLOR_WARNING_MID, COLOR_WARNING_LIGHT)
            else -> Triple(COLOR_ERROR_DARK, COLOR_ERROR_MID, COLOR_ERROR_LIGHT)
        }

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(c1, c2, c3),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Bright radial aura in center matching ResultSunbeamBackdrop
        val auraRadius = max(w, h) * 0.58f
        val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.52f, h * 0.50f, auraRadius,
                intArrayOf(
                    Color.argb(235, 255, 255, 255),
                    Color.argb(180, 255, 255, 255),
                    Color.argb(28, 255, 255, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 0.80f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(w * 0.52f, h * 0.50f, auraRadius, auraPaint)

        // Diagonal glossy rays
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(30, 255, 255, 255)
            style = Paint.Style.FILL
        }
        for (i in 0..3) {
            val ray = Path().apply {
                moveTo(w * (0.08f + i * 0.22f), 0f)
                lineTo(w * (0.16f + i * 0.22f), 0f)
                lineTo(w * (0.04f + i * 0.22f), h)
                lineTo(w * (-0.04f + i * 0.22f), h)
                close()
            }
            canvas.drawPath(ray, rayPaint)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = w / 2f

        when (event.type) {
            "ACCEPTED" -> {
                // Status badge / student photo row
                val badgeY = h * 0.24f
                if (!event.profilePhotoUri.isNullOrBlank()) {
                    drawStudentAvatarCircle(
                        canvas = canvas,
                        cx = cx,
                        cy = badgeY,
                        radius = 108f,
                        photoUri = event.profilePhotoUri,
                        isGirl = event.gender == "F",
                        baseColorInt = COLOR_ACCEPTED_MID,
                        borderColor = Color.WHITE
                    )
                    // Small green check pill on corner
                    val chkX = cx + 76f
                    val chkY = badgeY + 76f
                    paint.color = COLOR_ACCEPTED_DARK
                    canvas.drawCircle(chkX, chkY, 32f, paint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 6f
                    paint.color = Color.WHITE
                    canvas.drawCircle(chkX, chkY, 32f, paint)
                    drawCheckGlyph(canvas, chkX, chkY, 32f, Color.WHITE)
                    paint.style = Paint.Style.FILL
                } else {
                    drawBadgeCircle(canvas, cx, badgeY, 96f, COLOR_ACCEPTED_LIGHT, COLOR_ACCEPTED_DARK)
                    drawCheckGlyph(canvas, cx, badgeY, 92f, Color.WHITE)
                }

                paint.textAlign = Paint.Align.CENTER
                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
                paint.color = COLOR_ACCEPTED_DARK
                paint.textSize = 90f
                canvas.drawText(strings.tvOverlayWelcome, cx, h * 0.46f, paint)

                // Student card
                val cardW = 860f
                val cardH = if (snapshot.tvShowClass && event.className.isNotBlank()) 170f else 120f
                val cardRect = RectF(cx - cardW / 2f, h * 0.51f, cx + cardW / 2f, h * 0.51f + cardH)
                paint.color = Color.argb(235, 255, 255, 255)
                paint.setShadowLayer(16f, 0f, 6f, Color.argb(60, 0, 0, 0))
                canvas.drawRoundRect(cardRect, 36f, 36f, paint)
                paint.clearShadowLayer()

                paint.color = COLOR_TEXT_NAVY
                paint.textSize = 62f
                canvas.drawText(ellipsizeText(event.displayName, paint, cardW - 80f), cx, cardRect.top + 82f, paint)

                if (snapshot.tvShowClass && event.className.isNotBlank()) {
                    paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.NORMAL)
                    paint.color = COLOR_TEXT_SLATE
                    paint.textSize = 40f
                    canvas.drawText(event.className, cx, cardRect.top + 138f, paint)
                }

                // Accepted green pill
                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
                paint.textSize = 38f
                val pillTextW = paint.measureText(strings.tvOverlayAccepted)
                val pillRect = RectF(
                    cx - pillTextW / 2f - 48f,
                    cardRect.bottom + 36f,
                    cx + pillTextW / 2f + 48f,
                    cardRect.bottom + 110f
                )
                paint.color = COLOR_ACCEPTED_MID
                canvas.drawRoundRect(pillRect, 37f, 37f, paint)
                paint.color = Color.WHITE
                canvas.drawText(strings.tvOverlayAccepted, cx, pillRect.centerY() + 13f, paint)
            }

            "ALREADY_CHECKED_IN" -> {
                val isRtl = strings.languageCode.equals("AR", ignoreCase = true)
                val badgeY = h * 0.17f
                val badgeR = 88f
                drawBadgeCircle(canvas, cx, badgeY, badgeR, Color.WHITE, Color.rgb(255, 247, 237))
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 7f
                paint.color = COLOR_WARNING_MID
                canvas.drawCircle(cx, badgeY, badgeR, paint)
                paint.style = Paint.Style.FILL
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = Typeface.DEFAULT
                paint.color = Color.BLACK
                paint.textSize = 96f
                canvas.drawText("😝", cx, badgeY + 34f, paint)

                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
                paint.color = COLOR_WARNING_DARK
                paint.textSize = 72f
                canvas.drawText(strings.tvOverlayAlready, cx, h * 0.35f, paint)

                // Student photo + info card side by side
                val avatarRadius = 128f
                val cardW = 820f
                val cardH = 290f
                val gap = 52f
                val totalW = avatarRadius * 2f + gap + cardW
                val groupLeft = cx - totalW / 2f
                val contentCy = h * 0.61f

                val avatarCx = if (isRtl) {
                    groupLeft + cardW + gap + avatarRadius
                } else {
                    groupLeft + avatarRadius
                }
                val cardLeft = if (isRtl) {
                    groupLeft
                } else {
                    groupLeft + avatarRadius * 2f + gap
                }

                drawStudentAvatarCircle(
                    canvas = canvas,
                    cx = avatarCx,
                    cy = contentCy,
                    radius = avatarRadius,
                    photoUri = event.profilePhotoUri,
                    isGirl = event.gender == "F",
                    baseColorInt = COLOR_WARNING_MID,
                    borderColor = COLOR_WARNING_MID
                )

                val cardRect = RectF(cardLeft, contentCy - cardH / 2f, cardLeft + cardW, contentCy + cardH / 2f)
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(238, 255, 255, 255)
                paint.setShadowLayer(16f, 0f, 6f, Color.argb(60, 0, 0, 0))
                canvas.drawRoundRect(cardRect, 36f, 36f, paint)
                paint.clearShadowLayer()

                paint.textAlign = Paint.Align.CENTER
                val cardCx = cardRect.centerX()

                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
                paint.color = COLOR_TEXT_NAVY
                paint.textSize = 54f
                val displayName = event.displayName.ifBlank { strings.tvOverlayAlready }
                canvas.drawText(ellipsizeText(displayName, paint, cardW - 64f), cardCx, cardRect.top + 82f, paint)

                var infoTop = cardRect.top + 148f
                if (snapshot.tvShowClass && event.className.isNotBlank()) {
                    paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
                    paint.color = COLOR_TEXT_SLATE
                    paint.textSize = 34f
                    canvas.drawText(event.className, cardCx, cardRect.top + 132f, paint)
                    infoTop = cardRect.top + 190f
                }

                val timePart = if (event.timeFormatted.isNotBlank()) {
                    String.format(strings.tvOverlayAlreadyAtFmt, event.timeFormatted)
                } else ""
                val line1 = String.format(strings.tvOverlayAlreadyBody, timePart)

                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
                paint.color = COLOR_WARNING_DARK
                paint.textSize = 34f
                canvas.drawText(ellipsizeText(line1, paint, cardW - 64f), cardCx, infoTop, paint)

                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.NORMAL)
                paint.color = COLOR_TEXT_SLATE
                paint.textSize = 30f
                canvas.drawText(strings.tvOverlayEnjoyMeal, cardCx, infoTop + 52f, paint)
            }

            else -> {
                val badgeY = h * 0.27f
                val badgeR = 104f
                drawBadgeCircle(canvas, cx, badgeY, badgeR, Color.WHITE, Color.rgb(254, 242, 242))
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 8f
                paint.color = COLOR_ERROR_MID
                canvas.drawCircle(cx, badgeY, badgeR, paint)
                paint.style = Paint.Style.FILL
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = Typeface.DEFAULT
                paint.color = Color.BLACK
                paint.textSize = 114f
                canvas.drawText("😔", cx, badgeY + 40f, paint)

                paint.typeface = Typeface.create(fontForLanguage(strings.languageCode), Typeface.BOLD)
                paint.color = COLOR_ERROR_DARK
                paint.textSize = 74f
                canvas.drawText(strings.tvOverlayVerificationRequired, cx, h * 0.48f, paint)

                val cardW = 920f
                val cardH = 136f
                val cardRect = RectF(cx - cardW / 2f, h * 0.54f, cx + cardW / 2f, h * 0.54f + cardH)
                paint.color = Color.argb(238, 255, 255, 255)
                canvas.drawRoundRect(cardRect, 32f, 32f, paint)

                paint.color = COLOR_TEXT_NAVY
                paint.textSize = 40f
                canvas.drawText(
                    ellipsizeText(strings.tvOverlayContactSupervisor, paint, cardW - 64f),
                    cx,
                    cardRect.centerY() + 14f,
                    paint
                )
            }
        }
    }

    private fun drawCampusBackdrop(canvas: Canvas, w: Float, h: Float) {
        val bg = getScaledCampusBackdrop()
        if (bg != null) {
            canvas.drawBitmap(bg, 0f, 0f, null)
        } else {
            val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(Color.rgb(16, 30, 88), Color.rgb(37, 62, 150), Color.rgb(20, 40, 100)),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w, h, fallbackPaint)
        }

        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb(115, 10, 22, 71),
                    Color.argb(55, 10, 22, 71),
                    Color.argb(95, 10, 22, 71)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
    }

    private fun getScaledCampusBackdrop(): Bitmap? {
        cachedBackdrop?.let { return it }
        val ctx = context ?: return null
        return synchronized(this) {
            cachedBackdrop?.let { return@synchronized it }
            runCatching {
                val raw = BitmapFactory.decodeResource(ctx.resources, R.drawable.img_ecole_accueil_1796324527153)
                    ?: return@runCatching null
                val scaled = Bitmap.createBitmap(TV_WIDTH, TV_HEIGHT, Bitmap.Config.ARGB_8888)
                val c = Canvas(scaled)
                val scale = max(TV_WIDTH.toFloat() / raw.width, TV_HEIGHT.toFloat() / raw.height)
                val dx = (TV_WIDTH - raw.width * scale) / 2f
                val dy = (TV_HEIGHT - raw.height * scale) / 2f
                val matrix = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(dx, dy)
                }
                c.drawBitmap(raw, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
                raw.recycle()
                cachedBackdrop = scaled
                scaled
            }.getOrNull()
        }
    }

    private fun drawStudentAvatarCircle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        photoUri: String?,
        isGirl: Boolean,
        baseColorInt: Int,
        borderColor: Int
    ) {
        val loadedPhoto = decodeStudentPhoto(photoUri)
        if (loadedPhoto != null) {
            try {
                canvas.save()
                val clipPath = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
                canvas.clipPath(clipPath)
                val scale = max((radius * 2f) / loadedPhoto.width, (radius * 2f) / loadedPhoto.height)
                val dx = cx - (loadedPhoto.width * scale) / 2f
                val dy = cy - (loadedPhoto.height * scale) / 2f
                val matrix = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(dx, dy)
                }
                canvas.drawBitmap(loadedPhoto, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            } finally {
                loadedPhoto.recycle()
            }
        } else {
            // Privacy-preserving vector avatar matching StudentAvatar.kt
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = Color.rgb(241, 245, 249)
            canvas.drawCircle(cx, cy, radius, p)

            val w = radius * 2f
            val left = cx - radius
            val top = cy - radius
            canvas.save()
            val clipPath = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
            canvas.clipPath(clipPath)

            if (isGirl) {
                p.color = Color.rgb(62, 39, 35)
                canvas.drawOval(RectF(left + w * 0.20f, top + w * 0.14f, left + w * 0.80f, top + w * 0.70f), p)
            }
            p.color = baseColorInt
            canvas.drawArc(RectF(left + w * 0.12f, top + w * 0.64f, left + w * 0.88f, top + w * 1.30f), 180f, 180f, true, p)
            p.color = Color.rgb(243, 198, 165)
            canvas.drawCircle(cx, top + w * 0.43f, w * 0.21f, p)
            p.color = Color.rgb(59, 35, 30)
            canvas.drawArc(RectF(left + w * 0.27f, top + w * 0.17f, left + w * 0.73f, top + w * 0.45f), 185f, 170f, true, p)
            p.color = Color.rgb(30, 41, 59)
            canvas.drawCircle(left + w * 0.41f, top + w * 0.43f, w * 0.028f, p)
            canvas.drawCircle(left + w * 0.59f, top + w * 0.43f, w * 0.028f, p)
            canvas.restore()
        }

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            color = borderColor
        }
        canvas.drawCircle(cx, cy, radius, borderPaint)
    }

    private fun decodeStudentPhoto(photoUri: String?): Bitmap? {
        val ctx = context ?: return null
        if (photoUri.isNullOrBlank()) return null
        return runCatching {
            val parsed = Uri.parse(photoUri)
            val stream = if (parsed.scheme.isNullOrBlank()) {
                java.io.File(photoUri).takeIf { it.exists() }?.inputStream()
            } else {
                ctx.contentResolver.openInputStream(parsed)
            }
            stream?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }

    private fun drawBadgeCircle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        topColor: Int,
        bottomColor: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx, cy - radius, cx, cy + radius,
                intArrayOf(topColor, bottomColor),
                null,
                Shader.TileMode.CLAMP
            )
            setShadowLayer(18f, 0f, 8f, Color.argb(90, 0, 0, 0))
        }
        canvas.drawCircle(cx, cy, radius, paint)
        paint.clearShadowLayer()
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 8f
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, radius, paint)
    }

    private fun drawCheckGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.14f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }
        val path = Path().apply {
            moveTo(cx - size * 0.30f, cy + size * 0.02f)
            lineTo(cx - size * 0.06f, cy + size * 0.26f)
            lineTo(cx + size * 0.34f, cy - size * 0.24f)
        }
        canvas.drawPath(path, paint)
    }

    private fun drawSchoolCapGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        val capTop = Path().apply {
            moveTo(cx, cy - size * 0.34f)
            lineTo(cx + size * 0.48f, cy - size * 0.08f)
            lineTo(cx, cy + size * 0.16f)
            lineTo(cx - size * 0.48f, cy - size * 0.08f)
            close()
        }
        canvas.drawPath(capTop, paint)
        val capBase = RectF(cx - size * 0.26f, cy + size * 0.08f, cx + size * 0.26f, cy + size * 0.32f)
        canvas.drawRoundRect(capBase, 6f, 6f, paint)
    }

    private fun ellipsizeText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    private fun fontForLanguage(languageCode: String): Typeface {
        return if (languageCode.equals("AR", ignoreCase = true)) Typeface.SANS_SERIF else jakartaRegular
    }

    companion object {
        const val TV_WIDTH = 1920
        const val TV_HEIGHT = 1080
        const val LIVE_WIDTH = 1280
        const val LIVE_HEIGHT = 720

        private const val COLOR_CYAN_FRAME = 0xFF38BDF8.toInt()
        private const val COLOR_GOLD_ACCENT = 0xFFFBBF24.toInt()
        private const val COLOR_PRIMARY_VIOLET = 0xFF5D4BE7.toInt()
        private const val COLOR_TEXT_NAVY = 0xFF171C4B.toInt()
        private const val COLOR_TEXT_SLATE = 0xFF64748B.toInt()

        private const val COLOR_ACCEPTED_DARK = 0xFF0B8A42.toInt()
        private const val COLOR_ACCEPTED_MID = 0xFF22C55E.toInt()
        private const val COLOR_ACCEPTED_LIGHT = 0xFF86EFAC.toInt()

        private const val COLOR_WARNING_DARK = 0xFFEA580C.toInt()
        private const val COLOR_WARNING_MID = 0xFFF97316.toInt()
        private const val COLOR_WARNING_LIGHT = 0xFFFDBA74.toInt()

        private const val COLOR_ERROR_DARK = 0xFFB91C1C.toInt()
        private const val COLOR_ERROR_MID = 0xFFEF4444.toInt()
        private const val COLOR_ERROR_LIGHT = 0xFFFCA5A5.toInt()
    }
}
