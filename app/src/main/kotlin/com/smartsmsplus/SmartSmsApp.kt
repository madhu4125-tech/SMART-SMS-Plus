package com.smartsmsplus

import android.app.Application
import android.content.Context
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
import kotlinx.coroutines.SupervisorJob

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

    private val smsSync: TelephonySmsSync = TelephonySmsSync(
        context = appContext,
        threadDao = database.threadDao(),
        messageDao = database.messageDao(),
        ruleDao = database.ruleDao(),
        contactResolver = contactResolver,
        ruleEngine = ruleEngine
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

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifier.ensureChannels()
        AutoCleanupWorker.schedule(this)
    }
}
