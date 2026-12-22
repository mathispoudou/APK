package com.mtgscanner.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = AppDatabase.getDatabase(this)
        val dao = db.cardDao()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                MTGScannerApp(dao = dao)
            }
        }
    }
}

@Composable
fun MTGScannerApp(dao: CardDao) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val cards by dao.getAllCards().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.QrCodeScanner, contentDescription = "Scanner") },
                    label = { Text("Scanner") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Inventory2, contentDescription = "Collection") },
                    label = { Text("Collection (${cards.sumOf { it.quantity }})") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.BarChart, contentDescription = "Stats & CSV") },
                    label = { Text("Stats / CSV") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (selectedTab) {
                0 -> ScannerTab(
                    onAddCard = { card ->
                        scope.launch {
                            val existing = dao.getCardById(card.id)
                            if (existing != null) {
                                dao.update(existing.copy(quantity = existing.quantity + 1))
                            } else {
                                dao.insertOrReplace(card)
                            }
                            Toast.makeText(context, "+1 ${card.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                1 -> CollectionTab(
                    cards = cards,
                    onIncrement = { card ->
                        scope.launch { dao.update(card.copy(quantity = card.quantity + 1)) }
                    },
                    onDecrement = { card ->
                        scope.launch {
                            if (card.quantity > 1) dao.update(card.copy(quantity = card.quantity - 1))
                            else dao.delete(card)
                        }
                    }
                )
                2 -> StatsAndCsvTab(
                    cards = cards,
                    onExportCsv = { shareCsv(context, cards) }
                )
            }
        }
    }
}

@Composable
fun ScannerTab(onAddCard: (CardEntity) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) launcher.launch(Manifest.permission.CAMERA)
    }

    var autoScanEnabled by remember { mutableStateOf(true) }
    var autoAddEnabled by remember { mutableStateOf(false) }
    var lastDetectedTitle by remember { mutableStateOf("En attente d'une carte...") }
    var isLookupRunning by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<CardEntity>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    val analyzer = remember(autoScanEnabled, isLookupRunning, autoAddEnabled) {
        CardTextAnalyzer(
            isEnabled = { autoScanEnabled && !isLookupRunning },
            cooldownMs = 5000L,
            minIntervalMs = 1500L
        ) { rawTitle, _ ->
            scope.launch {
                isLookupRunning = true
                isLoading = true
                lastDetectedTitle = rawTitle
                searchQuery = rawTitle
                val results = ScryfallClient.searchCards(rawTitle)
                searchResults = results
                if (autoAddEnabled && results.isNotEmpty()) {
                    onAddCard(results.first())
                }
                isLoading = false
                isLookupRunning = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Zone caméra CameraX + ImageAnalysis ML Kit
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            if (hasCameraPermission) {
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                        cameraProviderFuture.addListener({
                            val cameraProvider = cameraProviderFuture.get()
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }
                            val imageAnalysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                                .also { it.setAnalyzer(analysisExecutor, analyzer) }
                            try {
                                cameraProvider.unbindAll()
                                cameraProvider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    imageAnalysis
                                )
                            } catch (_: Exception) {}
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    },
                    modifier = Modifier.fillMaxSize()
                )
                // Cadre de guidage carte + zone titre en haut
                Surface(
                    modifier = Modifier.size(width = 160.dp, height = 220.dp),
                    color = Color.Transparent,
                    border = BorderStroke(2.dp, Color(0xFF90CAF9)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .padding(4.dp),
                            color = Color(0x3390CAF9),
                            border = BorderStroke(1.dp, Color(0xFF90CAF9)),
                            shape = RoundedCornerShape(6.dp)
                        ) {}
                    }
                }
            } else {
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                    Text("Autoriser la caméra")
                }
            }
        }

        Column(modifier = Modifier.padding(12.dp)) {
            // Contrôles scan auto & anti-doublon
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = autoScanEnabled,
                    onClick = { autoScanEnabled = !autoScanEnabled },
                    label = { Text("Scan auto") }
                )
                FilterChip(
                    selected = autoAddEnabled,
                    onClick = { autoAddEnabled = !autoAddEnabled },
                    label = { Text("Ajout auto") }
                )
            }

            Text(
                text = "Dernier titre lu : $lastDetectedTitle",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp)
            )

            // Barre de recherche rapide / secours manuel
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Nom de la carte (FR ou EN)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            isLoading = true
                            searchResults = ScryfallClient.searchCards(searchQuery)
                            isLoading = false
                        }
                    },
                    enabled = searchQuery.length >= 2 && !isLoading
                ) {
                    Icon(Icons.Default.Search, contentDescription = "Chercher")
                }
            }

            if (isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(searchResults) { card ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(card.name, fontWeight = FontWeight.Bold)
                                Text(
                                    "${card.typeLine} • ${card.setCode} #${card.collectorNumber}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    "Prix estimé : ${String.format(Locale.FRANCE, "%.2f
