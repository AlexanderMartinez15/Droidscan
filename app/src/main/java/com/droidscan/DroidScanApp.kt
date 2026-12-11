package com.droidscan

import android.app.Application
import com.droidscan.data.Repository
import com.droidscan.data.SettingsStore
import com.droidscan.data.db.AppDatabase
import com.droidscan.report.ExportManager
import com.droidscan.transport.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Contenedor de dependencias de la aplicación (inyección manual, sin frameworks). */
class DroidScanApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var settings: SettingsStore
    lateinit var repo: Repository
    lateinit var server: AgentServer
    lateinit var usb: UsbLinkMonitor
    lateinit var installer: AgentInstaller
    lateinit var inbox: InboxWatcher
    lateinit var bleKeyboard: BleKeyboard

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        installer = AgentInstaller(this)
        repo = Repository(AppDatabase.build(this), settings, ExportManager(this, installer, settings.logoFile))
        server = AgentServer(this, appScope)
        usb = UsbLinkMonitor(this, appScope)
        inbox = InboxWatcher(this, appScope, { settings.state.value.inboxTreeUri }) { repo.ingest(it, "MTP") }
        bleKeyboard = BleKeyboard(this)
        server.start(); usb.start(); inbox.start()
        appScope.launch { server.diagnostics.collect { repo.ingest(it, "USB-Tethering") } }
        appScope.launch(Dispatchers.IO) { runCatching { repo.backfillEquipment() } }
        appScope.launch(Dispatchers.IO) {
            if (settings.state.value.agentInstalledVersion != AgentInstaller.VERSION && installer.install(force = true))
                settings.update { it.copy(agentInstalledVersion = AgentInstaller.VERSION) }
        }
    }
}
