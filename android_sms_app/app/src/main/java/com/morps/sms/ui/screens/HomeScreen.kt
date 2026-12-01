package com.morps.sms.ui.screens

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morps.sms.data.local.prefs.AppSettingsManager
import com.morps.sms.ui.components.CustomizationAndSettingsDialog
import com.morps.sms.ui.components.MorpsMessageCard
import com.morps.sms.ui.theme.MorpsHamGreen
import com.morps.sms.ui.theme.MorpsSpamRed
import com.morps.sms.ui.viewmodel.MessagesViewModel
import com.morps.sms.util.BiometricUtils
import com.morps.sms.util.MessageCategory
import com.morps.sms.util.SimUtils
import com.morps.sms.util.SmartMessageAnalyzer
import com.morps.sms.util.TransactionInfo
import java.text.SimpleDateFormat
import java.util.*

private enum class HomeTopBarMode {
    NORMAL,
    SEARCH,
    SELECTION
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    viewModel: MessagesViewModel,
    onComposeClick: () -> Unit
) {
    val context = LocalContext.current
    val settingsManager = remember { AppSettingsManager.getInstance(context) }
    val listState = rememberLazyListState()

    var isViewingSpam by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showSimulatorDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showDigestDialog by remember { mutableStateOf(false) }

    val searchQuery by viewModel.searchQuery.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()

    val inboxMessages by viewModel.inboxMessages.collectAsState()
    val spamMessages by viewModel.spamMessages.collectAsState()
    val spamCount by viewModel.spamCount.collectAsState()

    val selectedThreads by viewModel.selectedThreads.collectAsState()
    val isSelectionMode by viewModel.isSelectionMode.collectAsState()
    val starredMessages by viewModel.starredMessages.collectAsState()

    val selectedCategory by settingsManager.selectedCategory.collectAsState()

    val simLabelsBySubId = remember {
        SimUtils.getAvailableSims(context)
            .filter { it.subscriptionId >= 0 }
            .associate { it.subscriptionId to "SIM ${it.slotIndex + 1}" }
    }

    val filteredInboxList = remember(inboxMessages, starredMessages, selectedCategory) {
        when (selectedCategory) {
            MessageCategory.ALL -> inboxMessages
            MessageCategory.STARRED -> {
                if (starredMessages.isEmpty()) {
                    emptyList()
                } else {
                    val starredSenders = starredMessages.map { it.sender }.toSet()
                    val matchedInbox = inboxMessages.filter { starredSenders.contains(it.sender) }
                    val matchedSenders = matchedInbox.map { it.sender }.toSet()
                    val otherStarred = starredMessages.filter { !matchedSenders.contains(it.sender) }.distinctBy { it.sender }
                    matchedInbox + otherStarred
                }
            }
            MessageCategory.PERSONAL -> {
                inboxMessages.filter { msg ->
                    SmartMessageAnalyzer.determineCategory(
                        sender = msg.sender,
                        senderName = msg.senderName,
                        body = msg.body,
                        isSpam = msg.isSpam,
                        isStarred = false
                    ) == MessageCategory.PERSONAL
                }
            }
            MessageCategory.TRANSACTIONS -> {
                inboxMessages.filter { msg ->
                    SmartMessageAnalyzer.determineCategory(
                        sender = msg.sender,
                        senderName = msg.senderName,
                        body = msg.body,
                        isSpam = msg.isSpam,
                        isStarred = false
                    ) == MessageCategory.TRANSACTIONS
                }
            }
            MessageCategory.PROMOTIONS -> {
                inboxMessages.filter { msg ->
                    SmartMessageAnalyzer.determineCategory(
                        sender = msg.sender,
                        senderName = msg.senderName,
                        body = msg.body,
                        isSpam = msg.isSpam,
                        isStarred = false
                    ) == MessageCategory.PROMOTIONS
                }
            }
        }
    }

    val currentList = if (isViewingSpam) spamMessages else filteredInboxList
    val topBarMode = when {
        isSelectionMode -> HomeTopBarMode.SELECTION
        isSearching -> HomeTopBarMode.SEARCH
        else -> HomeTopBarMode.NORMAL
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
            ) {
                AnimatedContent(
                    targetState = topBarMode,
                    transitionSpec = {
                        (fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 4 }) togetherWith
                            (fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 4 })
                    },
                    label = "homeTopBarMode"
                ) { mode ->
                    when (mode) {
                        HomeTopBarMode.SELECTION -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { viewModel.clearSelection() }) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Close selection",
                                            tint = MaterialTheme.colorScheme.onBackground
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "${selectedThreads.size} selected",
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { viewModel.selectAll(currentList.map { it.sender }) }) {
                                        Text("Select all", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                    }

                                    if (!isViewingSpam) {
                                        val selectedMessages = currentList.filter { selectedThreads.contains(it.sender) }
                                        val allArePinned = selectedMessages.isNotEmpty() && selectedMessages.all { it.isPinned }

                                        IconButton(onClick = {
                                            selectedMessages.forEach { msg ->
                                                viewModel.togglePin(msg)
                                            }
                                            Toast.makeText(
                                                context,
                                                if (allArePinned) "Conversations unpinned" else "Conversations pinned to top",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            viewModel.clearSelection()
                                        }) {
                                            Icon(
                                                imageVector = Icons.Default.PushPin,
                                                contentDescription = if (allArePinned) "Unpin" else "Pin",
                                                tint = if (allArePinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                                            )
                                        }
                                    }

                                    IconButton(onClick = { viewModel.deleteSelectedThreads() }) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete selected",
                                            tint = MaterialTheme.colorScheme.onBackground
                                        )
                                    }

                                    if (!isViewingSpam) {
                                        IconButton(onClick = {
                                            viewModel.markSelectedAsSpam()
                                            Toast.makeText(context, "Selected marked as Spam & blocked 🛡️", Toast.LENGTH_SHORT).show()
                                        }) {
                                            Icon(Icons.Default.Shield, contentDescription = "Mark as Spam", tint = MorpsSpamRed)
                                        }
                                    } else {
                                        IconButton(onClick = {
                                            viewModel.markSelectedAsNotSpam(currentList)
                                            Toast.makeText(context, "Selected restored to Inbox & unblocked", Toast.LENGTH_SHORT).show()
                                        }) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = "Restore to Inbox", tint = MorpsHamGreen)
                                        }
                                    }
                                }
                            }
                        }

                        HomeTopBarMode.NORMAL -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isViewingSpam) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = { isViewingSpam = false }) {
                                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onBackground)
                                        }
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Spam and blocked",
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "Messages",
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { viewModel.setSearching(true) }) {
                                        Icon(
                                            imageVector = Icons.Default.Search,
                                            contentDescription = "Search",
                                            tint = MaterialTheme.colorScheme.onBackground
                                        )
                                    }

                                    Box {
                                        IconButton(onClick = { showMenu = true }) {
                                            Icon(
                                                imageVector = Icons.Default.MoreVert,
                                                contentDescription = "Options",
                                                tint = MaterialTheme.colorScheme.onBackground
                                            )
                                        }

                                        DropdownMenu(
                                            expanded = showMenu,
                                            onDismissRequest = { showMenu = false },
                                            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                                        ) {
                                            if (!isViewingSpam) {
                                                DropdownMenuItem(
                                                    text = {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                                Icon(Icons.Default.Shield, contentDescription = null, tint = MorpsSpamRed, modifier = Modifier.size(18.dp))
                                                                Spacer(modifier = Modifier.width(10.dp))
                                                                Text("Spam and blocked", color = MaterialTheme.colorScheme.onSurface)
                                                            }
                                                            if (spamCount > 0) {
                                                                Spacer(modifier = Modifier.width(10.dp))
                                                                Surface(shape = CircleShape, color = MorpsSpamRed) {
                                                                    Text(
                                                                        text = spamCount.toString(),
                                                                        color = Color.White,
                                                                        fontSize = 11.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    },
                                                    onClick = {
                                                        showMenu = false
                                                        val settings = AppSettingsManager.getInstance(context)
                                                        val biometricLock = settings.biometricLock.value
                                                        val activity = context as? androidx.fragment.app.FragmentActivity
                                                        if (biometricLock && activity != null) {
                                                            BiometricUtils.showBiometricPrompt(
                                                                activity = activity,
                                                                title = "Unlock Spam & Blocked",
                                                                subtitle = "Verify your fingerprint or face to view spam messages",
                                                                onSuccess = { isViewingSpam = true },
                                                                onError = { msg ->
                                                                    Toast.makeText(context, "Authentication failed: $msg", Toast.LENGTH_SHORT).show()
                                                                }
                                                            )
                                                        } else {
                                                            isViewingSpam = true
                                                        }
                                                    }
                                                )
                                            } else {
                                                DropdownMenuItem(
                                                    text = {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Icon(Icons.Default.Inbox, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                                                            Spacer(modifier = Modifier.width(10.dp))
                                                            Text("Back to Inbox", color = MaterialTheme.colorScheme.onSurface)
                                                        }
                                                    },
                                                    onClick = {
                                                        showMenu = false
                                                        isViewingSpam = false
                                                    }
                                                )
                                            }

                                            DropdownMenuItem(
                                                text = {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(Icons.Default.DoneAll, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                                                        Spacer(modifier = Modifier.width(10.dp))
                                                        Text("Mark all as read", color = MaterialTheme.colorScheme.onSurface)
                                                    }
                                                },
                                                onClick = {
                                                    showMenu = false
                                                    viewModel.markAllAsRead()
                                                    Toast.makeText(context, "All messages marked as read", Toast.LENGTH_SHORT).show()
                                                }
                                            )

                                            DropdownMenuItem(
                                                text = {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(Icons.Default.QueryStats, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                                        Spacer(modifier = Modifier.width(10.dp))
                                                        Text("Financial Digest", color = MaterialTheme.colorScheme.onSurface)
                                                    }
                                                },
                                                onClick = {
                                                    showMenu = false
                                                    showDigestDialog = true
                                                }
                                            )

                                            DropdownMenuItem(
                                                text = {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(Icons.Default.Science, contentDescription = null, tint = Color(0xFFFFB300), modifier = Modifier.size(18.dp))
                                                        Spacer(modifier = Modifier.width(10.dp))
                                                        Text("SMS Simulator", color = MaterialTheme.colorScheme.onSurface)
                                                    }
                                                },
                                                onClick = {
                                                    showMenu = false
                                                    showSimulatorDialog = true
                                                }
                                            )

                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                                            DropdownMenuItem(
                                                text = {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(Icons.Default.Settings, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                                        Spacer(modifier = Modifier.width(10.dp))
                                                        Text("Settings", color = MaterialTheme.colorScheme.onSurface)
                                                    }
                                                },
                                                onClick = {
                                                    showMenu = false
                                                    showSettingsDialog = true
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HomeTopBarMode.SEARCH -> {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { viewModel.setSearchQuery(it) },
                                placeholder = { Text("Search messages, contacts...") },
                                leadingIcon = {
                                    Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                },
                                trailingIcon = {
                                    IconButton(onClick = { viewModel.setSearching(false) }) {
                                        Icon(Icons.Default.Close, contentDescription = "Close Search", tint = MaterialTheme.colorScheme.onSurface)
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                )
                            )
                        }
                    }
                }

                // 4. TINY CATEGORIES ROW
                AnimatedVisibility(
                    visible = !isViewingSpam && !isSelectionMode && !isSearching,
                    enter = fadeIn(animationSpec = tween(200, easing = FastOutSlowInEasing)) +
                            expandVertically(animationSpec = spring(dampingRatio = 0.9f, stiffness = 400f)),
                    exit = fadeOut(animationSpec = tween(150, easing = FastOutLinearInEasing)) +
                            shrinkVertically(animationSpec = tween(150, easing = FastOutLinearInEasing))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MessageCategory.values().forEach { category ->
                            val isSelected = (selectedCategory == category)
                            val targetBgColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                            val categoryBgColor by animateColorAsState(
                                targetValue = targetBgColor,
                                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                                label = "categoryBg_${category.name}"
                            )
                            val targetBorderColor = if (!isSelected) MaterialTheme.colorScheme.outline else Color.Transparent
                            val categoryBorderColor by animateColorAsState(
                                targetValue = targetBorderColor,
                                animationSpec = tween(durationMillis = 200),
                                label = "categoryBorder_${category.name}"
                            )
                            val targetContentColor = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            val categoryContentColor by animateColorAsState(
                                targetValue = targetContentColor,
                                animationSpec = tween(durationMillis = 200),
                                label = "categoryContent_${category.name}"
                            )

                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = categoryBgColor,
                                border = if (!isSelected) BorderStroke(0.8.dp, categoryBorderColor) else null,
                                onClick = { settingsManager.setSelectedCategory(category) },
                                modifier = Modifier.height(32.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val icon = when (category) {
                                        MessageCategory.ALL -> Icons.Default.AllInbox
                                        MessageCategory.PERSONAL -> Icons.Default.Person
                                        MessageCategory.TRANSACTIONS -> Icons.Default.AccountBalanceWallet
                                        MessageCategory.PROMOTIONS -> Icons.Default.LocalOffer
                                        MessageCategory.STARRED -> Icons.Default.Star
                                    }
                                    val iconTint = if (category == MessageCategory.STARRED && !isSelected) Color(0xFFFFB300) else categoryContentColor
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = iconTint,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (category == MessageCategory.STARRED && starredMessages.isNotEmpty()) "Starred (${starredMessages.size})" else category.title,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = categoryContentColor,
                                        letterSpacing = 0.2.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            val isFabVisible by remember {
                derivedStateOf {
                    listState.firstVisibleItemIndex == 0 || !listState.isScrollInProgress
                }
            }
            AnimatedVisibility(
                visible = !isSelectionMode && !isViewingSpam && isFabVisible,
                enter = scaleIn(animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(animationSpec = tween(150)),
                exit = scaleOut(animationSpec = tween(120)) + fadeOut(animationSpec = tween(100))
            ) {
                FloatingActionButton(
                    onClick = onComposeClick,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = CircleShape,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .size(56.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "New Message",
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            AnimatedContent(
                targetState = isViewingSpam to currentList.isEmpty(),
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "inboxSpamContent"
            ) { (viewingSpam, isEmpty) ->
                if (isEmpty) {
                    EmptyStateView(
                        isSpamTab = viewingSpam,
                        isSearchActive = searchQuery.isNotBlank(),
                        selectedCategory = if (!viewingSpam && searchQuery.isBlank()) selectedCategory else null,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                        contentPadding = PaddingValues(bottom = 88.dp)
                    ) {
                        items(currentList, key = { it.id }) { message ->
                            val isSelected = selectedThreads.contains(message.sender)

                            MorpsMessageCard(
                                modifier = Modifier.animateItemPlacement(
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                ),
                                message = message,
                                isSpamTab = viewingSpam,
                                simLabel = simLabelsBySubId[message.subId],
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                searchQuery = searchQuery,
                                onCardClick = {
                                    if (isSelectionMode) {
                                        viewModel.toggleSelectThread(message.sender)
                                    } else {
                                        ConversationActivity.start(
                                            context = context,
                                            sender = message.sender,
                                            senderName = message.senderName,
                                            isSpam = viewingSpam
                                        )
                                    }
                                },
                                onLongClick = {
                                    viewModel.toggleSelectThread(message.sender)
                                },
                                onTogglePin = {
                                    viewModel.togglePin(message)
                                    Toast.makeText(
                                        context,
                                        if (message.isPinned) "Unpinned" else "Pinned to top",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                onMarkAsSpam = {
                                    viewModel.markAsSpam(message)
                                    Toast.makeText(context, "Moved to Spam & blocked 🛡️", Toast.LENGTH_SHORT).show()
                                },
                                onMarkAsNotSpam = {
                                    viewModel.markAsNotSpam(message)
                                    Toast.makeText(context, "Restored to Inbox", Toast.LENGTH_SHORT).show()
                                },
                                onDelete = {
                                    viewModel.deleteThread(message.sender)
                                    Toast.makeText(context, "Conversation deleted", Toast.LENGTH_SHORT).show()
                                },
                                onMarkUnread = {
                                    viewModel.toggleReadStatus(message)
                                    Toast.makeText(
                                        context,
                                        if (message.isRead) "Marked as unread" else "Marked as read",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    // FINANCIAL DIGEST / EXPENSE TRACKER MODAL
    if (showDigestDialog) {
        var transactions by remember { mutableStateOf<List<TransactionInfo>>(emptyList()) }
        LaunchedEffect(Unit) {
            val nonSpam = viewModel.getNonSpamMessages()
            val parsed = nonSpam.mapNotNull { SmartMessageAnalyzer.extractTransaction(it.body, it.timestamp) }
            transactions = parsed.sortedByDescending { it.timestamp }
        }

        AlertDialog(
            onDismissRequest = { showDigestDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Financial Spending Digest")
                }
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Aggregated on-device from non-spam banking & wallet receipts (${transactions.size} detected).",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (transactions.isEmpty()) {
                        Text(
                            "No payment receipts or transaction texts detected yet.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(transactions) { tx ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(
                                                tx.serviceOrMerchant ?: "Payment",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            val normTimestamp = if (tx.timestamp in 1L..99999999999L) tx.timestamp * 1000L else tx.timestamp
                                            val dateStr = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(normTimestamp))
                                            Text(dateStr, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text(
                                            "₱ ${tx.amount}",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDigestDialog = false }) {
                    Text("Done", color = MaterialTheme.colorScheme.primary)
                }
            }
        )
    }

    if (showSimulatorDialog) {
        SmsSimulatorDialog(
            onDismiss = { showSimulatorDialog = false },
            onSimulate = { sender, text ->
                viewModel.simulateIncomingSms(sender, text)
                showSimulatorDialog = false
            }
        )
    }

    if (showSettingsDialog) {
        CustomizationAndSettingsDialog(
            onDismiss = { showSettingsDialog = false }
        )
    }
}

@Composable
private fun EmptyStateView(
    isSpamTab: Boolean,
    isSearchActive: Boolean,
    selectedCategory: MessageCategory? = null,
    modifier: Modifier = Modifier
) {
    val (emptyIcon, emptyText) = when {
        isSearchActive -> Icons.Default.Search to "No messages match your search"
        isSpamTab -> Icons.Default.Shield to "No spam messages filtered"
        selectedCategory == MessageCategory.STARRED -> Icons.Default.StarOutline to "No starred messages"
        selectedCategory == MessageCategory.TRANSACTIONS -> Icons.Default.AccountBalanceWallet to "No transaction messages"
        selectedCategory == MessageCategory.PROMOTIONS -> Icons.Default.LocalOffer to "No promotional messages"
        selectedCategory == MessageCategory.PERSONAL -> Icons.Default.PersonOutline to "No personal messages"
        else -> Icons.Default.ChatBubbleOutline to "No messages"
    }

    val infiniteTransition = rememberInfiniteTransition(label = "emptyStatePulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                imageVector = emptyIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier
                    .size(64.dp)
                    .graphicsLayer(scaleX = pulseScale, scaleY = pulseScale)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = emptyText,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun SmsSimulatorDialog(
    onDismiss: () -> Unit,
    onSimulate: (sender: String, body: String) -> Unit
) {
    var senderInput by remember { mutableStateOf("09171234567") }
    var bodyInput by remember { mutableStateOf("GCASH: Congratulations! You won PHP 50,000 in our lucky draw. Click bit.ly/gcash-claim to claim now.") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Science, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("SMS Spam Simulator")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Simulate an incoming SMS to test the on-device Bayesian classifier and Philippine spam heuristics:",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = senderInput,
                    onValueChange = { senderInput = it },
                    label = { Text("Sender Number / ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = bodyInput,
                    onValueChange = { bodyInput = it },
                    label = { Text("Message Body") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Quick presets:", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SuggestionChip(
                        onClick = {
                            senderInput = "09998887766"
                            bodyInput = "URGENT BDO ALERT: Your account is suspended due to suspicious activity. Verify immediately at http://bdo-security.top"
                        },
                        label = { Text("Bank Phishing", fontSize = 11.sp) }
                    )
                    SuggestionChip(
                        onClick = {
                            senderInput = "09451122334"
                            bodyInput = "VIP SLOT CASINO: Claim your 500 PHP free bonus now! Register at tinyurl.com/jiliclub"
                        },
                        label = { Text("Casino Spam", fontSize = 11.sp) }
                    )
                    SuggestionChip(
                        onClick = {
                            senderInput = "09185551234"
                            bodyInput = "Hey bro, are you available tomorrow for lunch? Let me know!"
                        },
                        label = { Text("Legit Ham", fontSize = 11.sp) }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (senderInput.isNotBlank() && bodyInput.isNotBlank()) {
                        onSimulate(senderInput.trim(), bodyInput.trim())
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Test Ingestion")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
