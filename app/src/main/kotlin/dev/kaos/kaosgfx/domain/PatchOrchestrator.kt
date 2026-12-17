package dev.kaos.kaosgfx.domain

import android.content.Context
import android.os.Environment
import android.util.Log
import dev.kaos.kaosgfx.drivers.DriverManager
import dev.kaos.kaosgfx.drivers.DriverMetadata
import dev.kaos.kaosgfx.patcher.ApkPatcherEngine
import dev.kaos.kaosgfx.privileged.AngleDriverType
import dev.kaos.kaosgfx.privileged.PrivilegedClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PatchOrchestrator(
    private val context: Context,
    private val patcherEngine: ApkPatcherEngine,
    private val privilegedClient: PrivilegedClient,
    private val driverManager: DriverManager,
    private val driverDownloader: dev.kaos.kaosgfx.drivers.DriverDownloader
) {

    companion object {
        private const val TAG = "KaosGFX-Orchestrator"
    }

    private fun getWorkDir(): File {
        val downloadKaos = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "KaosGFX")
        if (downloadKaos.exists() || downloadKaos.mkdirs()) {
            return downloadKaos
        }
        val extFiles = context.getExternalFilesDir("patch_work")
        if (extFiles != null && (extFiles.exists() || extFiles.mkdirs())) {
            return extFiles
        }
        val extCache = context.externalCacheDir
        if (extCache != null && (extCache.exists() || extCache.mkdirs())) {
            return File(extCache, "patch_work").apply { mkdirs() }
        }
        return File("/sdcard/Download/KaosGFX").apply { mkdirs() }
    }

    suspend fun patchAndInstallGame(
        game: GameApp,
        driver: DriverMetadata,
        enableAngle: Boolean,
        onProgress: (step: String, progress: Float) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (privilegedClient.isRootModeActive() && !game.isPatched) {
            return@withContext applyDriverRootMode(game, driver, enableAngle, onProgress)
        }

        if (game.isDenylisted) {
            return@withContext Result.failure(
                SecurityException("Cannot patch ${game.appName}: ${game.denylistReason}")
            )
        }

        val baseApk = File(game.baseApkPath)
        if (!baseApk.exists()) {
            return@withContext Result.failure(
                IllegalArgumentException("Base APK not found at ${game.baseApkPath}")
            )
        }

        try {
            val workDir = getWorkDir()

            // Back up pristine stock APK if not already backed up or if currently running unpatched stock.
            // Unchanged APKs are not rewritten (big apps on eMMC), and copies are atomic.
            val stockBackup = File(workDir, "${game.packageName}-stock.apk")
            val stockSplitsDir = File(workDir, "${game.packageName}-stock-splits")
            val splitFiles = game.splitApkPaths.map { File(it) }.filter { it.exists() }
            val baseBytes = baseApk.length()
            val splitBytes = splitFiles.sumOf { it.length() }
            val backupWanted = !stockBackup.exists() || !game.isPatched
            val backupBytes = if (backupWanted) {
                (if (FileCopy.isUpToDate(baseApk, stockBackup)) 0L else baseBytes) +
                    splitFiles.filterNot { FileCopy.isUpToDate(it, File(stockSplitsDir, it.name)) }.sumOf { it.length() }
            } else 0L

            // Fail early with a clear message instead of running out of space minutes into the job.
            val margin = 64L * 1024 * 1024
            val needWork = backupBytes + baseBytes + splitBytes + margin
            val needCache = maxOf(baseBytes, splitFiles.maxOfOrNull { it.length() } ?: 0L) + margin
            val freeWork = FileCopy.freeBytes(workDir)
            val freeCache = FileCopy.freeBytes(context.cacheDir)
            val sameVolume = kotlin.math.abs(freeWork - freeCache) < 1024L * 1024
            val enough = if (sameVolume) freeWork >= needWork + needCache else (freeWork >= needWork && freeCache >= needCache)
            if (!enough) {
                val need = if (sameVolume) needWork + needCache else maxOf(needWork, needCache)
                val have = if (sameVolume) freeWork else minOf(freeWork, freeCache)
                return@withContext Result.failure(
                    IllegalStateException(
                        "Not enough free storage for ${game.appName}: about ${FileCopy.mb(need)} MB needed, " +
                            "${FileCopy.mb(have)} MB free. Free some space and try again."
                    )
                )
            }

            if (backupWanted) {
                try {
                    if (backupBytes > 0) {
                        onProgress("Backing up original APK (${FileCopy.mb(backupBytes)} MB)...", 0.08f)
                    }
                    FileCopy.copyIfChanged(baseApk, stockBackup)
                    Log.i(TAG, "Pristine stock APK ready at ${stockBackup.absolutePath}")
                    if (splitFiles.isNotEmpty()) {
                        stockSplitsDir.mkdirs()
                        splitFiles.forEach { sf ->
                            FileCopy.copyIfChanged(sf, File(stockSplitsDir, sf.name))
                        }
                        Log.i(TAG, "Pristine stock splits ready (${splitFiles.size} splits)")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not back up stock APK: ${e.message}")
                }
            }

            // Always select the pristine stock APK as the source for patching
            val sourceApk = if (stockBackup.exists() && stockBackup.length() > 0) {
                Log.i(TAG, "Using pristine stock backup as source for patching: ${stockBackup.absolutePath}")
                stockBackup
            } else {
                baseApk
            }

            // Step 1: Patch APK
            onProgress("Patching base APK (${FileCopy.mb(baseBytes)} MB: injecting bootstrap DEX and native hooks)...", 0.2f)
            val patchedApk = File(workDir, "${game.packageName}-patched.apk")
            if (patchedApk.exists()) patchedApk.delete()

            patcherEngine.patchBaseApk(sourceApk, patchedApk)
            Log.i(TAG, "Patched APK successfully written to ${patchedApk.absolutePath}")

            // Step 2: Re-sign split APKs with matching KaosGFX credentials so pm install-commit accepts the session
            val splitsToInstall = mutableListOf<File>()
            if (game.splitApkPaths.isNotEmpty()) {
                val signedSplitsDir = File(workDir, "${game.packageName}-signed-splits").apply { mkdirs() }
                val totalSplits = game.splitApkPaths.size
                game.splitApkPaths.forEachIndexed { idx, splitPath ->
                    val origFile = File(splitPath)
                    val pristineSplit = File(stockSplitsDir, origFile.name).takeIf { it.exists() && it.length() > 0 } ?: origFile
                    val outSplit = File(signedSplitsDir, origFile.name)
                    val progressFraction = 0.25f + 0.2f * ((idx + 1f) / totalSplits)
                    onProgress("Re-signing split APK ${idx + 1}/$totalSplits (${origFile.name})...", progressFraction)
                    patcherEngine.reSignSplitApk(pristineSplit, outSplit)
                    splitsToInstall.add(outSplit)
                }
                Log.i(TAG, "Successfully re-signed ${splitsToInstall.size} split APKs with consistent key")
            }

            // Step 3: Install via Shizuku (with automatic data backup & signature mismatch handling)
            onProgress("Installing patched APK via privileged PackageInstaller...", 0.5f)
            val installResult = privilegedClient.installApk(
                game.packageName,
                patchedApk,
                splitsToInstall,
                allowReinstallOnSignatureMismatch = true
            )
            if (installResult.isFailure) {
                return@withContext Result.failure(
                    installResult.exceptionOrNull() ?: RuntimeException("Installation failed")
                )
            }

            // The patched APK and re-signed splits are only needed for the install: free that space now
            // (the pristine backup stays, so un-patching and re-patching still work).
            patchedApk.delete()
            File(workDir, "${game.packageName}-signed-splits").deleteRecursively()

            // Step 4: Ensure driver is downloaded and stage driver bundle
            val driverToStage = ensureDriverDownloaded(driver, onProgress, baseProgress = 0.6f, span = 0.15f)
                .getOrElse { return@withContext Result.failure(it) }

            onProgress("Staging ${driverToStage.name} bundle into external storage...", 0.78f)
            val configJson = driverManager.buildConfigJson(game.packageName, driverToStage, enableAngle, mode = "patch")
            val driverZip = resolveLocalDriverZip(driverToStage)
            val stageResult = privilegedClient.stageDriver(game.packageName, driverZip, configJson)
            if (stageResult.isFailure) {
                Log.w(TAG, "Driver staging warning: ${stageResult.exceptionOrNull()?.message}")
            }

            // Save shared config copy in Downloads/KaosGFX/configs/ for instant reading by KaosGFX
            try {
                val configsDir = File(dev.kaos.kaosgfx.drivers.DriverStorage.getDriversDir(context), "configs").apply { mkdirs() }
                File(configsDir, "${game.packageName}.json").writeText(configJson)
            } catch (e: Exception) {
                Log.w(TAG, "Failed writing local config copy: ${e.message}")
            }

            // Step 5: Configure ANGLE GLES driver selection
            onProgress("Configuring graphics driver routing...", 0.9f)
            val angleType = if (enableAngle) AngleDriverType.ANGLE else AngleDriverType.DEFAULT
            privilegedClient.setAngleDriver(game.packageName, angleType)

            // Step 6: Force stop to apply changes
            onProgress("Finalizing setup and stopping stale process...", 1.0f)
            privilegedClient.forceStop(game.packageName)

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to patch and install ${game.packageName}", e)
            try {
                val wd = getWorkDir()
                File(wd, "${game.packageName}-patched.apk").delete()
                File(wd, "${game.packageName}-signed-splits").deleteRecursively()
            } catch (_: Exception) {
            }
            Result.failure(e)
        }
    }

    /**
     * Zero-Patch Root Mode: Applies custom Vulkan driver per-app via Android's native
     * GraphicsEnvironment updatable driver namespace and carrier package WITHOUT modifying
     * or reinstalling the target APK.
     */
    suspend fun applyDriverRootMode(
        game: GameApp,
        driver: DriverMetadata,
        enableAngle: Boolean,
        onProgress: (step: String, progress: Float) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            onProgress("Preparing ${driver.name} for Root zero-patch injection...", 0.15f)
            val readyDriver = ensureDriverDownloaded(driver, onProgress, baseProgress = 0.2f, span = 0.35f)
                .getOrElse { return@withContext Result.failure(it) }

            val driverZip = resolveLocalDriverZip(readyDriver)
                ?: return@withContext Result.failure(IllegalStateException("Driver archive not found on disk: ${readyDriver.fileName}"))

            onProgress("Resolving system GraphicsEnvironment carrier...", 0.6f)
            val carrier = privilegedClient.rootDriverManager.resolveCarrierPackage()
                .getOrElse { return@withContext Result.failure(it) }

            val configJson = driverManager.buildConfigJson(
                targetPackage = game.packageName,
                driver = readyDriver,
                enableAngle = enableAngle,
                mode = "root",
                carrierPackage = carrier.packageName
            )

            onProgress("Staging Vulkan HAL into ${carrier.packageName} & opting in ${game.appName} (Zero APK Patch)...", 0.8f)
            val applyRes = privilegedClient.rootDriverManager.applyRootDriver(
                packageName = game.packageName,
                driverZip = driverZip,
                libraryNameHint = readyDriver.libraryName,
                configJson = configJson,
                enableAngle = enableAngle
            )
            if (applyRes.isFailure) {
                return@withContext Result.failure(
                    applyRes.exceptionOrNull() ?: RuntimeException("Root driver injection failed")
                )
            }

            onProgress("Root driver active for ${game.appName} (original APK untouched)!", 1.0f)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to apply root driver for ${game.packageName}", e)
            Result.failure(e)
        }
    }

    suspend fun unpatchGame(
        game: GameApp,
        onProgress: ((step: String, progress: Float) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (game.isRootActive && !game.isPatched) {
            return@withContext restoreStockRootMode(game, onProgress)
        }

        try {
            val workDir = getWorkDir()
            val stockBackup = File(workDir, "${game.packageName}-stock.apk")
            val apkToInstall: File

            if (stockBackup.exists()) {
                onProgress?.invoke("Restoring from pristine stock backup...", 0.25f)
                apkToInstall = stockBackup
            } else {
                onProgress?.invoke("Reversing injected bootstrap and restoring manifest...", 0.25f)
                val unpatchedApk = File(workDir, "${game.packageName}-unpatched.apk")
                val currentBaseApk = File(game.baseApkPath)
                if (!currentBaseApk.exists()) {
                    return@withContext Result.failure(IllegalStateException("Current base APK not found at ${game.baseApkPath}"))
                }
                patcherEngine.unpatchBaseApk(currentBaseApk, unpatchedApk)
                apkToInstall = unpatchedApk
            }

            val stockSplitsDir = File(workDir, "${game.packageName}-stock-splits")
            val splitsToRestore = if (stockSplitsDir.exists()) {
                stockSplitsDir.listFiles { _, name -> name.endsWith(".apk") }?.toList() ?: emptyList()
            } else {
                game.splitApkPaths.map { File(it) }.filter { it.exists() }
            }

            onProgress?.invoke("Installing restored stock APK via privileged installer...", 0.55f)
            val installResult = privilegedClient.installApk(
                game.packageName,
                apkToInstall,
                splitsToRestore,
                allowReinstallOnSignatureMismatch = true
            )
            if (installResult.isFailure) {
                return@withContext Result.failure(
                    installResult.exceptionOrNull() ?: RuntimeException("Stock installation failed")
                )
            }

            // Clean up staged driver files, signed splits, and patched artifact
            onProgress?.invoke("Cleaning up custom driver bundles and routing...", 0.85f)
            try {
                val patchedFile = File(workDir, "${game.packageName}-patched.apk")
                if (patchedFile.exists()) patchedFile.delete()
                val signedSplitsDir = File(workDir, "${game.packageName}-signed-splits")
                if (signedSplitsDir.exists()) signedSplitsDir.deleteRecursively()
                val stagedDriverDir = File("/sdcard/Android/data/${game.packageName}/files/kaosgfx")
                if (stagedDriverDir.exists()) stagedDriverDir.deleteRecursively()
                val tmpStagedDir = File("/data/local/tmp/kaosgfx/${game.packageName}")
                if (tmpStagedDir.exists()) tmpStagedDir.deleteRecursively()
                val configsDir = File(dev.kaos.kaosgfx.drivers.DriverStorage.getDriversDir(context), "configs")
                val localConfig = File(configsDir, "${game.packageName}.json")
                if (localConfig.exists()) localConfig.delete()
            } catch (ignored: Exception) {}

            privilegedClient.setAngleDriver(game.packageName, AngleDriverType.DEFAULT)
            privilegedClient.forceStop(game.packageName)
            onProgress?.invoke("Stock configuration restored successfully!", 1.0f)

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to unpatch ${game.packageName}", e)
            Result.failure(e)
        }
    }

    suspend fun restoreStockRootMode(
        game: GameApp,
        onProgress: ((step: String, progress: Float) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        onProgress?.invoke("Removing Root driver opt-in and restoring stock Vulkan HAL...", 0.5f)
        val res = privilegedClient.rootDriverManager.removeRootDriver(game.packageName)
        if (res.isSuccess) {
            onProgress?.invoke("Stock driver restored for ${game.appName}!", 1.0f)
        }
        res
    }

    private suspend fun ensureDriverDownloaded(
        driver: DriverMetadata,
        onProgress: (step: String, progress: Float) -> Unit,
        baseProgress: Float,
        span: Float
    ): Result<DriverMetadata> {
        var driverToStage = driver
        val existing = resolveLocalDriverZip(driverToStage)
        if (existing != null && existing.exists()) {
            driverToStage.isInstalled = true
            driverToStage.localPath = existing.absolutePath
            return Result.success(driverToStage)
        }

        if (driverToStage.downloadUrl.isBlank()) {
            return Result.failure(IllegalStateException("Driver ${driverToStage.name} is not downloaded and has no download URL"))
        }

        var downloadError: Throwable? = null
        onProgress("Downloading ${driver.name} driver package...", baseProgress)
        driverDownloader.downloadDriver(driverToStage).collect { progress ->
            when (progress) {
                is dev.kaos.kaosgfx.drivers.DownloadProgress.Progress -> {
                    val p = baseProgress + span * (progress.percentage / 100f)
                    onProgress("Downloading ${driver.name} (${progress.percentage}%)...", p)
                }
                is dev.kaos.kaosgfx.drivers.DownloadProgress.Completed -> {
                    driverToStage = progress.metadata
                }
                is dev.kaos.kaosgfx.drivers.DownloadProgress.Failed -> {
                    downloadError = progress.error
                }
            }
        }
        downloadError?.let { return Result.failure(it) }
        return Result.success(driverToStage)
    }

    private fun resolveLocalDriverZip(driver: DriverMetadata): File? {
        return driver.localPath?.let { File(it) }?.takeIf { it.exists() }
            ?: File(dev.kaos.kaosgfx.drivers.DriverStorage.getDriversDir(context), driver.fileName).takeIf { it.exists() }
    }
}
