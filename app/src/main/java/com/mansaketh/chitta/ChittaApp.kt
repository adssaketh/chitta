package com.mansaketh.chitta

import android.app.Application
import android.content.Context
import com.mansaketh.chitta.core.database.DatabaseFiles
import com.mansaketh.chitta.data.AppPrefs
import com.mansaketh.chitta.di.Clock
import com.mansaketh.chitta.reminders.ReminderNotifications
import com.mansaketh.chitta.reminders.ReminderScheduler
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class ChittaApp : Application() {
    @Inject lateinit var prefs: AppPrefs
    @Inject lateinit var clock: Clock
    @Inject lateinit var uiPrefs: com.mansaketh.chitta.data.UiPrefs
    @Inject lateinit var receipts: com.mansaketh.chitta.receipts.ReceiptStore
    @Inject lateinit var ledger: com.mansaketh.chitta.core.database.LedgerRepository
    @Inject lateinit var security: com.mansaketh.chitta.data.SecurityPrefs
    @Inject lateinit var cloudPrefs: com.mansaketh.chitta.cloud.CloudPrefs
    @Inject lateinit var cloudBackup: com.mansaketh.chitta.cloud.CloudBackupService
    @Inject lateinit var householdSync: com.mansaketh.chitta.cloud.HouseholdSync
    @Inject lateinit var householdSharedItems: com.mansaketh.chitta.cloud.HouseholdSharedItems
    @Inject lateinit var householdBalances: com.mansaketh.chitta.cloud.HouseholdBalances
    @Inject lateinit var householdGrants: com.mansaketh.chitta.cloud.HouseholdGrants
    @Inject lateinit var householdSharedBudgets: com.mansaketh.chitta.cloud.HouseholdSharedBudgets
    @Inject lateinit var sharedBudgetEntries: com.mansaketh.chitta.cloud.SharedBudgetEntries
    @Inject lateinit var personalSync: com.mansaketh.chitta.cloud.PersonalSync
    @Inject lateinit var plan: com.mansaketh.chitta.core.database.PlanRepository
    @Inject lateinit var categories: com.mansaketh.chitta.core.database.CategoryRepository

    /** A restore staged by Settings is swapped in here, before anything can open the book (DECISIONS D69). */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // A restored book is now the truth: the next sync makes the cloud, and so the other phones, follow it (DECISIONS D260).
        if (DatabaseFiles.applyPending(base)) {
            base.getSharedPreferences(com.mansaketh.chitta.cloud.SyncPrefs.FILE, Context.MODE_PRIVATE).edit()
                .putBoolean(com.mansaketh.chitta.cloud.SyncPrefs.KEY_BOOK_REPLACED, true).apply()
        }
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        com.mansaketh.chitta.diagnostics.Diagnostics.install(this)
        ReminderNotifications.createChannels(this)
        ReminderScheduler.scheduleNext(this, prefs.reminders, clock.nowMs(), clock.zone())
        com.mansaketh.chitta.reminders.BudgetAlertWatcher.start(this, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default), ledger, plan, categories, prefs, clock, sharedBudgetEntries)
        com.mansaketh.chitta.data.FundPriceScheduler.sync(this, uiPrefs.fundPricesAuto.value)
        com.mansaketh.chitta.widgets.Shortcuts.publish(this)
        // Daily Drive backup (Phase 9a): queued only while signed in with the switch on. Also tried when the app opens, if none was made today.
        com.mansaketh.chitta.cloud.CloudBackupScheduler.sync(this, cloudPrefs.email.value != null && cloudPrefs.autoBackup.value)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { cloudBackup.backupIfDue() }.onFailure { com.mansaketh.chitta.diagnostics.Diagnostics.record("Daily Drive backup", it) }
        }
        // Entry sharing (Phase 9b step 3): follows the household and the sharing choice; does nothing until the person has chosen what to share.
        householdSync.start(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
        householdSharedItems.start(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
        householdBalances.start(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
        // Sharing choices and shared budgets (Phase 13b): read the grants, then send or read the budgets. Nothing happens until the owner turns a Budgets toggle on.
        householdGrants.start(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
        householdSharedBudgets.start(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))
        // Sync between this person's phones (Phase 9c part 2): after edits, when the app comes to the front, and hourly while it is closed.
        // Does nothing until Google is signed in.
        com.mansaketh.chitta.cloud.PersonalSyncScheduler.schedule(this)
        val syncScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        personalSync.start(syncScope)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            private var lastRunMs = 0L
            override fun onActivityStarted(activity: android.app.Activity) {
                if (started++ == 0 && clock.nowMs() - lastRunMs > 30_000L) {
                    lastRunMs = clock.nowMs()
                    syncScope.launch { runCatching { personalSync.run("open") } }
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) { if (started > 0) started-- }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityResumed(activity: android.app.Activity) {}
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
        // The spend widget is redrawn whenever the book changes, or hide-amounts or the lock is switched, while the app is running.
        // Between runs it refreshes every 30 minutes (the shortest period Android allows), so the day's total can lag after midnight.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            kotlinx.coroutines.flow.merge(
                ledger.observeAll().map { }.debounce(1_500),
                security.hideAmounts.map { },
                security.lockEnabled.map { },
            ).collect { com.mansaketh.chitta.widgets.WidgetRefresh.spend(this@ChittaApp) }
        }
        // Receipt photos whose entry is gone for over 30 days are removed (DECISIONS D155). A failure here is not worth showing.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { receipts.cleanOrphans(ledger.observeAllOnce().map { it.id }.toSet(), clock.nowMs()) }.onFailure { com.mansaketh.chitta.diagnostics.Diagnostics.record("Receipt clean-up", it) }
        }
    }
}
