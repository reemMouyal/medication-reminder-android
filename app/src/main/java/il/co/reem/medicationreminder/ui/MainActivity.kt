package il.co.reem.medicationreminder.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import il.co.reem.medicationreminder.MedicationApplication
import il.co.reem.medicationreminder.alarm.AlarmPlanner
import il.co.reem.medicationreminder.alarm.toDomain
import il.co.reem.medicationreminder.data.DoseSlotRow
import il.co.reem.medicationreminder.data.OccurrenceRow
import il.co.reem.medicationreminder.data.toDisplayTime
import il.co.reem.medicationreminder.domain.ConfirmationMethod
import il.co.reem.medicationreminder.domain.DoseLogic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

private val Ink = Color(0xFF173A35)
private val Green = Color(0xFF0B7A60)
private val Pale = Color(0xFFEAF4EF)
private val Canvas = Color(0xFFF6F8F6)

class MainActivity : ComponentActivity() {
    private val refresh = MutableStateFlow(0)
    private var cameraOccurrence: String? = null
    private var photoFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MedicationApplication
        val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val id = cameraOccurrence
            val original = photoFile
            if (success && id != null && original != null && original.length() > 0) {
                val cleanPhoto = stripMetadataAndResize(original)
                if (cleanPhoto != null) lifecycleScope.launch {
                    if (!app.coordinator.confirm(id, ConfirmationMethod.PHOTO, cleanPhoto.absolutePath)) cleanPhoto.delete()
                    refresh.value++
                }
            }
            if (!success) original?.delete()
            cameraOccurrence = null
            photoFile = null
        }
        val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
        lifecycleScope.launch {
            combine(
                app.database.reminderDao().observeSlots(),
                app.database.reminderDao().observeOccurrences(LocalDate.now(ZoneId.of("Asia/Jerusalem")).toString()),
                app.database.reminderDao().observeHistory(System.currentTimeMillis() - 90L * 24 * 60 * 60 * 1000),
                refresh,
            ) { slots, today, history, _ -> Triple(slots, today, history) }.collect { state -> screenData.value = state }
        }
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = lightColorScheme(primary = Green, onPrimary = Color.White, background = Canvas, surface = Color.White)) {
                    val state by screenData.collectAsState()
                    val (slots, occurrences, history) = state
                    MedicationHome(
                        slots = slots,
                        occurrences = occurrences,
                        history = history,
                        exactAllowed = AlarmPlanner(this).canScheduleExact(),
                        notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled(),
                        onConfirm = { id -> lifecycleScope.launch { app.coordinator.confirm(id, ConfirmationMethod.BUTTON); refresh.value++ } },
                        onSnooze = { id -> lifecycleScope.launch { app.coordinator.snooze(id); refresh.value++ } },
                        onHelp = { id -> lifecycleScope.launch { app.coordinator.requestHelp(id); refresh.value++ } },
                        onPhoto = { occurrenceId ->
                            val dir = File(filesDir, "photos").apply { mkdirs() }
                            val output = File(dir, "${occurrenceId.replace(':','_')}_${System.currentTimeMillis()}.jpg")
                            cameraOccurrence = occurrenceId
                            photoFile = output
                            val uri = FileProvider.getUriForFile(this, "$packageName.files", output)
                            takePhoto.launch(uri)
                        },
                        onSave = { editId, label, time, url, grace, snooze ->
                            lifecycleScope.launch {
                                val error = app.coordinator.saveSlot(editId, label, time, url, grace, snooze)
                                message.value = error ?: "נשמר. הניטור החיצוני עדיין לא אומת — יש לבדוק אותו בנפרד."
                                refresh.value++
                            }
                        },
                        onDelete = { id -> lifecycleScope.launch { app.coordinator.removeSlot(id); refresh.value++ } },
                        onExactPermission = { requestExactAlarmPermission() },
                        onNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= 33) requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                        },
                        onLocalTest = {
                            AlarmPlanner(this).scheduleLocalTest()
                            message.value = when {
                                !AlarmPlanner(this).canScheduleExact() -> "הפעילו תחילה הרשאת תזמון מדויק."
                                !NotificationManagerCompat.from(this).areNotificationsEnabled() -> "התזכורת המקומית תוזמנה, אך ההתראות חסומות. הפעילו אותן בהגדרות Android."
                                else -> "התראת בדיקה מקומית תופיע בעוד כחצי דקה. לא יישלח אות למשפחה."
                            }
                        },
                        message = message.collectAsState().value,
                        clearMessage = { message.value = null },
                    )
                }
            }
        }
        intent.getStringExtra(AlarmPlanner.EXTRA_OCCURRENCE_ID)?.let { refresh.value++ }
    }

    override fun onResume() {
        super.onResume()
        refresh.value++
        lifecycleScope.launch { (application as MedicationApplication).coordinator.restoreAndReconcile() }
    }

    private fun requestExactAlarmPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        }
    }

    private fun stripMetadataAndResize(source: File): File? = runCatching {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, options)
        var sample = 1
        while (options.outWidth / sample > 1800 || options.outHeight / sample > 1800) sample *= 2
        val bitmap = BitmapFactory.decodeFile(source.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val target = File(source.parentFile, "clean_${source.name}")
        val written = target.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 84, it) }
        bitmap.recycle()
        check(written && target.length() > 0)
        source.delete()
        target
    }.getOrNull()

    companion object {
        val screenData = MutableStateFlow(Triple(emptyList<DoseSlotRow>(), emptyList<OccurrenceRow>(), emptyList<OccurrenceRow>()))
        val message = MutableStateFlow<String?>(null)
    }
}

@Composable
private fun MedicationHome(
    slots: List<DoseSlotRow>, occurrences: List<OccurrenceRow>, history: List<OccurrenceRow>, exactAllowed: Boolean, notificationsAllowed: Boolean,
    onConfirm: (String) -> Unit, onSnooze: (String) -> Unit, onHelp: (String) -> Unit,
    onPhoto: (String) -> Unit, onSave: (String?, String, String, String, String, String) -> Unit,
    onDelete: (String) -> Unit, onExactPermission: () -> Unit, onNotificationPermission: () -> Unit,
    onLocalTest: () -> Unit, message: String?, clearMessage: () -> Unit,
) {
    val context = LocalContext.current
    var page by remember { mutableStateOf("today") }
    var editSlot by remember { mutableStateOf<DoseSlotRow?>(null) }
    var deleteSlot by remember { mutableStateOf<DoseSlotRow?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    val now = ZonedDateTime.now(ZoneId.of("Asia/Jerusalem"))
    val currentSchedules = slots.filter { it.enabled }.associate { it.id to it.version }
    val active = occurrences.filter {
        currentSchedules[it.slotId] == it.slotVersion &&
            it.status != "CONFIRMED" && it.scheduledAtMillis <= now.toInstant().toEpochMilli()
    }
    val next = slots.filter { it.enabled }.mapNotNull { row ->
        runCatching { DoseLogic.nextOccurrence(row.toDomain(), now).let { it.scheduledAt to row.label } }.getOrNull()
    }.minByOrNull { it.first }

    Scaffold(containerColor = Canvas, topBar = {
        Column(Modifier.fillMaxWidth().background(Ink).padding(horizontal = 22.dp, vertical = 22.dp)) {
            Text("שלום", color = Color(0xFFB8D5CA), style = MaterialTheme.typography.titleMedium)
            Text("התרופות שלי", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("תזכורות מקומיות · ${ZoneId.of("Asia/Jerusalem").id}", color = Color(0xFFD9E9E2), style = MaterialTheme.typography.bodyMedium)
        }
    }, floatingActionButton = {
        if (page == "settings") FloatingActionButton(onClick = { editSlot = null; showEditor = true }, containerColor = Green) {
            Icon(Icons.Default.Add, contentDescription = "הוספת תזכורת", tint = Color.White)
        }
    }, bottomBar = {
        NavigationBar(containerColor = Color.White) {
            NavigationBarItem(selected = page == "today", onClick = { page = "today" }, icon = { Icon(Icons.Default.Alarm, null) }, label = { Text("היום") })
            NavigationBarItem(selected = page == "history", onClick = { page = "history" }, icon = { Icon(Icons.Default.History, null) }, label = { Text("היסטוריה") })
            NavigationBarItem(selected = page == "settings", onClick = { page = "settings" }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("הגדרות") })
        }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (page == "today") {
                item {
                    Surface(shape = RoundedCornerShape(22.dp), color = if (exactAllowed) Pale else Color(0xFFFFF1D9)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (exactAllowed) "✓" else "!", color = if (exactAllowed) Green else Color(0xFF9C5700), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (exactAllowed) "תזכורות מדויקות מופעלות" else "צריך להפעיל תזכורות מדויקות", fontWeight = FontWeight.SemiBold, color = Ink)
                                Text(if (exactAllowed) "ההתראות תלויות גם בהרשאות ובהגדרות המכשיר" else "פתחו את הגדרות המכשיר כדי לאפשר תזמון מדויק", style = MaterialTheme.typography.bodySmall)
                            }
                            if (!exactAllowed) TextButton(onClick = onExactPermission) { Text("הגדרות") }
                        }
                    }
                }
                if (!notificationsAllowed) item {
                    Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFFFFF1D9)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("הודעות האפליקציה חסומות", fontWeight = FontWeight.SemiBold, color = Ink)
                                Text("ללא הרשאה, ייתכן שלא תופיע התראה.", style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = onNotificationPermission) { Text("הפעלה") }
                        }
                    }
                }
                if (active.isNotEmpty()) {
                    items(active, key = { it.id }) { event ->
                        AlarmCard(event, onConfirm, onSnooze, onHelp, onPhoto)
                    }
                } else {
                    item {
                        Surface(shape = RoundedCornerShape(26.dp), color = Color.White, shadowElevation = 2.dp) {
                            Column(Modifier.fillMaxWidth().padding(24.dp)) {
                                Box(Modifier.size(54.dp).clip(CircleShape).background(Pale), Alignment.Center) {
                                    Icon(Icons.Default.CheckCircle, null, tint = Green, modifier = Modifier.size(30.dp))
                                }
                                Spacer(Modifier.height(16.dp))
                                Text("אין תזכורת שממתינה לאישור", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Ink)
                                Spacer(Modifier.height(8.dp))
                                Text(next?.let { "הבאה: ${it.second} · ${it.first.toLocalTime().toString().take(5)}" } ?: "הוסיפו תזכורת בהגדרות", color = Color(0xFF53645E))
                                Spacer(Modifier.height(12.dp))
                                Text("האישור הוא דיווח עצמי ואינו מוכיח נטילה.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53645E))
                            }
                        }
                    }
                }
                item {
                    Text("התזכורות שלי", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Ink)
                }
                items(slots, key = { it.id }) { row -> SlotRow(row, onEdit = { editSlot = row; showEditor = true }) }
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = Color.White) {
                        Text("התראות למשפחה תלויות בשירות חיצוני ובהגדרות המשפחה. מצב הניטור אינו מאומת מתוך האפליקציה.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF53645E))
                    }
                }
            } else if (page == "history") {
                item { Text("היסטוריה · 90 הימים האחרונים", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Ink) }
                if (history.isEmpty()) item { EmptyCard("עדיין אין אירועים") }
                items(history, key = { it.id }) { e -> HistoryRow(e) }
                item { Text("ההיסטוריה נשמרת במכשיר בלבד.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53645E)) }
            } else {
                item { Text("הגדרות ומשפחה", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Ink) }
                item {
                    SettingCard("התראות", "בדקו שהודעות האפליקציה מאופשרות ושצליל ההתראה נשמע.") {
                        if (notificationsAllowed) context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        else onNotificationPermission()
                    }
                }
                item {
                    SettingCard("תזמון מדויק", if (exactAllowed) "ההרשאה זמינה כרגע." else "ללא הרשאה, זמן התזכורת עלול להשתנות.", onExactPermission)
                }
                item { SettingCard("בדיקת התראה מקומית", "מופיעה בעוד כחצי דקה. לא נשלחת הודעה למשפחה או לשירות הניטור.", onLocalTest) }
                item {
                    Surface(shape = RoundedCornerShape(20.dp), color = Color.White) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("ניטור למשפחה", fontWeight = FontWeight.Bold, color = Ink)
                            Text("הכתובת נשמרת מוצפנת במכשיר. מצב הניטור החיצוני מסומן כלא מאומת עד שהמשפחה בודקת את לוח Healthchecks ומבצעת בדיקת התראות נפרדת.", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                items(slots, key = { it.id }) { row ->
                    SlotRow(row, onEdit = { editSlot = row; showEditor = true }, onDelete = { deleteSlot = row })
                }
            }
        }
    }
    if (showEditor) {
        SlotEditor(existing = editSlot, onDismiss = { showEditor = false }, onSave = { id, label, time, url, grace, snooze -> onSave(id, label, time, url, grace, snooze); showEditor = false })
    }
    if (message != null) AlertDialog(onDismissRequest = clearMessage, confirmButton = { TextButton(onClick = clearMessage) { Text("הבנתי") } }, title = { Text("עדכון") }, text = { Text(message) })
    deleteSlot?.let { row ->
        AlertDialog(
            onDismissRequest = { deleteSlot = null },
            title = { Text("למחוק את התזכורת?") },
            text = { Text("פעולה זו מפסיקה את התזכורת המקומית. היא לא משנה את Healthchecks או את התראות המשפחה. יש לתאם את השינוי גם בלוח הניטור.") },
            confirmButton = { TextButton(onClick = { onDelete(row.id); deleteSlot = null }) { Text("מחיקה") } },
            dismissButton = { TextButton(onClick = { deleteSlot = null }) { Text("ביטול") } },
        )
    }
}

@Composable
private fun AlarmCard(event: OccurrenceRow, onConfirm: (String) -> Unit, onSnooze: (String) -> Unit, onHelp: (String) -> Unit, onPhoto: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(26.dp), color = Color.White, shadowElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val heading = if (System.currentTimeMillis() > event.graceDeadlineMillis) {
                "לא התקבל אישור בזמן"
            } else {
                "הגיע זמן התזכורת"
            }
            Text(heading, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Ink)
            Text("${event.label} · ${event.toDisplayTime(ZoneId.of("Asia/Jerusalem"))}", style = MaterialTheme.typography.titleMedium, color = Color(0xFF53645E))
            Button(onClick = { onConfirm(event.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp), shape = RoundedCornerShape(18.dp)) { Text("לקחתי", style = MaterialTheme.typography.titleLarge) }
            OutlinedButton(onClick = { onPhoto(event.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp), shape = RoundedCornerShape(16.dp)) { Text("צילום הקופסה") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { onSnooze(event.id) }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("עוד 10 דקות") }
                TextButton(onClick = { onHelp(event.id) }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("צריך עזרה") }
            }
            Text("אם אינך בטוח אם לקחת, פנה למשפחה או לצוות המטפל.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53645E))
        }
    }
}

@Composable
private fun SlotRow(row: DoseSlotRow, onEdit: () -> Unit, onDelete: (() -> Unit)? = null) {
    Surface(shape = RoundedCornerShape(18.dp), color = Color.White, modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(Pale), Alignment.Center) { Icon(Icons.Default.Alarm, null, tint = Green) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.label, fontWeight = FontWeight.SemiBold, color = Ink)
                Text("${row.localTime} · ${row.zoneId}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53645E))
            }
            Text("עריכה", color = Green, style = MaterialTheme.typography.labelLarge)
            if (onDelete != null) TextButton(onClick = onDelete) { Text("מחיקה") }
        }
    }
}

@Composable
private fun HistoryRow(e: OccurrenceRow) {
    val (status, color) = when (e.status) {
        "CONFIRMED" -> ("אושר${if (e.method == "PHOTO") " בצילום" else ""}" to Green)
        "HELP_REQUESTED" -> "בקשת עזרה נרשמה" to Color(0xFF9C5700)
        "OVERDUE_UNCONFIRMED" -> "לא התקבל אישור בזמן" to Color(0xFF9D3B32)
        else -> "ממתין לתזכורת" to Color(0xFF53645E)
    }
    Surface(shape = RoundedCornerShape(16.dp), color = Color.White) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(e.label, fontWeight = FontWeight.SemiBold, color = Ink); Text(status, color = color, style = MaterialTheme.typography.bodySmall) }
            val dayAndTime = if (e.localDate == LocalDate.now(ZoneId.of("Asia/Jerusalem")).toString()) e.toDisplayTime(ZoneId.of("Asia/Jerusalem")) else "${e.localDate} · ${e.toDisplayTime(ZoneId.of("Asia/Jerusalem"))}"
            Text(dayAndTime, color = Ink, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SettingCard(title: String, description: String, action: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = Color.White, modifier = Modifier.fillMaxWidth().clickable(onClick = action)) {
        Column(Modifier.padding(18.dp)) { Text(title, fontWeight = FontWeight.Bold, color = Ink); Spacer(Modifier.height(4.dp)); Text(description, style = MaterialTheme.typography.bodyMedium); Spacer(Modifier.height(8.dp)); Text("פתיחה", color = Green, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun EmptyCard(text: String) { Surface(shape = RoundedCornerShape(18.dp), color = Color.White) { Text(text, Modifier.padding(20.dp), color = Color(0xFF53645E)) } }

@Composable
private fun SlotEditor(existing: DoseSlotRow?, onDismiss: () -> Unit, onSave: (String?, String, String, String, String, String) -> Unit) {
    var label by remember(existing?.id) { mutableStateOf(existing?.label.orEmpty()) }
    var time by remember(existing?.id) { mutableStateOf(existing?.localTime ?: "08:00") }
    var endpoint by remember(existing?.id) { mutableStateOf("") }
    var grace by remember(existing?.id) { mutableStateOf(existing?.graceMinutes?.toString() ?: "30") }
    var snooze by remember(existing?.id) { mutableStateOf(existing?.snoozeMinutes?.toString() ?: "10") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "הוספת תזכורת" else "עריכת תזכורת") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("הזמנים הם לפי ההנחיות שקיבלתם מהצוות המטפל. אין כאן המלצה למינון.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(label, { label = it }, label = { Text("שם התזכורת") }, singleLine = true)
                OutlinedTextField(time, { time = it }, label = { Text("שעה (HH:mm)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(grace, { grace = it }, modifier = Modifier.weight(1f), label = { Text("חסד בדקות") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(snooze, { snooze = it }, modifier = Modifier.weight(1f), label = { Text("נודניק בדקות") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                OutlinedTextField(endpoint, { endpoint = it }, label = { Text(if (existing == null) "כתובת Healthchecks (אופציונלית)" else "כתובת חדשה (ריק = להשאיר קיימת)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Text("הכתובת סודית. אין לשתף אותה; היא נשמרת מוצפנת במכשיר.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF53645E))
            }
        },
        confirmButton = { TextButton(onClick = { onSave(existing?.id, label, time, endpoint, grace, snooze) }) { Text("שמירה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}
