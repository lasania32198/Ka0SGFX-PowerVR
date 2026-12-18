package dev.kaos.kaosgfx

import android.app.Application
import dev.kaos.kaosgfx.drivers.DriverCatalogRepository
import dev.kaos.kaosgfx.drivers.DriverDownloader
import dev.kaos.kaosgfx.drivers.DriverManager
import dev.kaos.kaosgfx.patcher.ApkPatcherEngine
import dev.kaos.kaosgfx.privileged.PrivilegedClient

/** Everything is created on first use, so process start does no work beyond the framework's. */
class KaosGFXApplication : Application() {

    val catalogRepository: DriverCatalogRepository by lazy { DriverCatalogRepository(this) }
    val driverDownloader: DriverDownloader by lazy { DriverDownloader(this) }
    val driverManager: DriverManager by lazy { DriverManager(this) }
    val privilegedClient: PrivilegedClient by lazy { PrivilegedClient(this) }
    val patcherEngine: ApkPatcherEngine by lazy { ApkPatcherEngine() }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: KaosGFXApplication
            private set
    }
}
