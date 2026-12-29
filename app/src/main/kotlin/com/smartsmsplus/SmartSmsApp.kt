package com.smartsmsplus

import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import com.smartsmsplus.data.backup.BackupManager
import com.smartsmsplus.data.db.SmartSmsDatabase
import com.smartsmsplus.data.prefs.PrefsRepository
import com.smartsmsplus.data.repository.ReminderRepository
import com.smartsmsplus.data.repository.SmsRepository
import com.smartsmsplus.data.telephony.ContactResolver
import com.smartsmsplus.data.telephony.SimManager
import com.smartsmsplus.data.telephony.TelephonySmsSync
import com.smartsmsplus.data.updater.GitHubUpdater
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.reminder.ReminderParser
import com.smartsmsplus.notification.SmsNotifier
import com.smartsmsplus.reminder.ReminderScheduler
import com.smartsmsplus.sms.SmsSender
import com.smartsmsplus.work.AutoCleanupWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database: SmartSmsDatabase = SmartSmsDatabase.create(appContext)
    val prefsRepository: PrefsRepository = PrefsRepository(appContext)
    val contactResolver: ContactResolver = ContactResolver(appContext)
    val simManager: SimManager = SimManager(appContext)
    val ruleEngine: RuleEngine = RuleEngine()
    val reminderParser: ReminderParser = ReminderParser()
    val reminderScheduler: ReminderScheduler = ReminderScheduler(appContext)
    val notifier: SmsNotifier = SmsNotifier(appContext)
    val backupManager: BackupManager = BackupManager(
        appContext,
        database.ruleDao(),
        database.reminderDao(),
        prefsRepository
    )
    val updater: GitHubUpdater = GitHubUpdater(appContext)

    val reminderRepository: ReminderRepository = ReminderRepository(
        reminderDao = database.reminderDao(),
        messageDao = database.messageDao(),
        parser = reminderParser,
        scheduler = reminderScheduler
    )

    val smsSync: TelephonySmsSync = TelephonySmsSync(
        context = appContext,
        threadDao = database.threadDao(),
        messageDao = database.messageDao(),
        ruleDao = database.ruleDao(),
        contactResolver = contactResolver,
        ruleEngine = ruleEngine
    )

    val smsBackupManager: com.smartsmsplus.data.backup.SmsBackupManager =
        com.smartsmsplus.data.backup.SmsBackupManager(
            context = appContext,
            threadDao = database.threadDao(),
            messageDao = database.messageDao(),
            smsSync = smsSync,
            ruleDao = database.ruleDao(),
            ruleEngine = ruleEngine,
            contactResolver = contactResolver,
            applicationScope = applicationScope,
            notifier = notifier
        )

    private val smsSender: SmsSender = SmsSender(
        context = appContext,
        threadDao = database.threadDao(),
        messageDao = database.messageDao(),
        contactResolver = contactResolver,
        simManager = simManager
    )

    val smsRepository: SmsRepository = SmsRepository(
        context = appContext,
        threadDao = database.threadDao(),
        messageDao = database.messageDao(),
        ruleDao = database.ruleDao(),
        smsSync = smsSync,
        simManager = simManager,
        smsSender = smsSender
    )
}

class SmartSmsApp : Application() {
    lateinit var container: AppContainer
        private set

    private var reconcileJob: Job? = null
    private var smsObserver: ContentObserver? = null

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifier.ensureChannels()
        if (container.smsBackupManager.jobState.value !is com.smartsmsplus.data.backup.SmsBackupJobState.Running) {
            container.notifier.clearBackupNotification()
        }
        container.applicationScope.launch {
            com.smartsmsplus.data.backup.SmsBackupManager.cleanupLeftoverTempFiles(cacheDir)
        }
        AutoCleanupWorker.schedule(this)
        registerSmsObserver()
    }

    private fun registerSmsObserver() {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reconcileJob?.cancel()
                reconcileJob = container.applicationScope.launch {
                    delay(1_500L)
                    if (!container.smsSync.hasReadSmsPermission()) return@launch
                    container.smsSync.syncInbox(forceFull = false)
                    container.smsSync.reconcileWithProvider()
                }
            }
        }
        runCatching {
            contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
            smsObserver = observer
        }
    }
}
