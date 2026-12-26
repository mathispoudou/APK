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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.Executors

private enum class SortField(val label: String) {
    ADDED_AT("Date d'ajout"),
    NAME("Alphabétique"),
    CMC("Coût (CMC)"),
    PRICE("Prix EUR")
}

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
    val decks by dao.getAllDecks().collectAsState(initial = emptyList())
    val deckCards by dao.getAllDeckCards().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var detailCard by remember { mutableStateOf<CardEntity?>(null) }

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
                    decks = decks,
                    onAddCard = { card, targetDeckId ->
                        scope.launch {
                            val existing = dao.getCardById(card.id)
                            if (existing != null) {
                                dao.update(
                                    existing.copy(
                                        quantity = existing.quantity + 1,
                                        imageUrl = card.imageUrl.ifBlank { existing.imageUrl },
                                        priceEur = if (card.priceEur > 0.0) card.priceEur else existing.priceEur
                                    )
                                )
                            } else {
                                dao.insertOrReplace(card.copy(addedAt = System.currentTimeMillis()))
                            }

                            if (targetDeckId != null) {
                                val existingDeckCard = dao.getDeckCard(targetDeckId, card.id)
                                if (existingDeckCard != null) {
                                    dao.updateDeckCard(existingDeckCard.copy(quantity = existingDeckCard.quantity + 1))
                                } else {
                                    dao.insertDeckCard(
                                        DeckCardEntity(
                                            deckId = targetDeckId,
                                            cardId = card.id,
                                            quantity = 1,
                                            addedOrder = System.currentTimeMillis()
                                        )
                                    )
                                }
                            }
                            Toast.makeText(context, "+1 ${card.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                1 -> CollectionRootTab(
                    cards = cards,
                    decks = decks,
                    deckCards = deckCards,
                    onCreateDeck = { name ->
                        scope.launch { dao.insertDeck(DeckEntity(name = name)) }
                    },
                    onRenameDeck = { deckId, newName ->
                        scope.launch { dao.renameDeck(deckId, newName) }
                    },
                    onDeleteDeck = { deckId ->
                        scope.launch {
                            dao.deleteAllCardsInDeck(deckId)
                            dao.deleteDeck(deckId)
                        }
                    },
                    onAddCardToDeck = { deckId, card ->
                        scope.launch {
                            val existingDeckCard = dao.getDeckCard(deckId, card.id)
                            if (existingDeckCard != null) {
                                dao.updateDeckCard(existingDeckCard.copy(quantity = existingDeckCard.quantity + 1))
                            } else {
                                dao.insertDeckCard(
                                    DeckCardEntity(
                                        deckId = deckId,
                                        cardId = card.id,
                                        quantity = 1,
                                        addedOrder = System.currentTimeMillis()
                                    )
                                )
                            }
                        }
                    },
                    onIncrementMain = { card ->
                        scope.launch { dao.update(card.copy(quantity = card.quantity + 1)) }
                    },
                    onDecrementMain = { card ->
                        scope.launch {
                            if (card.quantity > 1) dao.update(card.copy(quantity = card.quantity - 1))
                            else dao.delete(card)
                        }
                    },
                    onIncrementDeckCard = { entry ->
                        scope.launch { dao.updateDeckCard(entry.copy(quantity = entry.quantity + 1)) }
                    },
                    onDecrementDeckCard = { entry ->
                        scope.launch {
                            if (entry.quantity > 1) dao.updateDeckCard(entry.copy(quantity = entry.quantity - 1))
                            else dao.deleteDeckCard(entry.deckId, entry.cardId)
                        }
                    },
                    onOpenDetail = { detailCard = it }
                )
                2 -> StatsAndCsvTab(
                    cards = cards,
                    decks = decks,
                    deckCards = deckCards,
                    onExportCsv = { label, exportedCards -> shareCsv(context, label, exportedCards) }
                )
            }
        }
    }

    detailCard?.let { card ->
        CardDetailDialog(card = card, onDismiss = { detailCard = null })
    }
}

@Composable
private fun CardArtwork(
    imageUrl: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    val context = LocalContext.current
    if (imageUrl.isNotBlank()) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(imageUrl)
                .addHeader("User-Agent", "MTGScannerNative/2.2")
                .crossfade(true)
                .build(),
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier
        )
    } else {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Image, contentDescription = null)
            }
        }
    }
}

@Composable
fun ScannerTab(
    decks: List<DeckEntity>,
    onAddCard: (CardEntity, Long?) -> Unit
) {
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
    var rotationSupported by remember { mutableStateOf(true) }
    var selectedTargetDeckId by remember { mutableStateOf<Long?>(null) }
    var deckMenuExpanded by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<CardEntity>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    val analyzer = remember(autoScanEnabled, isLookupRunning, autoAddEnabled, selectedTargetDeckId) {
        CardTextAnalyzer(
            isEnabled = { autoScanEnabled && !isLookupRunning },
            cooldownMs = 5000L,
            minIntervalMs = 1500L,
            rotationCompensationDeg = -90f,
            onRotationStatus = { ok -> rotationSupported = ok }
        ) { rawTitle, _ ->
            scope.launch {
                isLookupRunning = true
                isLoading = true
                lastDetectedTitle = rawTitle
                searchQuery = rawTitle
                val results = ScryfallClient.searchCards(rawTitle)
                searchResults = results
                if (autoAddEnabled && results.isNotEmpty()) {
                    onAddCard(results.first(), selectedTargetDeckId)
                }
                isLoading = false
                isLookupRunning = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clipToBounds()
                .background(Color.Black)
        ) {
            val boxWidth = maxWidth
            val boxHeight = maxHeight

            if (hasCameraPermission) {
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                        }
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
                    modifier = Modifier
                        .offset(
                            x = boxWidth * ScanBandConfig.LEFT_RATIO,
                            y = boxHeight * ScanBandConfig.TOP_RATIO
                        )
                        .size(
                            width = boxWidth * ScanBandConfig.WIDTH_RATIO,
                            height = boxHeight * ScanBandConfig.HEIGHT_RATIO
                        )
                        .rotate(if (rotationSupported) 0f else 90f),
                    color = Color(0x2290CAF9),
                    border = BorderStroke(
                        2.dp,
                        if (rotationSupported) Color(0xFF90CAF9) else Color(0xFFFFB74D)
                    ),
                    shape = RoundedCornerShape(6.dp)
                ) {}
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                        Text("Autoriser la caméra")
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(12.dp)
        ) {
            if (!rotationSupported) {
                Text(
                    text = "Rotation logicielle indisponible : guide pivoté, penche la carte selon le bandeau.",
                    color = Color(0xFFFFB74D),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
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
                Box {
                    val selectedDeckName = decks.firstOrNull { it.id == selectedTargetDeckId }?.name ?: "Ma collection"
                    OutlinedButton(onClick = { deckMenuExpanded = true }) {
                        Text("Cible : $selectedDeckName", maxLines = 1)
                    }
                    DropdownMenu(expanded = deckMenuExpanded, onDismissRequest = { deckMenuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Ma collection") },
                            onClick = {
                                selectedTargetDeckId = null
                                deckMenuExpanded = false
                            }
                        )
                        decks.forEach { deck ->
                            DropdownMenuItem(
                                text = { Text(deck.name) },
                                onClick = {
                                    selectedTargetDeckId = deck.id
                                    deckMenuExpanded = false
                                }
                            )
                        }
                    }
                }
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
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(searchResults) { card ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(10.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CardArtwork(
                                imageUrl = card.imageUrl,
                                contentDescription = card.name,
                                modifier = Modifier
                                    .size(width = 56.dp, height = 78.dp)
                                    .clip(RoundedCornerShape(6.dp))
                            )
                            Spacer(modifier = Modifier.width(10.dp))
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
                            FilledTonalIconButton(onClick = { onAddCard(card, selectedTargetDeckId) }) {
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
fun CollectionRootTab(
    cards: List<CardEntity>,
    decks: List<DeckEntity>,
    deckCards: List<DeckCardEntity>,
    onCreateDeck: (String) -> Unit,
    onRenameDeck: (Long, String) -> Unit,
    onDeleteDeck: (Long) -> Unit,
    onAddCardToDeck: (Long, CardEntity) -> Unit,
    onIncrementMain: (CardEntity) -> Unit,
    onDecrementMain: (CardEntity) -> Unit,
    onIncrementDeckCard: (DeckCardEntity) -> Unit,
    onDecrementDeckCard: (DeckCardEntity) -> Unit,
    onOpenDetail: (CardEntity) -> Unit
) {
    var openDeckId by remember { mutableStateOf<Long?>(null) }
    var openMainCollection by remember { mutableStateOf(false) }

    var folderSearch by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DeckEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<DeckEntity?>(null) }

    val cardById = remember(cards) { cards.associateBy { it.id } }

    if (openMainCollection) {
        CardsListScreen(
            title = "Ma collection",
            entries = cards.map { CardListEntry(card = it, quantity = it.quantity, addedAt = it.addedAt, deckEntry = null) },
            allowAddFromCollection = null,
            onBack = { openMainCollection = false },
            onIncrement = { onIncrementMain(it.card) },
            onDecrement = { onDecrementMain(it.card) },
            onOpenDetail = onOpenDetail
        )
        return
    }

    val currentDeck = decks.firstOrNull { it.id == openDeckId }
    if (currentDeck != null) {
        val entries = deckCards
            .filter { it.deckId == currentDeck.id }
            .mapNotNull { dc ->
                cardById[dc.cardId]?.let { c ->
                    CardListEntry(card = c, quantity = dc.quantity, addedAt = dc.addedOrder, deckEntry = dc)
                }
            }
        CardsListScreen(
            title = currentDeck.name,
            entries = entries,
            allowAddFromCollection = { card -> onAddCardToDeck(currentDeck.id, card) },
            allCollectionCards = cards,
            onBack = { openDeckId = null },
            onIncrement = { entry -> entry.deckEntry?.let { onIncrementDeckCard(it) } },
            onDecrement = { entry -> entry.deckEntry?.let { onDecrementDeckCard(it) } },
            onOpenDetail = onOpenDetail
        )
        return
    }

    val filteredDecks = decks
        .filter { folderSearch.isBlank() || it.name.contains(folderSearch, ignoreCase = true) }
        .sortedBy { it.createdAt }

    Box(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Column(modifier = Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = folderSearch,
                onValueChange = { folderSearch = it },
                label = { Text("Rechercher un sous-dossier...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    val coverUrl = cards.minByOrNull { it.addedAt }?.imageUrl.orEmpty()
                    FolderCard(
                        title = "Ma collection",
                        subtitle = "${cards.sumOf { it.quantity }} cartes • ${formatEur(cards.sumOf { it.priceEur * it.quantity })}",
                        coverUrl = coverUrl,
                        canManage = false,
                        onClick = { openMainCollection = true },
                        onRename = {},
                        onDelete = {}
                    )
                }

                items(filteredDecks, key = { it.id }) { deck ->
                    val entriesForDeck = deckCards
                        .filter { it.deckId == deck.id }
                        .sortedBy { it.addedOrder }
                    val coverUrl = entriesForDeck.firstOrNull()?.let { cardById[it.cardId]?.imageUrl }.orEmpty()
                    val count = entriesForDeck.sumOf { it.quantity }
                    val value = entriesForDeck.sumOf { (cardById[it.cardId]?.priceEur ?: 0.0) * it.quantity }

                    FolderCard(
                        title = deck.name,
                        subtitle = "$count cartes • ${formatEur(value)}",
                        coverUrl = coverUrl,
                        canManage = true,
                        onClick = { openDeckId = deck.id },
                        onRename = { renameTarget = deck },
                        onDelete = { deleteTarget = deck }
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = { showCreateDialog = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "Nouveau sous-dossier")
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Nouveau sous-dossier") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nom du deck / dossier") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreateDeck(name.trim())
                            showCreateDialog = false
                        }
                    }
                ) { Text("Créer") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Annuler") }
            }
        )
    }

    renameTarget?.let { deck ->
        var newName by remember(deck.id) { mutableStateOf(deck.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Renommer le sous-dossier") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newName.isNotBlank()) {
                            onRenameDeck(deck.id, newName.trim())
                            renameTarget = null
                        }
                    }
                ) { Text("Valider") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Annuler") }
            }
        )
    }

    deleteTarget?.let { deck ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Supprimer « ${deck.name} » ?") },
            text = { Text("Confirme la suppression de ce sous-dossier. Les cartes restent dans Ma collection.") },
            confirmButton = {
                Button(onClick = {
                    onDeleteDeck(deck.id)
                    deleteTarget = null
                }) { Text("Supprimer") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Annuler") }
            }
        )
    }
}

@Composable
private fun FolderCard(
    title: String,
    subtitle: String,
    coverUrl: String,
    canManage: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(10.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CardArtwork(
                imageUrl = coverUrl,
                contentDescription = title,
                modifier = Modifier
                    .size(width = 56.dp, height = 78.dp)
                    .clip(RoundedCornerShape(6.dp))
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            if (canManage) {
                IconButton(onClick = onRename) {
                    Icon(Icons.Default.Edit, contentDescription = "Renommer")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Supprimer")
                }
            }
        }
    }
}

private data class CardListEntry(
    val card: CardEntity,
    val quantity: Int,
    val addedAt: Long,
    val deckEntry: DeckCardEntity?
)

@Composable
private fun CardsListScreen(
    title: String,
    entries: List<CardListEntry>,
    allowAddFromCollection: ((CardEntity) -> Unit)?,
    allCollectionCards: List<CardEntity> = emptyList(),
    onBack: () -> Unit,
    onIncrement: (CardListEntry) -> Unit,
    onDecrement: (CardListEntry) -> Unit,
    onOpenDetail: (CardEntity) -> Unit
) {
    var nameFilter by remember { mutableStateOf("") }
    var colorFilter by remember { mutableStateOf("Toutes") }
    var typeFilter by remember { mutableStateOf("Tous") }
    var maxPriceFilter by remember { mutableStateOf("") }
    var maxCmcFilter by remember { mutableStateOf("") }
    var sortField by remember { mutableStateOf(SortField.ADDED_AT) }
    var ascending by remember { mutableStateOf(false) }
    var showPickerDialog by remember { mutableStateOf(false) }

    val colorOptions = listOf("Toutes", "W", "U", "B", "R", "G", "C")
    val typeOptions = listOf(
        "Tous", "Créature", "Éphémère", "Rituel",
        "Enchantement", "Artefact", "Planeswalker", "Terrain"
    )

    val filtered = entries
        .filter { e ->
            val c = e.card
            val matchName = nameFilter.isBlank() || c.name.contains(nameFilter, ignoreCase = true)
            val matchColor = colorFilter == "Toutes" || c.colors.contains(colorFilter)
            val matchType = typeFilter == "Tous" || c.mainType == typeFilter
            val matchPrice = maxPriceFilter.toDoubleOrNull()?.let { c.priceEur <= it } ?: true
            val matchCmc = maxCmcFilter.toDoubleOrNull()?.let { c.cmc <= it } ?: true
            matchName && matchColor && matchType && matchPrice && matchCmc
        }
        .let { list ->
            val sorted = when (sortField) {
                SortField.ADDED_AT -> list.sortedBy { it.addedAt }
                SortField.NAME -> list.sortedBy { it.card.name.lowercase() }
                SortField.CMC -> list.sortedBy { it.card.cmc }
                SortField.PRICE -> list.sortedBy { it.card.priceEur }
            }
            if (ascending) sorted else sorted.reversed()
        }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Retour")
            }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (allowAddFromCollection != null) {
                Button(onClick = { showPickerDialog = true }) {
                    Text("+ Carte")
                }
            }
        }

        OutlinedTextField(
            value = nameFilter,
            onValueChange = { nameFilter = it },
            label = { Text("Rechercher une carte...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = maxCmcFilter,
                onValueChange = { maxCmcFilter = it },
                label = { Text("CMC max") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = maxPriceFilter,
                onValueChange = { maxPriceFilter = it },
                label = { Text("Prix max €") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            colorOptions.forEach { col ->
                FilterChip(selected = colorFilter == col, onClick = { colorFilter = col }, label = { Text(col) })
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            typeOptions.forEach { t ->
                FilterChip(selected = typeFilter == t, onClick = { typeFilter = t }, label = { Text(t) })
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SortField.entries.forEach { field ->
                FilterChip(
                    selected = sortField == field,
                    onClick = { sortField = field },
                    label = { Text(field.label) }
                )
            }
            IconButton(onClick = { ascending = !ascending }) {
                Icon(
                    imageVector = if (ascending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                    contentDescription = "Ordre"
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { "${it.card.id}_${it.addedAt}" }) { entry ->
                val card = entry.card
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenDetail(card) }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CardArtwork(
                            imageUrl = card.imageUrl,
                            contentDescription = card.name,
                            modifier = Modifier
                                .size(width = 52.dp, height = 74.dp)
                                .clip(RoundedCornerShape(6.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(card.name, fontWeight = FontWeight.Bold)
                            Text(
                                "${card.mainType} • CMC ${card.cmc} • ${card.setCode}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = formatEur(card.priceEur) + " / unité",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { onDecrement(entry) }) {
                                Icon(Icons.Default.Remove, contentDescription = "Retirer")
                            }
                            Text("${entry.quantity}", fontWeight = FontWeight.Bold)
                            IconButton(onClick = { onIncrement(entry) }) {
                                Icon(Icons.Default.Add, contentDescription = "Ajouter")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPickerDialog && allowAddFromCollection != null) {
        AlertDialog(
            onDismissRequest = { showPickerDialog = false },
            title = { Text("Ajouter depuis Ma collection") },
            text = {
                LazyColumn(modifier = Modifier.height(320.dp)) {
                    items(allCollectionCards, key = { it.id }) { card ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    allowAddFromCollection(card)
                                    showPickerDialog = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(card.name, modifier = Modifier.weight(1f))
                            Text(card.setCode, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPickerDialog = false }) { Text("Fermer") }
            }
        )
    }
}

@Composable
private fun CardDetailDialog(card: CardEntity, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(card.name) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CardArtwork(
                    imageUrl = card.imageUrl,
                    contentDescription = card.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                )
                Text("Type : ${card.typeLine}")
                Text("Coût : ${card.manaCost.ifBlank { "-" }} (CMC ${card.cmc})")
                Text("Couleurs : ${card.colors} • Rareté : ${card.rarity}")
                if (card.powerToughness.isNotBlank()) Text("Stats : ${card.powerToughness}")
                Text("Extension : ${card.setCode} #${card.collectorNumber}")
                Text("Prix estimé : ${formatEur(card.priceEur)}", color = MaterialTheme.colorScheme.primary)
                Text("Résumé FR : ${summarizeAbilitiesFr(card)}", fontWeight = FontWeight.SemiBold)
                if (card.oracleText.isNotBlank()) {
                    Text(card.oracleText, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Fermer") }
        }
    )
}

private fun summarizeAbilitiesFr(card: CardEntity): String {
    val text = "${card.typeLine} ${card.oracleText}".lowercase()
    val tags = mutableListOf<String>()
    val rulesMap = listOf(
        "flying" to "Vol",
        "vol" to "Vol",
        "vigilance" to "Vigilance",
        "haste" to "Célérité",
        "célérité" to "Célérité",
        "deathtouch" to "Contact mortel",
        "contact mortel" to "Contact mortel",
        "hexproof" to "Défense talismanique",
        "defender" to "Défenseur",
        "first strike" to "Initiative",
        "double strike" to "Double initiative",
        "lifelink" to "Lien de vie",
        "trample" to "Piétinement",
        "reach" to "Portée",
        "indestructible" to "Indestructible",
        "intimidate" to "Intimidation",
        "flash" to "Flash"
    )
    rulesMap.forEach { (needle, label) ->
        if (text.contains(needle) && label !in tags) tags.add(label)
    }
    return if (tags.isEmpty()) {
        "Carte de type ${card.mainType} sans mot-clé de base détecté."
    } else {
        "Capacités clés : ${tags.joinToString(", ")}."
    }
}

@Composable
fun StatsAndCsvTab(
    cards: List<CardEntity>,
    decks: List<DeckEntity>,
    deckCards: List<DeckCardEntity>,
    onExportCsv: (String, List<CardEntity>) -> Unit
) {
    val totalCount = cards.sumOf { it.quantity }
    val totalValue = cards.sumOf { it.priceEur * it.quantity }
    val cardById = remember(cards) { cards.associateBy { it.id } }

    var selectedExportDeckId by remember { mutableStateOf<Long?>(null) }
    var exportMenuExpanded by remember { mutableStateOf(false) }

    val exportLabel = decks.firstOrNull { it.id == selectedExportDeckId }?.name ?: "Ma collection"
    val exportCards = if (selectedExportDeckId == null) {
        cards
    } else {
        deckCards.filter { it.deckId == selectedExportDeckId }.mapNotNull { dc ->
            cardById[dc.cardId]?.copy(quantity = dc.quantity)
        }
    }

    val byType = cards.groupBy { it.mainType }
        .mapValues { entry -> entry.value.sumOf { it.quantity } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Statistiques globales", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(6.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Total de cartes : $totalCount", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Valeur estimée : " + formatEur(totalValue),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    byType.forEach { (type, count) ->
                        Text("• $type : $count")
                    }
                }
            }
        }

        item {
            Text("Statistiques par sous-dossier", style = MaterialTheme.typography.titleLarge)
        }

        items(decks, key = { it.id }) { deck ->
            val entries = deckCards.filter { it.deckId == deck.id }
            val count = entries.sumOf { it.quantity }
            val value = entries.sumOf { (cardById[it.cardId]?.priceEur ?: 0.0) * it.quantity }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(deck.name, fontWeight = FontWeight.Bold)
                    Text("$count cartes • ${formatEur(value)}")
                }
            }
        }

        item {
            Text("Export CSV", style = MaterialTheme.typography.titleLarge)
            Spacer(modifier = Modifier.height(6.dp))
            Box {
                OutlinedButton(
                    onClick = { exportMenuExpanded = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Dossier à exporter : $exportLabel")
                }
                DropdownMenu(
                    expanded = exportMenuExpanded,
                    onDismissRequest = { exportMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Ma collection") },
                        onClick = {
                            selectedExportDeckId = null
                            exportMenuExpanded = false
                        }
                    )
                    decks.forEach { deck ->
                        DropdownMenuItem(
                            text = { Text(deck.name) },
                            onClick = {
                                selectedExportDeckId = deck.id
                                exportMenuExpanded = false
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { onExportCsv(exportLabel, exportCards) },
                modifier = Modifier.fillMaxWidth(),
                enabled = exportCards.isNotEmpty()
            ) {
                Icon(Icons.Default.Share, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Exporter / Partager le CSV ($exportLabel)")
            }
        }
    }
}

private fun formatEur(value: Double): String {
    return if (value <= 0.0) "Prix indisponible" else String.format(Locale.FRANCE, "%.2f EUR", value)
}

private fun shareCsv(context: Context, label: String, cards: List<CardEntity>) {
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
        putExtra(Intent.EXTRA_SUBJECT, "Collection MTG - $label (CSV)")
        putExtra(Intent.EXTRA_TEXT, header + body)
    }
    context.startActivity(Intent.createChooser(intent, "Exporter $label (CSV)"))
}
