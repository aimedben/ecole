package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Class
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.entity.AttendanceEntity
import com.example.data.local.entity.SchoolClassEntity
import com.example.data.local.entity.StudentEntity
import com.example.ui.components.LightScreenBackdrop
import com.example.ui.i18n.LocalHorizonStrings
import com.example.ui.theme.AcceptedGreenMid
import com.example.ui.theme.ChartBlue
import com.example.ui.theme.ErrorRedMid
import com.example.ui.theme.HorizonBreakpoints
import com.example.ui.theme.PrimaryViolet
import com.example.ui.theme.ResponsiveModalDialog
import com.example.ui.theme.WarningOrangeMid

@Composable
fun ClassesScreen(
    classes: List<SchoolClassEntity>,
    students: List<StudentEntity>,
    todayAttendance: List<AttendanceEntity>,
    onAddClass: (String, String, String) -> Unit,
    onUpdateClass: (SchoolClassEntity, String, String, String) -> Unit,
    onDeleteClass: (SchoolClassEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var editingClass by remember { mutableStateOf<SchoolClassEntity?>(null) }
    val strings = LocalHorizonStrings.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = HorizonBreakpoints.isPhoneWidth(maxWidth)
        val hPad = if (isPhone) 14.dp else 22.dp
        val vPad = if (isPhone) 12.dp else 16.dp

        LightScreenBackdrop()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isPhone) Modifier else Modifier.statusBarsPadding())
                .padding(horizontal = hPad, vertical = vPad),
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.classesTitle,
                    style = if (isPhone) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = { showAddDialog = true },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryViolet),
                    contentPadding = PaddingValues(
                        horizontal = if (isPhone) 14.dp else 18.dp,
                        vertical = if (isPhone) 10.dp else 12.dp
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isPhone) strings.addShortButton else strings.addClassButton,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (isPhone) 280.dp else 240.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(classes, key = { it.id }) { cls ->
                    val classStudents = students.filter { it.className == cls.name && it.isActive }
                    val checkedToday = todayAttendance.count { it.className == cls.name }
                    val ratio = if (classStudents.isNotEmpty()) {
                        checkedToday.toFloat() / classStudents.size.toFloat()
                    } else 0f

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 4.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(if (isPhone) 16.dp else 18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(Color(cls.colorHex).copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Class,
                                            contentDescription = null,
                                            tint = Color(cls.colorHex)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = cls.name,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = cls.teacherName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { editingClass = cls }) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = "${strings.editOption} ${cls.name}",
                                            tint = PrimaryViolet
                                        )
                                    }
                                    IconButton(onClick = { onDeleteClass(cls) }) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "${strings.deleteOption} ${cls.name}",
                                            tint = ErrorRedMid
                                        )
                                    }
                                }
                            }

                            Text(
                                text = String.format(strings.classStudentsPresentFmt, checkedToday, classStudents.size),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )

                            LinearProgressIndicator(
                                progress = { ratio.coerceIn(0f, 1f) },
                                color = Color(cls.colorHex),
                                trackColor = Color(cls.colorHex).copy(alpha = 0.18f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(50))
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var level by remember { mutableStateOf("CP") }
        var teacher by remember { mutableStateOf("") }

        ResponsiveModalDialog(onDismissRequest = { showAddDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.newClassTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold
                    )
                    IconButton(onClick = { showAddDialog = false }) {
                        Icon(Icons.Rounded.Close, contentDescription = strings.closeDesc)
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(strings.classNameFieldLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = level,
                    onValueChange = { level = it.uppercase() },
                    label = { Text(strings.classLevelFieldLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = teacher,
                    onValueChange = { teacher = it },
                    label = { Text(strings.teacherFieldLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showAddDialog = false },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text(strings.cancelButton)
                    }
                    Button(
                        onClick = {
                            if (name.isNotBlank()) {
                                onAddClass(name, level, teacher)
                                showAddDialog = false
                            }
                        },
                        enabled = name.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryViolet),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text(strings.addShortButton, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    editingClass?.let { targetClass ->
        var name by remember(targetClass.id) { mutableStateOf(targetClass.name) }
        var level by remember(targetClass.id) { mutableStateOf(targetClass.level) }
        var teacher by remember(targetClass.id) { mutableStateOf(targetClass.teacherName) }

        ResponsiveModalDialog(onDismissRequest = { editingClass = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.editClassTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold
                    )
                    IconButton(onClick = { editingClass = null }) {
                        Icon(Icons.Rounded.Close, contentDescription = strings.closeDesc)
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(strings.classNameFieldLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = level,
                    onValueChange = { level = it.uppercase() },
                    label = { Text(strings.classLevelFieldLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = teacher,
                    onValueChange = { teacher = it },
                    label = { Text(strings.teacherFieldLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { editingClass = null },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text(strings.cancelButton)
                    }
                    Button(
                        onClick = {
                            if (name.isNotBlank()) {
                                onUpdateClass(targetClass, name, level, teacher)
                                editingClass = null
                            }
                        },
                        enabled = name.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryViolet),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text(strings.saveButton, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun StatisticsScreen(
    classes: List<SchoolClassEntity>,
    students: List<StudentEntity>,
    allAttendance: List<AttendanceEntity>,
    todayAttendance: List<AttendanceEntity>,
    modifier: Modifier = Modifier
) {
    val strings = LocalHorizonStrings.current
    val facialCount = allAttendance.count { it.method == "FACIAL" }
    val qrCount = allAttendance.count { it.method == "QR_BADGE" }
    val manualCount = allAttendance.count { it.method == "MANUEL" }
    val totalRecords = allAttendance.size.coerceAtLeast(1)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = HorizonBreakpoints.isPhoneWidth(maxWidth)
        val hPad = if (isPhone) 14.dp else 22.dp
        val vPad = if (isPhone) 12.dp else 16.dp

        LightScreenBackdrop()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isPhone) Modifier else Modifier.statusBarsPadding())
                .verticalScroll(rememberScrollState())
                .padding(horizontal = hPad, vertical = vPad),
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 14.dp else 16.dp)
        ) {
            Text(
                text = strings.statisticsTitle,
                style = if (isPhone) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.ExtraBold
            )

            // Methods breakdown cards
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isWide = maxWidth >= 560.dp
                val isVeryNarrow = maxWidth < 360.dp
                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        MethodStatCard(
                            title = strings.methodStatFacial,
                            count = facialCount,
                            pct = (facialCount * 100) / totalRecords,
                            icon = Icons.Rounded.FaceRetouchingNatural,
                            color = PrimaryViolet,
                            modifier = Modifier.weight(1f)
                        )
                        MethodStatCard(
                            title = strings.methodStatQr,
                            count = qrCount,
                            pct = (qrCount * 100) / totalRecords,
                            icon = Icons.Rounded.QrCode2,
                            color = ChartBlue,
                            modifier = Modifier.weight(1f)
                        )
                        MethodStatCard(
                            title = strings.methodStatManual,
                            count = manualCount,
                            pct = (manualCount * 100) / totalRecords,
                            icon = Icons.Rounded.TouchApp,
                            color = WarningOrangeMid,
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else if (isVeryNarrow) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MethodStatCard(
                            title = strings.methodStatFacial,
                            count = facialCount,
                            pct = (facialCount * 100) / totalRecords,
                            icon = Icons.Rounded.FaceRetouchingNatural,
                            color = PrimaryViolet,
                            modifier = Modifier.fillMaxWidth()
                        )
                        MethodStatCard(
                            title = strings.methodStatQr,
                            count = qrCount,
                            pct = (qrCount * 100) / totalRecords,
                            icon = Icons.Rounded.QrCode2,
                            color = ChartBlue,
                            modifier = Modifier.fillMaxWidth()
                        )
                        MethodStatCard(
                            title = strings.methodStatManual,
                            count = manualCount,
                            pct = (manualCount * 100) / totalRecords,
                            icon = Icons.Rounded.TouchApp,
                            color = WarningOrangeMid,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MethodStatCard(
                            title = strings.methodStatFacial,
                            count = facialCount,
                            pct = (facialCount * 100) / totalRecords,
                            icon = Icons.Rounded.FaceRetouchingNatural,
                            color = PrimaryViolet,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            MethodStatCard(
                                title = strings.methodStatQr,
                                count = qrCount,
                                pct = (qrCount * 100) / totalRecords,
                                icon = Icons.Rounded.QrCode2,
                                color = ChartBlue,
                                modifier = Modifier.weight(1f)
                            )
                            MethodStatCard(
                                title = strings.methodStatManual,
                                count = manualCount,
                                pct = (manualCount * 100) / totalRecords,
                                icon = Icons.Rounded.TouchApp,
                                color = WarningOrangeMid,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Per-class detailed attendance progress
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(if (isPhone) 16.dp else 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = strings.attendanceRateByClassToday,
                        style = if (isPhone) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )

                    classes.forEach { cls ->
                        val activeInClass = students.count { it.className == cls.name && it.isActive }
                        val presentInClass = todayAttendance.count { it.className == cls.name }
                        val rate = if (activeInClass > 0) (presentInClass * 100) / activeInClass else 0

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${cls.name} (${cls.teacherName})",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "$presentInClass / $activeInClass ($rate%)",
                                    fontWeight = FontWeight.Bold,
                                    color = AcceptedGreenMid,
                                    maxLines = 1
                                )
                            }
                            LinearProgressIndicator(
                                progress = { (rate / 100f).coerceIn(0f, 1f) },
                                color = Color(cls.colorHex),
                                trackColor = Color(cls.colorHex).copy(alpha = 0.16f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(50))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MethodStatCard(
    title: String,
    count: Int,
    pct: Int,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = color)
            }
            Text(
                text = "$count ($pct%)",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
