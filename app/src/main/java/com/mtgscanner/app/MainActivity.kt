package com.mtgscanner.app

import android.Manifest
import android.content.Context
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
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
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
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
                            if (card.quantity > 1) {
                                dao.update(card.copy(quantity = card.quantity - 1))
                            } else {
                                dao.delete(card)
                            }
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
        if (!hasCameraPermission) {
            launcher.launch(Manifest.permission.CAMERA)
        }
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
                            } catch (_: Exception) {
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    },
                    modifier = Modifier.fillMaxSize()
                )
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
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(searchResults) { card ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .padding(12.dp)
                                .fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(card.name, fontWeight = FontWeight.Bold)
                                Text(
                                    "${card.typeLine} • ${card.setCode} #${card.collectorNumber}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = "Prix estimé : " + formatEur(card.priceEur),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            FilledTonalIconButton(onClick = { onAddCard(card) }) {
                                Icon(Icons.Default.Add, contentDescription = "Ajouter")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CollectionTab(
    cards: List<CardEntity>,
    onIncrement: (CardEntity) -> Unit,
    onDecrement: (CardEntity) -> Unit
) {
    var nameFilter by remember { mutableStateOf("") }
    var colorFilter by remember { mutableStateOf("Toutes") }
    var typeFilter by remember { mutableStateOf("Tous") }

    val colorOptions = listOf("Toutes", "W", "U", "B", "R", "G", "C")
    val typeOptions = listOf(
        "Tous", "Créature", "Éphémère", "Rituel",
        "Enchantement", "Artefact", "Planeswalker", "Terrain"
    )

    val filtered = cards.filter { c ->
        val matchName = nameFilter.isBlank() || c.name.contains(nameFilter, ignoreCase = true)
        val matchColor = colorFilter == "Toutes" || c.colors.contains(colorFilter)
        val matchType = typeFilter == "Tous" || c.mainType == typeFilter
        matchName && matchColor && matchType
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
    ) {
        OutlinedTextField(
            value = nameFilter,
            onValueChange = { nameFilter = it },
            label = { Text("Filtrer par nom...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            colorOptions.forEach { col ->
                FilterChip(
                    selected = colorFilter == col,
                    onClick = { colorFilter = col },
                    label = { Text(col) }
                )
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            typeOptions.forEach { t ->
                FilterChip(
                    selected = typeFilter == t,
                    onClick = { typeFilter = t },
                    label = { Text(t) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.id }) { card ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .padding(12.dp)
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(card.name, fontWeight = FontWeight.Bold)
                            Text(
                                "${card.mainType} • ${card.colors} • ${card.setCode}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = formatEur(card.priceEur) + " / unité",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { onDecrement(card) }) {
                                Icon(Icons.Default.Remove, contentDescription = "Retirer")
                            }
                            Text("${card.quantity}", fontWeight = FontWeight.Bold)
                            IconButton(onClick = { onIncrement(card) }) {
                                Icon(Icons.Default.Add, contentDescription = "Ajouter")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StatsAndCsvTab(cards: List<CardEntity>, onExportCsv: () -> Unit) {
    val totalCount = cards.sumOf { it.quantity }
    val totalValue = cards.sumOf { it.priceEur * it.quantity }

    val byType = cards.groupBy { it.mainType }
        .mapValues { entry -> entry.value.sumOf { it.quantity } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Statistiques de la collection", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Total de cartes : $totalCount", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Valeur estimée : " + formatEur(totalValue),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Répartition par type", fontWeight = FontWeight.Bold)
                if (byType.isEmpty()) {
                    Text("Aucune carte enregistrée.")
                } else {
                    byType.forEach { (type, count) ->
                        Text("• $type : $count")
                    }
                }
            }
        }

        Button(
            onClick = onExportCsv,
            modifier = Modifier.fillMaxWidth(),
            enabled = cards.isNotEmpty()
        ) {
            Icon(Icons.Default.Share, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Exporter / Partager le CSV")
        }
    }
}

private fun formatEur(value: Double): String {
    return String.format(Locale.FRANCE, "%.2f EUR", value)
}

private fun shareCsv(context: Context, cards: List<CardEntity>) {
    val header = "Nom;Quantite;Couleurs;CoutMana;CMC;TypePrincipal;LigneType;Rarete;Extension;Numero;ForceEndurance;PrixEUR\n"
    val body = cards.joinToString("\n") { c ->
        listOf(
            c.name,
            c.quantity,
            c.colors,
            c.manaCost,
            c.cmc,
            c.mainType,
            c.typeLine,
            c.rarity,
            c.setCode,
            c.collectorNumber,
            c.powerToughness,
            String.format(Locale.US, "%.2f", c.priceEur)
        ).joinToString(";") { it.toString().replace(";", ",") }
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_SUBJECT, "Ma Collection MTG (CSV)")
        putExtra(Intent.EXTRA_TEXT, header + body)
    }
    context.startActivity(Intent.createChooser(intent, "Exporter la collection CSV"))
}
