package dev.kaos.kaosgfx.drivers

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

class DriverCatalogRepository(private val context: Context) {

    companion object {
        private const val TAG = "KaosGFX-Catalog"
        private const val USER_AGENT = "KaosGFX-DriverCatalog/1.0"

        val DEFAULT_SOURCES = listOf(
            DriverSource("lasania", "PowerVR GE8322 drivers", "lasania32198", "Ka0SGFX-PowerVR")
        )
    }

    private val cacheDir = File(context.cacheDir, "catalog_http_cache").apply { mkdirs() }
    private val client = OkHttpClient.Builder()
        .cache(Cache(cacheDir, 20L * 1024 * 1024))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val storageDir get() = DriverStorage.getDriversDir(context)

    private fun getCatalogCacheFile(): File {
        val sharedDir = DriverStorage.getDriversDir(context)
        return File(sharedDir, "catalog_cache.json")
    }

    private fun loadPersistentCatalogCache(): MutableList<DriverMetadata> {
        val file = getCatalogCacheFile()
        if (file.exists() && file.canRead()) {
            try {
                val text = file.readText()
                val rawList = json.decodeFromString<List<DriverMetadata>>(text)
                // Re-enrich any legacy cached entries that predate GpuSupport metadata
                val siblingGroups = rawList.groupBy { "${it.sourceRepo}_${it.version}" }
                return rawList.map { item ->
                    if (item.gpuSupport.confidence == SupportConfidence.UNVERIFIED) {
                        val siblings = siblingGroups["${item.sourceRepo}_${item.version}"]
                            ?.map { it.fileName }
                            .orEmpty()
                        val parsedSupport = GpuSupportParser.parse(
                            assetName = item.fileName,
                            releaseName = item.name,
                            tagName = item.version,
                            bodyText = item.description,
                            sourceRepo = item.sourceRepo,
                            siblingAssetNames = siblings
                        )
                        val parsedType = GpuSupportParser.inferDriverType(
                            assetName = item.fileName,
                            releaseName = item.name,
                            bodyText = item.description,
                            libraryName = item.libraryName
                        )
                        item.copy(gpuSupport = parsedSupport, driverType = parsedType)
                    } else {
                        item
                    }
                }.toMutableList()
            } catch (e: Exception) {
                Log.w(TAG, "Failed reading catalog cache: ${e.message}")
            }
        }
        return mutableListOf()
    }

    private fun savePersistentCatalogCache(drivers: List<DriverMetadata>) {
        try {
            val file = getCatalogCacheFile()
            val text = json.encodeToString(drivers)
            file.writeText(text)
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving catalog cache: ${e.message}")
        }
    }

    suspend fun fetchAllSources(sources: List<DriverSource> = DEFAULT_SOURCES): List<DriverMetadata> = withContext(Dispatchers.IO) {
        val allDrivers = mutableListOf<DriverMetadata>()
        val cachedCatalog = loadPersistentCatalogCache()
        val builtin = getBuiltinCatalog()

        for (source in sources) {
            if (!source.isEnabled) continue
            try {
                val drivers = fetchReleasesForSource(source)
                if (drivers.isNotEmpty()) {
                    allDrivers.addAll(drivers)
                } else {
                    // Fall back to cached drivers for this source if rate limited or network failure
                    val cachedForSource = cachedCatalog.filter {
                        it.sourceRepo.equals("${source.repoOwner}/${source.repoName}", ignoreCase = true) ||
                        it.id.startsWith(source.id, ignoreCase = true)
                    }
                    if (cachedForSource.isNotEmpty()) {
                        allDrivers.addAll(cachedForSource)
                    } else {
                        val builtinForSource = builtin.filter {
                            it.sourceRepo.equals("${source.repoOwner}/${source.repoName}", ignoreCase = true) ||
                            it.id.startsWith(source.id, ignoreCase = true)
                        }
                        allDrivers.addAll(builtinForSource)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to fetch from ${source.name} (${source.repoOwner}/${source.repoName})", e)
                val fallbackForSource = cachedCatalog.filter {
                    it.sourceRepo.equals("${source.repoOwner}/${source.repoName}", ignoreCase = true) ||
                    it.id.startsWith(source.id, ignoreCase = true)
                }.ifEmpty {
                    builtin.filter {
                        it.sourceRepo.equals("${source.repoOwner}/${source.repoName}", ignoreCase = true) ||
                        it.id.startsWith(source.id, ignoreCase = true)
                    }
                }
                allDrivers.addAll(fallbackForSource)
            }
        }

        // Add built-in fallback/cached entries if list is empty
        if (allDrivers.isEmpty()) {
            allDrivers.addAll(cachedCatalog.ifEmpty { builtin })
        }

        // Deduplicate by ID
        val distinctDrivers = allDrivers.distinctBy { it.id }.toMutableList()

        // ALWAYS include all locally installed/downloaded drivers from storageDir
        val localInstalled = getInstalledDrivers()
        for (local in localInstalled) {
            if (distinctDrivers.none { it.fileName.equals(local.fileName, ignoreCase = true) }) {
                distinctDrivers.add(local)
            }
        }

        // Save updated cache
        savePersistentCatalogCache(distinctDrivers)

        // Mark installed status
        markInstalledDrivers(distinctDrivers)
        distinctDrivers
    }

    suspend fun fetchReleasesForSource(source: DriverSource): List<DriverMetadata> = withContext(Dispatchers.IO) {
        val url = "https://api.github.com/repos/${source.repoOwner}/${source.repoName}/releases"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/vnd.github.v3+json")
            .build()

        val response = client.newCall(request).execute()
        if (!response.isSuccessful) {
            Log.w(TAG, "GitHub API returned ${response.code} for ${source.repoName}")
            return@withContext emptyList()
        }

        val bodyString = response.body?.string() ?: return@withContext emptyList()
        val releasesArray = json.parseToJsonElement(bodyString).jsonArray

        val drivers = mutableListOf<DriverMetadata>()
        for (releaseElement in releasesArray) {
            val releaseObj = releaseElement.jsonObject
            val releaseName = releaseObj["name"]?.jsonPrimitive?.contentOrNull
                ?: releaseObj["tag_name"]?.jsonPrimitive?.content ?: "Release"
            val tagName = releaseObj["tag_name"]?.jsonPrimitive?.content ?: ""
            val bodyText = releaseObj["body"]?.jsonPrimitive?.contentOrNull ?: ""
            val publishedAt = releaseObj["published_at"]?.jsonPrimitive?.contentOrNull ?: ""

            val assetsArray = releaseObj["assets"]?.jsonArray ?: continue
            val siblingAssetNames = assetsArray.mapNotNull { el ->
                el.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.takeIf {
                    it.endsWith(".zip", ignoreCase = true)
                }
            }
            for (assetElement in assetsArray) {
                val assetObj = assetElement.jsonObject
                val fileName = assetObj["name"]?.jsonPrimitive?.content ?: continue
                val downloadUrl = assetObj["browser_download_url"]?.jsonPrimitive?.content ?: continue
                val size = assetObj["size"]?.jsonPrimitive?.longOrNull ?: 0L

                // Only consider .zip archives
                if (!fileName.endsWith(".zip", ignoreCase = true)) continue

                val id = "${source.id}_${tagName}_${fileName.substringBeforeLast(".")}"
                    .replace("[^a-zA-Z0-9._-]".toRegex(), "_")

                val inferredLibName = "libvulkan_ge8322.so"

                val gpuSupport = GpuSupportParser.parse(
                    assetName = fileName,
                    releaseName = releaseName,
                    tagName = tagName,
                    bodyText = bodyText,
                    sourceRepo = "${source.repoOwner}/${source.repoName}",
                    siblingAssetNames = siblingAssetNames
                )
                val driverType = GpuSupportParser.inferDriverType(
                    assetName = fileName,
                    releaseName = releaseName,
                    bodyText = bodyText,
                    libraryName = inferredLibName
                )

                drivers.add(
                    DriverMetadata(
                        id = id,
                        name = "$releaseName - $fileName",
                        version = tagName,
                        author = source.repoOwner,
                        description = bodyText.take(240),
                        downloadUrl = downloadUrl,
                        fileName = fileName,
                        fileSize = size,
                        libraryName = inferredLibName,
                        sourceRepo = "${source.repoOwner}/${source.repoName}",
                        releaseDate = publishedAt,
                        gpuSupport = gpuSupport,
                        driverType = driverType
                    )
                )
            }
        }
        drivers
    }

    fun markInstalledDrivers(drivers: List<DriverMetadata>) {
        val dir = storageDir
        val installedFiles = dir.listFiles { _, name -> name.endsWith(".zip", ignoreCase = true) } ?: emptyArray()
        val installedMap = installedFiles.associateBy { it.name.lowercase() }

        for (driver in drivers) {
            val localZip = installedMap[driver.fileName.lowercase()]
                ?: installedFiles.firstOrNull { file ->
                    file.name.equals(driver.fileName, ignoreCase = true) ||
                    file.name.contains(driver.id, ignoreCase = true) ||
                    (driver.fileName.isNotBlank() && file.name.contains(driver.fileName.substringBeforeLast("."), ignoreCase = true))
                }

            if (localZip != null && localZip.exists()) {
                driver.isInstalled = true
                driver.localPath = localZip.absolutePath
            } else {
                driver.isInstalled = false
                driver.localPath = null
            }
        }
    }

    fun getInstalledDrivers(): List<DriverMetadata> {
        val list = mutableListOf<DriverMetadata>()
        val files = storageDir.listFiles { _, name -> name.endsWith(".zip", ignoreCase = true) } ?: return emptyList()
        for (file in files) {
            val id = file.nameWithoutExtension
            var metaName = file.name
            var metaDesc = ""
            var metaVersion = "local"
            var metaAuthor = "Custom / Installed"
            var metaLib = "libvulkan_ge8322.so"
            try {
                java.util.zip.ZipFile(file).use { zip ->
                    val entry = zip.getEntry("meta.json")
                    if (entry != null) {
                        val metaStr = zip.getInputStream(entry).bufferedReader().readText()
                        val obj = json.parseToJsonElement(metaStr).jsonObject
                        obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { metaName = it }
                        obj["description"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { metaDesc = it }
                        obj["driverVersion"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { metaVersion = it }
                        obj["author"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { metaAuthor = it }
                        obj["libraryName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { metaLib = it }
                    }
                }
            } catch (_: Exception) {
            }
            val support = GpuSupportParser.parse(
                assetName = file.name,
                releaseName = metaName,
                tagName = metaVersion,
                bodyText = metaDesc
            )
            val driverType = GpuSupportParser.inferDriverType(
                assetName = file.name,
                releaseName = metaName,
                bodyText = metaDesc,
                libraryName = metaLib
            )
            list.add(
                DriverMetadata(
                    id = id,
                    name = metaName,
                    version = metaVersion,
                    author = metaAuthor,
                    description = metaDesc,
                    downloadUrl = "",
                    fileName = file.name,
                    fileSize = file.length(),
                    libraryName = metaLib,
                    gpuSupport = support,
                    driverType = driverType,
                    isInstalled = true,
                    localPath = file.absolutePath
                )
            )
        }
        return list
    }

    private fun getBuiltinCatalog(): List<DriverMetadata> {
        return listOf(
            DriverMetadata(
                id = "lasania_ge8322_v5",
                name = "PowerVR Rogue GE8322 (DDK 24.2, patched v5) - PowerVR-GE8322-patched-v5.zip",
                version = "v5",
                author = "lasania32198",
                description = "Stock PowerVR Vulkan HAL, binary-patched: queue-submit and render-pass crash fixes, indirect draws hidden, emulated custom border colors.",
                downloadUrl = "https://raw.githubusercontent.com/lasania32198/Ka0SGFX-PowerVR/main/drivers-pkg/PowerVR-GE8322-patched-v5.zip",
                fileName = "PowerVR-GE8322-patched-v5.zip",
                fileSize = 567418LL,
                libraryName = "libvulkan_ge8322.so",
                sourceRepo = "lasania32198/Ka0SGFX-PowerVR",
                driverType = DriverType.POWERVR
            )
        )
    }
}
