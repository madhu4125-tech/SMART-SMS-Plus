package com.smartsmsplus

import android.app.Application
import android.content.Context
import com.smartsmsplus.data.db.SmartSmsDatabase
import com.smartsmsplus.data.prefs.PrefsRepository
import com.smartsmsplus.data.repository.SmsRepository
import com.smartsmsplus.data.telephony.ContactResolver
import com.smartsmsplus.data.telephony.SimManager
import com.smartsmsplus.data.telephony.TelephonySmsSync
import com.smartsmsplus.sms.SmsSender

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: SmartSmsDatabase = SmartSmsDatabase.create(appContext)
    val prefsRepository: PrefsRepository = PrefsRepository(appContext)
    val contactResolver: ContactResolver = ContactResolver(appContext)
    val simManager: SimManager = SimManager(appContext)

    private val smsSync: TelephonySmsSync = TelephonySmsSync(
        context = appContext,
        threadDao = database.threadDao(),
        messageDao = database.messageDao(),
        contactResolver = contactResolver
    )

    private val smsSender: SmsSender = SmsSender(
        context = appContext,
        threadDao = database.threadDao(),
        messageDao = database.messageDao(),
        contactResolver = contactResolver,
        simManager = simManager
    )

    val smsRepository: SmsRepository = SmsRepository(
        threadDao = database.threadDao(),
        messageDao = database.messageDao(),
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
    }
}
