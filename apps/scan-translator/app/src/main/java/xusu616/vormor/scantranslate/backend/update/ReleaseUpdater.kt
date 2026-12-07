package xusu616.vormor.scantranslate.backend.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.CancellationException
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.RequestCancelledException
import xusu616.vormor.scantranslate.config.UpdatePreferences
import xusu616.vormor.scantranslate.config.UpdateSourceMode

/** Called on the activity worker. Each parallel source owns its own cancellable transport. */
class ReleaseUpdater(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val clients = mutableSetOf<UpdateHttpClient>()
    private val sourceLock = Any()
    @Volatile private var cancelled = false
    private var sourceWorkers: ExecutorService? = null
    private var sourceTasks: List<Future<SourceScan>> = emptyList()

    fun check(settings: UpdatePreferences): UpdateCheckReport {
        val installed = installedIdentity()
        val sources = UpdateSourcePlan.sources(settings)
        val scans = if (settings.sourceMode == UpdateSourceMode.BOTH) checkBoth(sources, settings, installed) else
            checkInOrder(sources, settings, installed)
        checkCancelled()
        return UpdateCheckReport(installed, ReleaseUpdatePolicy.highest(scans.flatMap { it.candidates }), scans.map { it.report })
    }

    private fun checkBoth(sources: List<ReleaseSource>, settings: UpdatePreferences, installed: UpdatePackageIdentity): List<SourceScan> {
        val pool = Executors.newFixedThreadPool(2)
        try {
            val tasks = synchronized(sourceLock) {
                checkCancelled()
                sourceWorkers = pool
                sources.map { source -> pool.submit<SourceScan> { readSource(source, settings, installed) } }
                    .also { sourceTasks = it }
            }
            return tasks.map { future ->
                try { future.get() } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw RequestCancelledException()
                } catch (_: CancellationException) {
                    throw RequestCancelledException()
                } catch (failure: ExecutionException) {
                    val cause = failure.cause
                    if (cause is RequestCancelledException) throw cause
                    if (cause is RuntimeException) throw cause
                    if (cause is Error) throw cause
                    throw IllegalStateException("Source worker failed outside its declared I/O boundary", cause)
                }
            }
        } finally {
            synchronized(sourceLock) {
                if (sourceWorkers === pool) { sourceWorkers = null; sourceTasks = emptyList() }
            }
            pool.shutdownNow()
        }
    }

    private fun checkInOrder(sources: List<ReleaseSource>, settings: UpdatePreferences,
                             installed: UpdatePackageIdentity): List<SourceScan> {
        val scans = mutableListOf<SourceScan>()
        for (source in sources) {
            val scan = readSource(source, settings, installed)
            scans.add(scan)
            if (scan.candidates.isNotEmpty()) break
        }
        return scans
    }

    private fun readSource(source: ReleaseSource, settings: UpdatePreferences, installed: UpdatePackageIdentity): SourceScan {
        val client = createClient()
        val messages = mutableListOf<String>()
        val candidates = mutableListOf<UpdateCandidate>()
        val seen = mutableSetOf<String>()
        var relevantCount = 0
        try {
            if (source == ReleaseSource.MANIFEST) return readDirectSource(client, settings, installed)
            val repository = if (source == ReleaseSource.ATOMGIT) AtomGitRepository.parse(settings.atomGitRepository) else null
            var page = 1
            while (true) {
                checkCancelled()
                val address = if (repository != null) repository.releases(page, PAGE_SIZE) else apiPage(source, page)
                val body = client.read(address, MAX_LIST_BYTES)
                val parsed = if (repository != null) UpdateReleaseJson.atomGitReleases(body, repository) else
                    UpdateReleaseJson.releases(source, body)
                for (release in parsed.releases) {
                    if (!seen.add(release.tag)) throw BackendException("Release 分页重复，无法确定最新版本")
                    if (release.prerelease && !settings.allowPrerelease) continue
                    relevantCount++
                    try {
                        val manifestAssets = release.assets.filter { it.name == ReleaseUpdateManifest.FILE_NAME }
                        if (manifestAssets.size != 1) throw BackendException("须有且只有一个 update-manifest.json 附件")
                        val manifestAddress = UpdateReleaseJson.checkedAssetUrl(source, manifestAssets.single().url)
                        val manifest = UpdateReleaseJson.manifest(client.read(URL(manifestAddress), MAX_MANIFEST_BYTES))
                        ReleaseUpdatePolicy.validateManifest(manifest, release.tag, installed, source)
                        val apkAssets = release.assets.filter { it.name == manifest.apkName }
                        if (apkAssets.size != 1) throw BackendException("清单 APK 附件缺失或重复")
                        val apkAddress = UpdateReleaseJson.checkedAssetUrl(source, apkAssets.single().url)
                        candidates.add(UpdateCandidate(source, release.tag, manifest, apkAddress, release.page))
                    } catch (failure: RequestCancelledException) {
                        throw failure
                    } catch (failure: BackendException) {
                        messages.add("${release.tag}：${failure.message}")
                    }
                }
                if (parsed.totalCount < PAGE_SIZE) break
                if (page == MAX_PAGES) throw BackendException("Release 超过 1000 条，检查未完成；不会用截断列表判断最新版本")
                page++
            }
            if (relevantCount == 0) messages.add(if (source == ReleaseSource.ATOMGIT)
                "没有符合预发布设置的译笔版本标签（支持 scan-translator-v…、v… 或纯版本号）"
                else "没有符合预发布设置的 scan-translator-v… 标签")
            if (candidates.isNotEmpty()) messages.add("已验证 ${candidates.size} 个译笔发布清单")
            return SourceScan(candidates, UpdateSourceReport(source, messages, candidates.size))
        } catch (failure: RequestCancelledException) {
            throw failure
        } catch (failure: BackendException) {
            messages.add("检查未完成：${failure.message}")
            // A partial list cannot establish the highest version for this source.
            return SourceScan(emptyList(), UpdateSourceReport(source, messages, 0))
        } finally {
            removeClient(client)
        }
    }

    private fun readDirectSource(client: UpdateHttpClient, settings: UpdatePreferences,
                                 installed: UpdatePackageIdentity): SourceScan {
        val address = DirectUpdateManifest.httpsAddress(settings.manifestUrl, "固定清单地址")
        val direct = UpdateReleaseJson.directManifest(client.read(URL(address), MAX_MANIFEST_BYTES))
        val tag = ReleaseUpdatePolicy.TAG_PREFIX + direct.manifest.versionName
        ReleaseUpdatePolicy.validateManifest(direct.manifest, tag, installed)
        if (direct.prerelease && !settings.allowPrerelease) {
            return SourceScan(emptyList(), UpdateSourceReport(ReleaseSource.MANIFEST, listOf("固定清单为预发布；当前未允许预发布"), 0))
        }
        val candidate = UpdateCandidate(ReleaseSource.MANIFEST, tag, direct.manifest, direct.apkUrl, direct.releaseUrl ?: address)
        return SourceScan(listOf(candidate), UpdateSourceReport(ReleaseSource.MANIFEST, listOf("已验证固定清单；下载后继续核对 APK 签名与文件哈希"), 1))
    }

    fun download(candidate: UpdateCandidate, progress: (Long, Long) -> Unit): VerifiedUpdate {
        val installed = installedIdentity()
        ReleaseUpdatePolicy.validateManifest(candidate.manifest, candidate.tag, installed, candidate.source)
        if (candidate.manifest.versionCode < installed.versionCode) throw BackendException("服务器版本较旧，禁止降级")
        val client = createClient()
        var storage: UpdateDownloadStorage? = null
        var handedOff = false
        try {
            val ownedStorage = UpdateDownloadStorage(appContext.cacheDir)
            storage = ownedStorage
            client.download(URL(UpdateReleaseJson.checkedAssetUrl(candidate.source, candidate.apkUrl)), candidate.manifest, ownedStorage.partial, progress)
            checkCancelled()
            ReleaseUpdatePolicy.validateApk(candidate.manifest, archiveIdentity(ownedStorage.partial), installedIdentity())
            ownedStorage.finish()
            checkCancelled()
            val verified = VerifiedUpdate(ownedStorage.apk, candidate, ownedStorage)
            handedOff = true
            return verified
        } finally {
            removeClient(client)
            if (!handedOff) storage?.close()
        }
    }

    /** Recheck immediately before sharing the file with the system installer. */
    fun verifyForInstall(update: VerifiedUpdate) {
        checkCancelled()
        val manifest = update.candidate.manifest
        val sha = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        try {
            FileInputStream(update.file).use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    checkCancelled()
                    val count = input.read(buffer)
                    if (count < 0) break
                    bytes += count
                    if (bytes > manifest.bytes) throw BackendException("安装前 APK 大小已变化")
                    sha.update(buffer, 0, count)
                }
            }
        } catch (failure: IOException) {
            checkCancelled()
            if (failure is BackendException) throw failure
            throw BackendException("安装前无法读取更新 APK，请重新下载")
        }
        ReleaseUpdatePolicy.validateFile(manifest, bytes, UpdateHttpClient.shaHex(sha.digest()))
        val installed = installedIdentity()
        ReleaseUpdatePolicy.validateApk(manifest, archiveIdentity(update.file), installed)
        update.recordInstallerHandoff(installed.lastUpdateTime)
    }

    /** Local-only recovery. Never deletes a handoff merely because its Activity is gone. */
    fun reclaimCompletedDownloads(): UpdateCacheRecovery {
        val info = installedPackageInfo()
        val installed = identity(info)
        val messages = mutableListOf<String>()
        var actualArtifact: Pair<Long, String>? = null
        for (directory in UpdateDownloadStorage.ownedHandoffDirectories(appContext.cacheDir)) {
            checkCancelled()
            try {
                val record = UpdateDownloadStorage.readHandoff(directory)
                val manifest = record.manifest
                if (installed.lastUpdateTime <= record.previousLastUpdateTime ||
                    installed.packageName != manifest.packageName || installed.versionCode != manifest.versionCode ||
                    installed.versionName != manifest.versionName || installed.signingCertificateSha256 != manifest.signingCertificateSha256) {
                    messages.add("保留未确证完成的安装缓存：${directory.name}")
                    continue
                }
                if (actualArtifact == null) {
                    val sourcePath = info.applicationInfo?.sourceDir ?: throw BackendException("无法核对已安装 APK，保留交接缓存")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var bytes = 0L
                    FileInputStream(sourcePath).use { input ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            checkCancelled()
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytes += count
                            if (bytes > ReleaseUpdateManifest.MAX_APK_BYTES) throw BackendException("已安装 APK 超过更新预算，保留交接缓存")
                            digest.update(buffer, 0, count)
                        }
                    }
                    actualArtifact = bytes to UpdateHttpClient.shaHex(digest.digest())
                }
                val artifact = checkNotNull(actualArtifact)
                if (record.confirmsInstalled(installed, artifact.first, artifact.second) && installedIdentity() == installed) {
                    val deleted = UpdateDownloadStorage.deleteConfirmedHandoff(directory)
                    messages.add(if (deleted) "已回收确认安装完成的更新缓存：${directory.name}" else "已确认安装完成，但缓存删除失败：${directory.name}")
                } else {
                    messages.add("实际安装 APK 与交接记录不一致，保留缓存：${directory.name}")
                }
            } catch (failure: RequestCancelledException) {
                throw failure
            } catch (failure: IOException) {
                checkCancelled()
                messages.add("无法确证安装缓存，已保留：${directory.name}（${if (failure is BackendException) failure.message else "文件读取失败"}）")
            }
        }
        return UpdateCacheRecovery(installed, messages)
    }

    private fun installedIdentity(): UpdatePackageIdentity = identity(installedPackageInfo())

    private fun installedPackageInfo(): PackageInfo {
        checkCancelled()
        val info = try { appContext.packageManager.getPackageInfo(appContext.packageName, PackageManager.GET_SIGNING_CERTIFICATES) }
        catch (_: PackageManager.NameNotFoundException) { throw BackendException("无法读取当前安装的译笔版本") }
        return info
    }

    @Suppress("DEPRECATION")
    private fun archiveIdentity(file: File): UpdatePackageIdentity {
        checkCancelled()
        // Android 10 PackageManager.collectCertificates(skipVerify=false) is guarded by
        // GET_SIGNATURES; include both flags to verify bytes and expose modern SigningInfo.
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val info = appContext.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw BackendException("下载文件不是可解析且已签名的 APK")
        val application = info.applicationInfo ?: throw BackendException("下载 APK 缺少应用信息")
        if (application.minSdkVersion > Build.VERSION.SDK_INT) {
            throw BackendException("更新 APK 要求更高 Android 版本，当前设备无法安装")
        }
        return identity(info)
    }

    private fun identity(info: PackageInfo): UpdatePackageIdentity {
        val signers = info.signingInfo?.apkContentsSigners
            ?: throw BackendException("无法读取 APK 当前签名证书")
        if (signers.isEmpty()) throw BackendException("APK 未包含签名证书")
        val hashes = signers.map { UpdateHttpClient.shaHex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
        return UpdatePackageIdentity(info.packageName, info.longVersionCode,
            info.versionName ?: throw BackendException("APK 未包含 versionName"), hashes, info.lastUpdateTime)
    }

    private fun createClient(): UpdateHttpClient = synchronized(clients) {
        checkCancelled()
        UpdateHttpClient().also { clients.add(it) }
    }

    private fun removeClient(client: UpdateHttpClient) {
        client.close()
        synchronized(clients) { clients.remove(client) }
    }

    private fun checkCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted) throw RequestCancelledException()
    }

    override fun close() {
        cancelled = true
        synchronized(clients) { clients.forEach { it.close() } }
        synchronized(sourceLock) {
            sourceTasks.forEach { it.cancel(true) }
            sourceWorkers?.shutdownNow()
        }
    }

    private data class SourceScan(val candidates: List<UpdateCandidate>, val report: UpdateSourceReport)

    companion object {
        private const val PAGE_SIZE = 100
        private const val MAX_PAGES = 10
        private const val MAX_LIST_BYTES = 2 * 1024 * 1024
        private const val MAX_MANIFEST_BYTES = 16 * 1024
        private fun apiPage(source: ReleaseSource, page: Int): URL = URL(when (source) {
            ReleaseSource.GITHUB -> "https://api.github.com/repos/xusu616/VORMOR-X5pro_Android10/releases?per_page=$PAGE_SIZE&page=$page"
            ReleaseSource.GITLAB -> "https://gitlab.com/api/v4/projects/xusu616%2FVORMOR-X5pro/releases?per_page=$PAGE_SIZE&page=$page&order_by=released_at&sort=desc"
            ReleaseSource.ATOMGIT, ReleaseSource.MANIFEST -> error("Configured sources provide their own metadata address")
        })
    }
}
