package com.example.concretetally

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.concretetally.data.AppDatabase
import com.example.concretetally.data.ConcreteTally
import com.example.concretetally.data.TallyDao
import com.example.concretetally.export.ExcelExporter
import com.example.concretetally.ocr.AutoScanOutcome
import com.example.concretetally.ocr.TallyOcrParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

enum class AppScreen {
    HOME,
    AUTO_CAMERA,
    SEARCH
}

data class ActiveBatchConfig(
    val batchNo: String = "",
    val dokumAlani: String = "",
    val dokumElemani: String = ""
)

sealed class AutoScanBannerState {
    data class Saved(val tally: ConcreteTally) : AutoScanBannerState()
    data class Duplicate(val tally: ConcreteTally) : AutoScanBannerState()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dao = AppDatabase.getInstance(this).tallyDao()

        setContent {
            MaterialTheme {
                MainAppController(dao = dao)
            }
        }
    }
}

@Composable
fun MainAppController(dao: TallyDao) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentScreen by remember { mutableStateOf(AppScreen.HOME) }
    var editingTally by remember { mutableStateOf<ConcreteTally?>(null) }
    var isNewEntry by remember { mutableStateOf(false) }

    var activeBatch by remember { mutableStateOf(ActiveBatchConfig()) }
    var showBatchDialog by remember { mutableStateOf(false) }

    val allTallies by dao.getAllTallies().collectAsState(initial = emptyList())
    val totalAllVolume = remember(allTallies) { allTallies.sumOf { it.betonMiktari } }

    // Pre-populate activeBatch from latest saved tally if empty
    LaunchedEffect(Unit) {
        val latest = dao.getLatestTally()
        if (latest != null && activeBatch.batchNo.isBlank() && activeBatch.dokumAlani.isBlank()) {
            activeBatch = ActiveBatchConfig(
                batchNo = latest.batchNo,
                dokumAlani = latest.dokumAlani,
                dokumElemani = latest.dokumElemani
            )
        }
    }

    // Back button returns from sub-screens to Home Entry Menu
    BackHandler(enabled = currentScreen != AppScreen.HOME) {
        currentScreen = AppScreen.HOME
    }

    when (currentScreen) {
        AppScreen.HOME -> {
            HomeMenuScreen(
                totalTallies = allTallies.size,
                totalVolume = totalAllVolume,
                activeBatch = activeBatch,
                onEditBatchClick = { showBatchDialog = true },
                onOpenAutoCamera = { currentScreen = AppScreen.AUTO_CAMERA },
                onOpenManualEntry = {
                    editingTally = ConcreteTally(
                        batchNo = activeBatch.batchNo,
                        dokumAlani = activeBatch.dokumAlani,
                        dokumElemani = activeBatch.dokumElemani
                    )
                    isNewEntry = true
                },
                onOpenSearch = { currentScreen = AppScreen.SEARCH },
                onExportAllExcel = {
                    scope.launch {
                        val rows = dao.getAllForExport()
                        if (rows.isEmpty()) {
                            Toast.makeText(context, "Dışa aktarılacak kayıtlı fiş yok", Toast.LENGTH_SHORT).show()
                        } else {
                            ExcelExporter.exportAndShare(context, rows, "Tum_Beton_Sevk_Fisleri")
                        }
                    }
                }
            )
        }

        AppScreen.AUTO_CAMERA -> {
            AutoCameraScanScreen(
                dao = dao,
                tallies = allTallies,
                activeBatch = activeBatch,
                onEditBatchClick = { showBatchDialog = true },
                onBackToHome = { currentScreen = AppScreen.HOME },
                onEditTally = { tally ->
                    editingTally = tally
                    isNewEntry = false
                },
                onDeleteTally = { tally ->
                    scope.launch { dao.delete(tally) }
                }
            )
        }

        AppScreen.SEARCH -> {
            SearchScreen(
                dao = dao,
                onBackToHome = { currentScreen = AppScreen.HOME },
                onSelectTally = { tally ->
                    editingTally = tally
                    isNewEntry = false
                },
                onDeleteTally = { tally ->
                    scope.launch { dao.delete(tally) }
                }
            )
        }
    }

    if (showBatchDialog) {
        BatchConfigDialog(
            current = activeBatch,
            onDismiss = { showBatchDialog = false },
            onSave = { updated ->
                activeBatch = updated
                showBatchDialog = false
                Toast.makeText(context, "Aktif döküm/batch bilgisi güncellendi", Toast.LENGTH_SHORT).show()
            }
        )
    }

    editingTally?.let { tally ->
        TallyFullFormDialog(
            initialTally = tally,
            isNew = isNewEntry,
            onDismiss = { editingTally = null },
            onSave = { saved ->
                scope.launch {
                    if (isNewEntry) dao.insert(saved) else dao.update(saved)
                    if (saved.batchNo.isNotBlank() || saved.dokumAlani.isNotBlank() || saved.dokumElemani.isNotBlank()) {
                        activeBatch = ActiveBatchConfig(
                            batchNo = saved.batchNo,
                            dokumAlani = saved.dokumAlani,
                            dokumElemani = saved.dokumElemani
                        )
                    }
                    editingTally = null
                    Toast.makeText(context, "Fiş kaydedildi", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

/**
 * Giriş Sayfası (Home Menu):
 * Uygulama açıldığında doğrudan kamera yerine sadece ana seçimler gösterilir.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeMenuScreen(
    totalTallies: Int,
    totalVolume: Double,
    activeBatch: ActiveBatchConfig,
    onEditBatchClick: () -> Unit,
    onOpenAutoCamera: () -> Unit,
    onOpenManualEntry: () -> Unit,
    onOpenSearch: () -> Unit,
    onExportAllExcel: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("Beton Sevk Fişi Takip", fontWeight = FontWeight.Bold)
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Summary Status Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "Toplam Dökülen Beton",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            "%.2f m³".format(totalVolume),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primary
                    ) {
                        Text(
                            "$totalTallies Fiş",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Active Batch / Pour Target Card (used automatically during Auto-Camera scan)
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onEditBatchClick)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Aktif Döküm / Batch Etiketi",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        val summary = listOf(
                            activeBatch.batchNo.takeIf { it.isNotBlank() }?.let { "Batch: $it" },
                            activeBatch.dokumAlani.takeIf { it.isNotBlank() },
                            activeBatch.dokumElemani.takeIf { it.isNotBlank() }
                        ).filterNotNull().joinToString(" • ")

                        Text(
                            text = summary.ifBlank { "Tanımlanmadı (Otomatik taramada eklensin istiyorsanız dokunun)" },
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Icon(Icons.Default.Edit, contentDescription = "Batch Düzenle", tint = MaterialTheme.colorScheme.primary)
                }
            }

            Text(
                "İşlem Seçiniz",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp)
            )

            MenuOptionCard(
                title = "Otomatik Fiş & QR Tara (Kamera)",
                subtitle = "Kamerayı fişe veya QR koda tutun; fiş algılandığında otomatik okunur ve kaydedilir",
                icon = Icons.Default.QrCodeScanner,
                highlighted = true,
                onClick = onOpenAutoCamera
            )

            MenuOptionCard(
                title = "Manuel Fiş Girişi",
                subtitle = "Kamera kullanmadan yeni beton sevk fişi bilgilerini elle girin",
                icon = Icons.Default.EditNote,
                highlighted = false,
                onClick = onOpenManualEntry
            )

            MenuOptionCard(
                title = "Kayıtlı Fişler & Arama",
                subtitle = "İrsaliye no, tarih veya batch bilgisine göre arama yapın ve kayıtları düzenleyin",
                icon = Icons.Default.Search,
                highlighted = false,
                onClick = onOpenSearch
            )

            MenuOptionCard(
                title = "Excel'e Aktar (.xlsx)",
                subtitle = "Tüm sevk fişlerini ve toplam metrajı Excel dosyası olarak dışa aktarın",
                icon = Icons.Default.FileDownload,
                highlighted = false,
                onClick = onExportAllExcel
            )
        }
    }
}

@Composable
private fun MenuOptionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (highlighted) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
                    )
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }

            Icon(Icons.Default.ChevronRight, contentDescription = null)
        }
    }
}

/**
 * Otomatik Kamera Tarama Ekranı:
 * Kamera fişi veya QR kodu gördüğünde otomatik analiz eder ve veritabanına kaydeder.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoCameraScanScreen(
    dao: TallyDao,
    tallies: List<ConcreteTally>,
    activeBatch: ActiveBatchConfig,
    onEditBatchClick: () -> Unit,
    onBackToHome: () -> Unit,
    onEditTally: (ConcreteTally) -> Unit,
    onDeleteTally: (ConcreteTally) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    var autoScanEnabled by remember { mutableStateOf(true) }
    var isProcessingFrame by remember { mutableStateOf(false) }
    var cooldownActive by remember { mutableStateOf(false) }
    var candidateDedupKey by remember { mutableStateOf("") }
    var candidateConfirmCount by remember { mutableIntStateOf(0) }
    val sessionSavedKeys = remember { mutableStateListOf<String>() }

    var bannerState by remember { mutableStateOf<AutoScanBannerState?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }

    val currentAutoScanEnabled by rememberUpdatedState(autoScanEnabled)
    val currentActiveBatch by rememberUpdatedState(activeBatch)

    // Cooldown timer after an auto-save so the user has time to move to the next slip
    LaunchedEffect(cooldownActive) {
        if (cooldownActive) {
            delay(3000L)
            cooldownActive = false
            candidateDedupKey = ""
            candidateConfirmCount = 0
        }
    }

    suspend fun handleAutoDetectedTicket(outcome: AutoScanOutcome.TicketDetected) {
        val batch = currentActiveBatch
        val enriched = outcome.tally.copy(
            batchNo = outcome.tally.batchNo.ifBlank { batch.batchNo },
            dokumAlani = outcome.tally.dokumAlani.ifBlank { batch.dokumAlani },
            dokumElemani = outcome.tally.dokumElemani.ifBlank { batch.dokumElemani }
        )

        val existsInSession = sessionSavedKeys.contains(outcome.dedupKey)
        val existsInDbByIrsaliye = enriched.irsaliyeNo.isNotBlank() &&
            dao.countByIrsaliyeNo(enriched.irsaliyeNo) > 0
        val existsInDbByQr = enriched.qrKodVerisi.isNotBlank() &&
            dao.countByQrData(enriched.qrKodVerisi) > 0

        if (existsInSession || existsInDbByIrsaliye || existsInDbByQr) {
            bannerState = AutoScanBannerState.Duplicate(enriched)
            cooldownActive = true
            return
        }

        val newId = dao.insertAndGetId(enriched)
        val savedRecord = enriched.copy(id = newId)
        sessionSavedKeys.add(outcome.dedupKey)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        bannerState = AutoScanBannerState.Saved(savedRecord)
        cooldownActive = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBackToHome) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Girişe Dön")
                    }
                },
                title = {
                    Column {
                        Text("Otomatik Fiş Tarama", fontWeight = FontWeight.Bold)
                        Text(
                            if (autoScanEnabled) "Fiş görüldüğünde otomatik kaydedilir" else "Otomatik tarama duraklatıldı",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                actions = {
                    FilterChip(
                        selected = autoScanEnabled,
                        onClick = {
                            autoScanEnabled = !autoScanEnabled
                            candidateConfirmCount = 0
                            candidateDedupKey = ""
                        },
                        label = { Text(if (autoScanEnabled) "Oto: AÇIK" else "Oto: KAPALI") },
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Camera Viewport
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.54f)
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                            cameraProviderFuture.addListener({
                                val cameraProvider = cameraProviderFuture.get()
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val capture = ImageCapture.Builder()
                                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                                    .build()
                                imageCapture = capture

                                val imageAnalysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                    .also { analysis ->
                                        analysis.setAnalyzer(analysisExecutor) { proxy ->
                                            if (!currentAutoScanEnabled || isProcessingFrame || cooldownActive) {
                                                proxy.close()
                                                return@setAnalyzer
                                            }
                                            isProcessingFrame = true
                                            scope.launch {
                                                try {
                                                    val outcome = TallyOcrParser.analyzeFrameForAutoScan(proxy)
                                                    if (outcome is AutoScanOutcome.TicketDetected) {
                                                        // Require 2 consecutive matching frames (or immediate on clear QR)
                                                        if (outcome.hasQr || candidateDedupKey == outcome.dedupKey) {
                                                            candidateConfirmCount++
                                                        } else {
                                                            candidateDedupKey = outcome.dedupKey
                                                            candidateConfirmCount = 1
                                                        }

                                                        if (outcome.hasQr || candidateConfirmCount >= 2) {
                                                            candidateConfirmCount = 0
                                                            candidateDedupKey = ""
                                                            handleAutoDetectedTicket(outcome)
                                                        }
                                                    } else {
                                                        candidateConfirmCount = 0
                                                        candidateDedupKey = ""
                                                    }
                                                } finally {
                                                    isProcessingFrame = false
                                                }
                                            }
                                        }
                                    }

                                cameraProvider.unbindAll()
                                cameraProvider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    capture,
                                    imageAnalysis
                                )
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        }
                    )

                    // Framing Guide Box
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                            .border(
                                width = 2.dp,
                                color = if (cooldownActive) Color(0xFF4CAF50) else Color.White.copy(alpha = 0.75f),
                                shape = RoundedCornerShape(16.dp)
                            )
                    )

                    // Top Status / Auto-Save Result Banner
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(10.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        bannerState?.let { state ->
                            when (state) {
                                is AutoScanBannerState.Saved -> {
                                    Surface(
                                        color = Color(0xEE1B5E20),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    "✓ Otomatik Kaydedildi!",
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                                Text(
                                                    "İrsaliye: ${state.tally.irsaliyeNo.ifBlank { "-" }} • ${state.tally.betonMiktari} m³ (${state.tally.betonSinifi.ifBlank { "-" }})",
                                                    color = Color.White,
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                            TextButton(onClick = { onEditTally(state.tally) }) {
                                                Text("Düzenle", color = Color(0xFFA5D6A7), fontWeight = FontWeight.Bold)
                                            }
                                            TextButton(onClick = {
                                                scope.launch {
                                                    dao.delete(state.tally)
                                                    bannerState = null
                                                    Toast.makeText(context, "Kayıt geri alındı", Toast.LENGTH_SHORT).show()
                                                }
                                            }) {
                                                Text("Geri Al", color = Color(0xFFFFCDD2))
                                            }
                                        }
                                    }
                                }

                                is AutoScanBannerState.Duplicate -> {
                                    Surface(
                                        color = Color(0xEE0D47A1),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    "ℹ Bu Fiş Zaten Kayıtlı",
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                                Text(
                                                    "İrsaliye: ${state.tally.irsaliyeNo.ifBlank { "-" }} • ${state.tally.betonMiktari} m³",
                                                    color = Color.White,
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                            TextButton(onClick = {
                                                scope.launch {
                                                    val id = dao.insertAndGetId(state.tally)
                                                    bannerState = AutoScanBannerState.Saved(state.tally.copy(id = id))
                                                }
                                            }) {
                                                Text("Yine de Kaydet", color = Color(0xFFBBDEFB), fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bottom Overlay: Active Batch Pill + Manual Snapshot Button
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(10.dp)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = onEditBatchClick)
                        ) {
                            val batchLabel = listOf(
                                activeBatch.batchNo.takeIf { it.isNotBlank() }?.let { "Batch: $it" },
                                activeBatch.dokumAlani.takeIf { it.isNotBlank() },
                                activeBatch.dokumElemani.takeIf { it.isNotBlank() }
                            ).filterNotNull().joinToString(" | ")

                            Text(
                                text = batchLabel.ifBlank { "Batch / Döküm Alanı Seç" },
                                color = Color.White,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }

                        Spacer(Modifier.width(8.dp))

                        FilledTonalButton(
                            onClick = {
                                val capture = imageCapture ?: return@FilledTonalButton
                                capture.takePicture(
                                    ContextCompat.getMainExecutor(context),
                                    object : ImageCapture.OnImageCapturedCallback() {
                                        override fun onCaptureSuccess(image: ImageProxy) {
                                            scope.launch {
                                                val parsed = TallyOcrParser.scanImageProxy(image)
                                                val enriched = parsed.copy(
                                                    batchNo = activeBatch.batchNo,
                                                    dokumAlani = activeBatch.dokumAlani,
                                                    dokumElemani = activeBatch.dokumElemani
                                                )
                                                val newId = dao.insertAndGetId(enriched)
                                                val saved = enriched.copy(id = newId)
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                bannerState = AutoScanBannerState.Saved(saved)
                                            }
                                        }

                                        override fun onError(exception: ImageCaptureException) {
                                            Toast.makeText(context, "Manuel çekim başarısız", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                )
                            }
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Anlık Çek")
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text("Kamera İzni Ver")
                        }
                    }
                }
            }

            HorizontalDivider()

            // Bottom List: Recently Auto-Saved Tallies
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.46f),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(tallies, key = { it.id }) { item ->
                    TallySummaryCard(
                        tally = item,
                        onClick = { onEditTally(item) },
                        onDelete = { onDeleteTally(item) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    dao: TallyDao,
    onBackToHome: () -> Unit,
    onSelectTally: (ConcreteTally) -> Unit,
    onDeleteTally: (ConcreteTally) -> Unit
) {
    val context = LocalContext.current
    var tallyNumberQuery by remember { mutableStateOf("") }
    var dateQuery by remember { mutableStateOf("") }
    var batchQuery by remember { mutableStateOf("") }
    var showDatePicker by remember { mutableStateOf(false) }

    val results by remember(tallyNumberQuery, dateQuery, batchQuery) {
        dao.searchTallies(tallyNumberQuery.trim(), dateQuery.trim(), batchQuery.trim())
    }.collectAsState(initial = emptyList())

    val filteredVolume = remember(results) { results.sumOf { it.betonMiktari } }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBackToHome) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Girişe Dön")
                    }
                },
                title = {
                    Text("Kayıtlı Fişler & Arama", fontWeight = FontWeight.Bold)
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = tallyNumberQuery,
                onValueChange = { tallyNumberQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("İrsaliye No (Örn: 88924)") },
                leadingIcon = { Icon(Icons.Default.Numbers, contentDescription = null) },
                trailingIcon = {
                    if (tallyNumberQuery.isNotEmpty()) {
                        IconButton(onClick = { tallyNumberQuery = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "Temizle")
                        }
                    }
                }
            )

            OutlinedTextField(
                value = batchQuery,
                onValueChange = { batchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Batch No / Döküm Alanı / Eleman") },
                leadingIcon = { Icon(Icons.Default.Layers, contentDescription = null) },
                trailingIcon = {
                    if (batchQuery.isNotEmpty()) {
                        IconButton(onClick = { batchQuery = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "Temizle")
                        }
                    }
                }
            )

            OutlinedTextField(
                value = dateQuery,
                onValueChange = { dateQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Tarih (Örn: 3.12.2026 veya 12.2026)") },
                leadingIcon = { Icon(Icons.Default.DateRange, contentDescription = null) },
                trailingIcon = {
                    Row {
                        if (dateQuery.isNotEmpty()) {
                            IconButton(onClick = { dateQuery = "" }) {
                                Icon(Icons.Default.Clear, contentDescription = "Temizle")
                            }
                        }
                        IconButton(onClick = { showDatePicker = true }) {
                            Icon(Icons.Default.CalendarMonth, contentDescription = "Takvimden Seç")
                        }
                    }
                }
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "${results.size} Fiş Bulundu",
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Filtreli Toplam: %.2f m³".format(filteredVolume),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Button(
                        onClick = {
                            if (results.isEmpty()) {
                                Toast.makeText(context, "Dışa aktarılacak sonuç yok", Toast.LENGTH_SHORT).show()
                            } else {
                                ExcelExporter.exportAndShare(context, results, "Filtreli_Beton_Fisleri")
                            }
                        }
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Sonuçları Excel")
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(results, key = { it.id }) { item ->
                    TallySummaryCard(
                        tally = item,
                        onClick = { onSelectTally(item) },
                        onDelete = { onDeleteTally(item) }
                    )
                }
            }
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { millis ->
                        val localDate = Instant.ofEpochMilli(millis)
                            .atZone(ZoneId.systemDefault())
                            .toLocalDate()
                        dateQuery = localDate.format(DateTimeFormatter.ofPattern("d.M.yyyy"))
                    }
                    showDatePicker = false
                }) {
                    Text("Seç")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("İptal") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

@Composable
fun BatchConfigDialog(
    current: ActiveBatchConfig,
    onDismiss: () -> Unit,
    onSave: (ActiveBatchConfig) -> Unit
) {
    var batchNo by remember { mutableStateOf(current.batchNo) }
    var dokumAlani by remember { mutableStateOf(current.dokumAlani) }
    var dokumElemani by remember { mutableStateOf(current.dokumElemani) }
    val quickElements = listOf("Radye Temel", "Kolon / Perde", "Tabliye / Döşeme", "Kiriş", "Grobeton")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Aktif Döküm / Batch Bilgisi") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Otomatik taramada okutulan tüm fişlere bu bilgiler otomatik eklenecektir:",
                    style = MaterialTheme.typography.bodySmall
                )
                FormField("Batch / Parti No (Örn: B-01)", batchNo) { batchNo = it }
                FormField("Döküm Alanı / Blok-Kat (Örn: B6-2 Zemin Kat)", dokumAlani) { dokumAlani = it }
                FormField("Döküm Yapılan Eleman", dokumElemani) { dokumElemani = it }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickElements.forEach { elem ->
                        FilterChip(
                            selected = dokumElemani.equals(elem, ignoreCase = true),
                            onClick = { dokumElemani = elem },
                            label = { Text(elem) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    ActiveBatchConfig(
                        batchNo = batchNo.trim(),
                        dokumAlani = dokumAlani.trim(),
                        dokumElemani = dokumElemani.trim()
                    )
                )
            }) {
                Text("Uygula")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("İptal") }
        }
    )
}

@Composable
fun TallySummaryCard(
    tally: ConcreteTally,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "İrsaliye #${tally.irsaliyeNo.ifBlank { "-" }} • ${tally.duzenlemeTarihi.ifBlank { tally.fiiliSevkTarihi.ifBlank { "Tarihsiz" } }}",
                    fontWeight = FontWeight.Bold
                )
                if (tally.batchNo.isNotBlank() || tally.dokumAlani.isNotBlank() || tally.dokumElemani.isNotBlank()) {
                    Text(
                        "Batch: ${tally.batchNo.ifBlank { "-" }} | Alan: ${tally.dokumAlani.ifBlank { "-" }} (${tally.dokumElemani.ifBlank { "-" }})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
                Text(
                    "Miktar: ${tally.betonMiktari} m³ | Sınıf: ${tally.betonSinifi.ifBlank { "-" }} | Mikser: ${tally.mikserPlaka.ifBlank { "-" }}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Sil")
            }
        }
    }
}

@Composable
fun TallyFullFormDialog(
    initialTally: ConcreteTally,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (ConcreteTally) -> Unit
) {
    // 0. Batch & Pour Info
    var batchNo by remember { mutableStateOf(initialTally.batchNo) }
    var dokumAlani by remember { mutableStateOf(initialTally.dokumAlani) }
    var dokumElemani by remember { mutableStateOf(initialTally.dokumElemani) }

    // 1. Waybill & Dates
    var irsaliyeNo by remember { mutableStateOf(initialTally.irsaliyeNo) }
    var duzenlemeTarihi by remember { mutableStateOf(initialTally.duzenlemeTarihi) }
    var fiiliSevkTarihi by remember { mutableStateOf(initialTally.fiiliSevkTarihi) }
    var uretimTarihi by remember { mutableStateOf(initialTally.uretimTarihi) }
    var uretimSaati by remember { mutableStateOf(initialTally.uretimSaati) }

    // 2. Customer & Site
    var musteriAdi by remember { mutableStateOf(initialTally.musteriAdi) }
    var musteriAdres by remember { mutableStateOf(initialTally.musteriAdres) }
    var vergiDairesi by remember { mutableStateOf(initialTally.vergiDairesi) }
    var vergiNo by remember { mutableStateOf(initialTally.vergiNo) }
    var santiyeAdi by remember { mutableStateOf(initialTally.santiyeAdi) }
    var santiyeAdres by remember { mutableStateOf(initialTally.santiyeAdres) }

    // 3. Concrete Specs
    var betonSinifi by remember { mutableStateOf(initialTally.betonSinifi) }
    var betonKodu by remember { mutableStateOf(initialTally.betonKodu) }
    var dokumSekli by remember { mutableStateOf(initialTally.dokumSekli) }
    var betonMiktari by remember {
        mutableStateOf(if (initialTally.betonMiktari == 0.0 && isNew) "" else initialTally.betonMiktari.toString())
    }
    var basincDayanimi by remember { mutableStateOf(initialTally.basincDayanimi) }
    var uyumluluk7_28 by remember { mutableStateOf(initialTally.uyumluluk7_28) }
    var cevreselEtki by remember { mutableStateOf(initialTally.cevreselEtki) }
    var cimentoTipi by remember { mutableStateOf(initialTally.cimentoTipi) }
    var kivamSinifi by remember { mutableStateOf(initialTally.kivamSinifi) }
    var mineralKatkiTipi by remember { mutableStateOf(initialTally.mineralKatkiTipi) }
    var dmax by remember { mutableStateOf(initialTally.dmax) }
    var kimyasalKatkiTipi by remember { mutableStateOf(initialTally.kimyasalKatkiTipi) }
    var klorurIcerigi by remember { mutableStateOf(initialTally.klorurIcerigi) }
    var ilaveKatki by remember { mutableStateOf(initialTally.ilaveKatki) }
    var yogunluk by remember { mutableStateOf(initialTally.yogunluk) }

    // 4. Fleet
    var pompaPlaka by remember { mutableStateOf(initialTally.pompaPlaka) }
    var pompaSoforu by remember { mutableStateOf(initialTally.pompaSoforu) }
    var mikserPlaka by remember { mutableStateOf(initialTally.mikserPlaka) }
    var mikserSoforu by remember { mutableStateOf(initialTally.mikserSoforu) }

    // 5. Site Timing & Signoff
    var santiyeVarisSaati by remember { mutableStateOf(initialTally.santiyeVarisSaati) }
    var bosaltmaBaslama by remember { mutableStateOf(initialTally.bosaltmaBaslama) }
    var bosaltmaBitirme by remember { mutableStateOf(initialTally.bosaltmaBitirme) }
    var teslimEden by remember { mutableStateOf(initialTally.teslimEden) }
    var teslimAlan by remember { mutableStateOf(initialTally.teslimAlan) }

    // 6. Supplier
    var ureticiFirma by remember { mutableStateOf(initialTally.ureticiFirma) }
    var mersisNo by remember { mutableStateOf(initialTally.mersisNo) }
    var ticSicNo by remember { mutableStateOf(initialTally.ticSicNo) }
    var ureticiTelefon by remember { mutableStateOf(initialTally.ureticiTelefon) }

    var showDebugText by remember { mutableStateOf(false) }

    val quickElements = listOf("Radye Temel", "Kolon / Perde", "Tabliye / Döşeme", "Kiriş", "Grobeton")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Yeni Beton Sevk Fişi" else "Fiş Detayları & Düzenle") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (initialTally.qrKodVerisi.isNotBlank()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Text(
                                "QR Kod Verisi",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF1B5E20),
                                style = MaterialTheme.typography.labelMedium
                            )
                            Text(
                                text = initialTally.qrKodVerisi,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                SectionHeader("0. Döküm / Batch Bilgileri")
                FormField("Batch / Parti No (Örn: B-01)", batchNo) { batchNo = it }
                FormField("Döküm Alanı / Blok-Kat (Örn: B6-2 Zemin Kat)", dokumAlani) { dokumAlani = it }
                FormField("Döküm Yapılan Eleman", dokumElemani) { dokumElemani = it }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickElements.forEach { elem ->
                        FilterChip(
                            selected = dokumElemani.equals(elem, ignoreCase = true),
                            onClick = { dokumElemani = elem },
                            label = { Text(elem) }
                        )
                    }
                }

                SectionHeader("1. İrsaliye & Miktar")
                FormField("İrsaliye No", irsaliyeNo) { irsaliyeNo = it }
                OutlinedTextField(
                    value = betonMiktari,
                    onValueChange = { betonMiktari = it },
                    label = { Text("Beton Miktarı (m³)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                FormField("Beton Sınıfı", betonSinifi) { betonSinifi = it }
                FormField("Düzenleme Tarihi", duzenlemeTarihi) { duzenlemeTarihi = it }
                FormField("Fiili Sevk Tarihi", fiiliSevkTarihi) { fiiliSevkTarihi = it }
                FormField("Üretim Tarihi", uretimTarihi) { uretimTarihi = it }
                FormField("Üretim Saati", uretimSaati) { uretimSaati = it }

                SectionHeader("2. Müşteri & Şantiye")
                FormField("Müşteri Adı", musteriAdi) { musteriAdi = it }
                FormField("Müşteri Adres", musteriAdres) { musteriAdres = it }
                FormField("Vergi Dairesi", vergiDairesi) { vergiDairesi = it }
                FormField("Vergi No", vergiNo) { vergiNo = it }
                FormField("Şantiye Adı", santiyeAdi) { santiyeAdi = it }
                FormField("Şantiye Adres", santiyeAdres) { santiyeAdres = it }

                SectionHeader("3. Beton & Teknik Özellikler")
                FormField("Beton Kodu", betonKodu) { betonKodu = it }
                FormField("Döküm Şekli", dokumSekli) { dokumSekli = it }
                FormField("B. Dayanım", basincDayanimi) { basincDayanimi = it }
                FormField("7/28 Uyumlu", uyumluluk7_28) { uyumluluk7_28 = it }
                FormField("Çevresel Etki", cevreselEtki) { cevreselEtki = it }
                FormField("Çimento Tipi", cimentoTipi) { cimentoTipi = it }
                FormField("Kıvam Sınıfı", kivamSinifi) { kivamSinifi = it }
                FormField("M. Katkı Tipi", mineralKatkiTipi) { mineralKatkiTipi = it }
                FormField("Dmax", dmax) { dmax = it }
                FormField("K. Katkı Tipi", kimyasalKatkiTipi) { kimyasalKatkiTipi = it }
                FormField("Klorür İçeriği", klorurIcerigi) { klorurIcerigi = it }
                FormField("İlave Katkı", ilaveKatki) { ilaveKatki = it }
                FormField("Yoğunluk", yogunluk) { yogunluk = it }

                SectionHeader("4. Pompa & Mikser Bilgileri")
                FormField("Pompa Plaka", pompaPlaka) { pompaPlaka = it }
                FormField("Pompa Şoförü", pompaSoforu) { pompaSoforu = it }
                FormField("Mikser Plaka", mikserPlaka) { mikserPlaka = it }
                FormField("Mikser Şoförü", mikserSoforu) { mikserSoforu = it }

                SectionHeader("5. Şantiye Saatleri & Teslim")
                FormField("Şantiye Varış Saati", santiyeVarisSaati) { santiyeVarisSaati = it }
                FormField("Boşaltma Başlama", bosaltmaBaslama) { bosaltmaBaslama = it }
                FormField("Boşaltma Bitirme", bosaltmaBitirme) { bosaltmaBitirme = it }
                FormField("Teslim Eden", teslimEden) { teslimEden = it }
                FormField("Teslim Alan", teslimAlan) { teslimAlan = it }

                SectionHeader("6. Üretici Firma Bilgileri")
                FormField("Üretici Firma", ureticiFirma) { ureticiFirma = it }
                FormField("Mersis No", mersisNo) { mersisNo = it }
                FormField("Tic. Sic. No", ticSicNo) { ticSicNo = it }
                FormField("Üretici Telefon", ureticiTelefon) { ureticiTelefon = it }

                if (initialTally.rawOcrText.isNotBlank() || initialTally.qrKodVerisi.isNotBlank()) {
                    TextButton(onClick = { showDebugText = !showDebugText }) {
                        Text(if (showDebugText) "Ham QR / OCR Metnini Gizle" else "Ham QR / OCR Metnini Göster")
                    }
                    if (showDebugText) {
                        if (initialTally.qrKodVerisi.isNotBlank()) {
                            Text("QR: ${initialTally.qrKodVerisi}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (initialTally.rawOcrText.isNotBlank()) {
                            Text("OCR:\n${initialTally.rawOcrText}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    initialTally.copy(
                        batchNo = batchNo.trim(),
                        dokumAlani = dokumAlani.trim(),
                        dokumElemani = dokumElemani.trim(),
                        irsaliyeNo = irsaliyeNo.trim(),
                        duzenlemeTarihi = duzenlemeTarihi.trim(),
                        fiiliSevkTarihi = fiiliSevkTarihi.trim(),
                        uretimTarihi = uretimTarihi.trim(),
                        uretimSaati = uretimSaati.trim(),
                        musteriAdi = musteriAdi.trim(),
                        musteriAdres = musteriAdres.trim(),
                        vergiDairesi = vergiDairesi.trim(),
                        vergiNo = vergiNo.trim(),
                        santiyeAdi = santiyeAdi.trim(),
                        santiyeAdres = santiyeAdres.trim(),
                        betonSinifi = betonSinifi.trim(),
                        betonKodu = betonKodu.trim(),
                        dokumSekli = dokumSekli.trim(),
                        betonMiktari = betonMiktari.replace(',', '.').toDoubleOrNull() ?: 0.0,
                        basincDayanimi = basincDayanimi.trim(),
                        uyumluluk7_28 = uyumluluk7_28.trim(),
                        cevreselEtki = cevreselEtki.trim(),
                        cimentoTipi = cimentoTipi.trim(),
                        kivamSinifi = kivamSinifi.trim(),
                        mineralKatkiTipi = mineralKatkiTipi.trim(),
                        dmax = dmax.trim(),
                        kimyasalKatkiTipi = kimyasalKatkiTipi.trim(),
                        klorurIcerigi = klorurIcerigi.trim(),
                        ilaveKatki = ilaveKatki.trim(),
                        yogunluk = yogunluk.trim(),
                        pompaPlaka = pompaPlaka.trim(),
                        pompaSoforu = pompaSoforu.trim(),
                        mikserPlaka = mikserPlaka.trim(),
                        mikserSoforu = mikserSoforu.trim(),
                        santiyeVarisSaati = santiyeVarisSaati.trim(),
                        bosaltmaBaslama = bosaltmaBaslama.trim(),
                        bosaltmaBitirme = bosaltmaBitirme.trim(),
                        teslimEden = teslimEden.trim(),
                        teslimAlan = teslimAlan.trim(),
                        ureticiFirma = ureticiFirma.trim(),
                        mersisNo = mersisNo.trim(),
                        ticSicNo = ticSicNo.trim(),
                        ureticiTelefon = ureticiTelefon.trim()
                    )
                )
            }) {
                Text("Kaydet")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("İptal") }
        }
    )
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp)
    )
}

@Composable
private fun FormField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
}
