package com.smartsmsplus

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.smartsmsplus.data.prefs.UserPrefs
import com.smartsmsplus.domain.cleanup.RetentionConfig
import com.smartsmsplus.notification.SmsNotifier
import com.smartsmsplus.sms.DefaultSmsHelper
import com.smartsmsplus.ui.conversation.ConversationScreen
import com.smartsmsplus.ui.conversation.ConversationViewModel
import com.smartsmsplus.ui.conversation.NewMessageScreen
import com.smartsmsplus.ui.inbox.InboxScreen
import com.smartsmsplus.ui.inbox.InboxViewModel
import com.smartsmsplus.ui.rules.RulesScreen
import com.smartsmsplus.ui.search.SearchScreen
import com.smartsmsplus.ui.settings.SettingsScreen
import com.smartsmsplus.ui.starred.StarredScreen
import com.smartsmsplus.ui.theme.SmartSmsTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val pendingNotificationThreadId = mutableLongStateOf(-1L)
    private val pendingNotificationFocusSmsId = mutableLongStateOf(-1L)
    private val pendingOpenReminders = mutableStateOf(false)
    private var lastContactsPermission: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as SmartSmsApp
        val container = app.container
        val smsLaunchRecipient = extractRecipientFromIntent(intent)
        val smsLaunchBody = intent?.getStringExtra("sms_body")
            ?: if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
                intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            } else {
                ""
            }
        captureNotificationThreadId(intent)

        setContent {
            val prefs by container.prefsRepository.prefsFlow.collectAsStateWithLifecycle(
                initialValue = UserPrefs()
            )
            val navController = rememberNavController()
            val scope = rememberCoroutineScope()

            var isDefaultSms by remember { mutableStateOf(DefaultSmsHelper.isDefaultSmsApp(this)) }
            var hasNotifications by remember { mutableStateOf(DefaultSmsHelper.hasNotificationPermission(this)) }

            val inboxViewModel: InboxViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        InboxViewModel(
                            container.smsRepository,
                            container.reminderRepository,
                            container.prefsRepository
                        )
                    }
                }
            )
            val inboxState by inboxViewModel.uiState.collectAsStateWithLifecycle()

            val runtimePermissionsLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) {
                isDefaultSms = DefaultSmsHelper.isDefaultSmsApp(this)
                hasNotifications = DefaultSmsHelper.hasNotificationPermission(this)
                refreshContactsCacheIfPermissionGranted()
                inboxViewModel.refreshSimsAndSync()
            }

            val defaultSmsLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) {
                isDefaultSms = DefaultSmsHelper.isDefaultSmsApp(this)
                runtimePermissionsLauncher.launch(requiredRuntimePermissions())
            }

            val notificationLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                hasNotifications = granted || DefaultSmsHelper.hasNotificationPermission(this)
            }

            val notificationThreadId by pendingNotificationThreadId
            val notificationFocusSmsId by pendingNotificationFocusSmsId
            val openRemindersFromNotification by pendingOpenReminders
            LaunchedEffect(notificationThreadId, notificationFocusSmsId) {
                if (notificationThreadId > 0L) {
                    val target = notificationThreadId
                    val focus = notificationFocusSmsId
                    pendingNotificationThreadId.longValue = -1L
                    pendingNotificationFocusSmsId.longValue = -1L
                    navController.navigate("conversation/$target?focusSmsId=$focus") {
                        launchSingleTop = true
                    }
                }
            }
            LaunchedEffect(openRemindersFromNotification) {
                if (openRemindersFromNotification) {
                    pendingOpenReminders.value = false
                    inboxViewModel.openRemindersTab()
                    navController.popBackStack("inbox", inclusive = false)
                }
            }

            LaunchedEffect(Unit) {
                val currentPrefs = container.prefsRepository.prefsFlow.first()
                val canReadSms = androidx.core.content.ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.READ_SMS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (canReadSms && currentPrefs.categorizerVersion < com.smartsmsplus.data.prefs.PrefsRepository.CURRENT_CATEGORIZER_VERSION) {
                    val completed = container.smsRepository.syncInbox(forceFull = true)
                    if (completed) {
                        container.prefsRepository.setCategorizerVersion(
                            com.smartsmsplus.data.prefs.PrefsRepository.CURRENT_CATEGORIZER_VERSION
                        )
                    }
                } else {
                    inboxViewModel.refreshSimsAndSync()
                }
                if (canReadSms && currentPrefs.remindersScanVersion < com.smartsmsplus.data.prefs.PrefsRepository.CURRENT_REMINDERS_SCAN_VERSION) {
                    container.reminderRepository.scanExistingMessages()
                    container.prefsRepository.setRemindersScanVersion(
                        com.smartsmsplus.data.prefs.PrefsRepository.CURRENT_REMINDERS_SCAN_VERSION
                    )
                }
                if (!smsLaunchRecipient.isNullOrBlank() || smsLaunchBody.isNotBlank()) {
                    navController.navigate("new_message")
                }
            }

            SmartSmsTheme(
                themeMode = prefs.themeMode,
                useDynamicColor = prefs.useDynamicColor
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.smartsmsplus.ui.components.LocalContactResolver provides container.contactResolver
                ) {
                NavHost(navController = navController, startDestination = "inbox") {
                    composable("inbox") {
                        InboxScreen(
                            state = inboxState,
                            toastFlow = inboxViewModel.toastMessage,
                            isDefaultSms = isDefaultSms,
                            hasNotifications = hasNotifications,
                            onRequestDefaultSms = {
                                val intent = DefaultSmsHelper.createRequestDefaultSmsIntent(this@MainActivity)
                                if (intent != null) {
                                    defaultSmsLauncher.launch(intent)
                                } else {
                                    runtimePermissionsLauncher.launch(requiredRuntimePermissions())
                                }
                            },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    hasNotifications = true
                                }
                            },
                            onOpenBatterySettings = {
                                startActivity(DefaultSmsHelper.createAppDetailsSettingsIntent(this@MainActivity))
                            },
                            onSelectFilter = inboxViewModel::selectFilter,
                            onOpenRemindersTab = inboxViewModel::openRemindersTab,
                            onToggleUnreadOnly = inboxViewModel::toggleUnreadOnly,
                            onOpenThread = { threadId ->
                                navController.navigate("conversation/$threadId?focusSmsId=-1")
                            },
                            onOpenMessage = { threadId, smsId ->
                                navController.navigate("conversation/$threadId?focusSmsId=$smsId")
                            },
                            onToggleSelectThread = inboxViewModel::toggleSelectThread,
                            onClearSelection = inboxViewModel::clearSelection,
                            onToggleThreadRead = inboxViewModel::toggleThreadRead,
                            onMarkSelectedRead = inboxViewModel::markSelectedRead,
                            onMarkCurrentTabRead = inboxViewModel::markCurrentTabRead,
                            onMoveSelected = inboxViewModel::moveSelectedThreads,
                            onStageDelete = inboxViewModel::stageDelete,
                            onUndoDelete = inboxViewModel::undoDelete,
                            onCommitPendingDelete = inboxViewModel::commitPendingDelete,
                            onFlushPendingDeletes = inboxViewModel::flushAllPendingDeletes,
                            onDeleteSelectedNow = inboxViewModel::deleteSelectedNow,
                            onCleanupCategoryNow = inboxViewModel::cleanupCurrentCategoryNow,
                            onCleanupReadOtpsNow = inboxViewModel::cleanupReadOtpsNow,
                            onSaveReminder = inboxViewModel::saveReminder,
                            onToggleReminderDone = inboxViewModel::toggleReminderDone,
                            onDeleteReminder = inboxViewModel::deleteReminder,
                            onRescanReminders = inboxViewModel::rescanReminders,
                            onNewMessage = {
                                navController.navigate("new_message")
                            },
                            onOpenStarred = {
                                navController.navigate("starred")
                            },
                            onOpenRules = {
                                navController.navigate("rules")
                            },
                            onOpenSettings = {
                                navController.navigate("settings")
                            },
                            onSearchTap = {
                                navController.navigate("search")
                            }
                        )
                    }

                    composable("search") {
                        SearchScreen(
                            onBack = { navController.popBackStack() },
                            onSearch = { query, filter ->
                                container.smsRepository.searchMessages(query, filter)
                            },
                            onOpenMessage = { threadId, smsId ->
                                navController.navigate("conversation/$threadId?focusSmsId=$smsId")
                            }
                        )
                    }

                    composable("starred") {
                        val starred by container.smsRepository.observeStarredMessages()
                            .collectAsStateWithLifecycle(initialValue = emptyList())
                        StarredScreen(
                            messages = starred,
                            onBack = { navController.popBackStack() },
                            onOpenMessage = { threadId, smsId ->
                                navController.navigate("conversation/$threadId?focusSmsId=$smsId")
                            },
                            onUnstar = { msg ->
                                scope.launch {
                                    container.smsRepository.setMessageStarred(msg.smsId, false)
                                }
                            }
                        )
                    }

                    composable("rules") {
                        val senderRules by container.smsRepository.observeSenderRules()
                            .collectAsStateWithLifecycle(initialValue = emptyList())
                        val blockedKeywords by container.smsRepository.observeBlockedKeywords()
                            .collectAsStateWithLifecycle(initialValue = emptyList())
                        RulesScreen(
                            senderRules = senderRules,
                            blockedKeywords = blockedKeywords,
                            onBack = { navController.popBackStack() },
                            onAddSenderRule = { sender, category ->
                                scope.launch { container.smsRepository.saveSenderRule(sender, category) }
                            },
                            onDeleteSenderRule = { sender ->
                                scope.launch { container.smsRepository.deleteSenderRule(sender) }
                            },
                            onAddBlockedKeyword = { keyword, isRegex ->
                                scope.launch { container.smsRepository.addBlockedKeyword(keyword, isRegex) }
                            },
                            onDeleteBlockedKeyword = { id ->
                                scope.launch { container.smsRepository.deleteBlockedKeyword(id) }
                            },
                            onReapplyRules = {
                                inboxViewModel.refreshSimsAndSync(forceFull = true)
                            }
                        )
                    }

                    composable(
                        route = "conversation/{threadId}?focusSmsId={focusSmsId}",
                        arguments = listOf(
                            navArgument("threadId") { type = NavType.LongType },
                            navArgument("focusSmsId") {
                                type = NavType.LongType
                                defaultValue = -1L
                            }
                        )
                    ) { backStackEntry ->
                        val threadId = backStackEntry.arguments?.getLong("threadId") ?: return@composable
                        val focusSmsId = backStackEntry.arguments?.getLong("focusSmsId") ?: -1L
                        val vm: ConversationViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer {
                                    ConversationViewModel(
                                        threadId = threadId,
                                        repository = container.smsRepository,
                                        reminderRepository = container.reminderRepository,
                                        prefsRepository = container.prefsRepository
                                    )
                                }
                            }
                        )
                        val state by vm.uiState.collectAsStateWithLifecycle()
                        ConversationScreen(
                            state = state,
                            toastFlow = vm.toastMessage,
                            focusSmsId = focusSmsId,
                            onBack = { navController.popBackStack() },
                            onTogglePin = vm::togglePinned,
                            onToggleMute = vm::toggleMuteSender,
                            onToggleStar = vm::toggleStar,
                            onToggleSelectMessage = vm::toggleSelectMessage,
                            onSelectAllMessages = vm::selectAllMessages,
                            onClearSelection = vm::clearSelection,
                            onStarSelected = vm::starSelectedMessages,
                            onDeleteMessage = vm::deleteMessage,
                            onDeleteSelected = vm::deleteSelectedMessages,
                            onRetryMessage = vm::retryMessage,
                            onMoveSenderTo = vm::moveSenderTo,
                            onBuildReminderDraft = vm::buildReminderDraft,
                            onSaveReminder = vm::saveReminder,
                            onCycleSim = vm::cycleSim,
                            onSend = vm::sendMessage
                        )
                    }

                    composable("new_message") {
                        var isSending by remember { mutableStateOf(false) }
                        NewMessageScreen(
                            activeSims = container.smsRepository.getActiveSims(),
                            defaultSubId = container.smsRepository.getDefaultSmsSubId(),
                            initialRecipient = smsLaunchRecipient.orEmpty(),
                            initialBody = smsLaunchBody,
                            isSending = isSending,
                            onSearchContacts = { query -> container.contactResolver.searchContacts(query) },
                            onBack = { navController.popBackStack() },
                            onSend = { recipient, body, selectedSubId ->
                                if (isSending) return@NewMessageScreen
                                isSending = true
                                scope.launch {
                                    val result = container.smsRepository.sendSms(
                                        recipient = recipient,
                                        body = body,
                                        subId = selectedSubId
                                    )
                                    result.onSuccess { threadId ->
                                        navController.navigate("conversation/$threadId?focusSmsId=-1") {
                                            popUpTo("inbox")
                                        }
                                    }.onFailure {
                                        isSending = false
                                    }
                                }
                            }
                        )
                    }

                    composable("settings") {
                        val smsBackupJobState by container.smsBackupManager.jobState.collectAsStateWithLifecycle()
                        SettingsScreen(
                            prefs = prefs,
                            updater = container.updater,
                            onBack = { navController.popBackStack() },
                            onThemeModeChange = { mode ->
                                scope.launch { container.prefsRepository.setThemeMode(mode) }
                            },
                            onDynamicColorChange = { enabled ->
                                scope.launch { container.prefsRepository.setUseDynamicColor(enabled) }
                            },
                            onOtpAutoCopyChange = { enabled ->
                                scope.launch { container.prefsRepository.setOtpAutoCopy(enabled) }
                            },
                            onOtpRetentionChange = { hours ->
                                scope.launch { container.prefsRepository.setOtpRetentionHours(hours) }
                            },
                            onPromoRetentionChange = { days ->
                                scope.launch { container.prefsRepository.setPromoRetentionDays(days) }
                            },
                            onSpamRetentionChange = { days ->
                                scope.launch { container.prefsRepository.setSpamRetentionDays(days) }
                            },
                            onPreviewCleanup = { config ->
                                container.smsRepository.previewAutoCleanup(config)
                            },
                            onRunCleanupNow = {
                                container.smsRepository.runAutoCleanup(
                                    RetentionConfig(
                                        otpRetentionHours = prefs.otpRetentionHours,
                                        promoRetentionDays = prefs.promoRetentionDays,
                                        spamRetentionDays = prefs.spamRetentionDays
                                    )
                                )
                            },
                            onExportBackup = { uri -> container.backupManager.exportToUri(uri) },
                            onImportBackup = { uri -> container.backupManager.importFromUri(uri) },
                            smsBackupJobState = smsBackupJobState,
                            onStartSmsExport = { uri, password ->
                                container.smsBackupManager.startExport(uri, password)
                            },
                            onPreviewSmsBackup = { uri, password ->
                                container.smsBackupManager.previewFromUri(uri, password)
                            },
                            onStartSmsRestore = { uri, password ->
                                container.smsBackupManager.startRestore(uri, password)
                            },
                            onClearSmsBackupResult = {
                                container.smsBackupManager.clearJobResult()
                            }
                        )
                    }
                }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshContactsCacheIfPermissionGranted()
    }

    private fun refreshContactsCacheIfPermissionGranted() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_CONTACTS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (lastContactsPermission == false && granted) {
            (application as SmartSmsApp).container.contactResolver.clearCache()
        }
        lastContactsPermission = granted
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureNotificationThreadId(intent)
    }

    private fun captureNotificationThreadId(intent: Intent?) {
        if (intent?.action == SmsNotifier.ACTION_OPEN_CONVERSATION) {
            if (intent.getBooleanExtra(SmsNotifier.EXTRA_OPEN_REMINDERS, false)) {
                pendingOpenReminders.value = true
                return
            }
            val id = intent.getLongExtra(SmsNotifier.EXTRA_THREAD_ID, -1L)
            val focusSmsId = intent.getLongExtra(SmsNotifier.EXTRA_FOCUS_SMS_ID, -1L)
            if (id > 0L) {
                pendingNotificationFocusSmsId.longValue = focusSmsId
                pendingNotificationThreadId.longValue = id
            }
        }
    }

    private fun requiredRuntimePermissions(): Array<String> = buildList {
        add(Manifest.permission.READ_SMS)
        add(Manifest.permission.RECEIVE_SMS)
        add(Manifest.permission.SEND_SMS)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    private fun extractRecipientFromIntent(intent: Intent?): String? {
        val data = intent?.data ?: return null
        val scheme = data.scheme?.lowercase()
        if (scheme !in setOf("sms", "smsto", "mms", "mmsto")) return null
        return data.schemeSpecificPart?.substringBefore("?")?.trim()?.takeIf { it.isNotEmpty() }
    }
}
