package dev.hush

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * In-app updates from the public GitHub releases: checks the latest release, downloads its APK
 * into the app's cache, hands it to Android's installer and deletes it again. Nothing is left in
 * Downloads. Android refuses an APK signed with another key, and this class checks that too.
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/Ven-triloquist/hush/releases/latest"
    const val RELEASES = "https://github.com/Ven-triloquist/hush/releases/latest"

    data class Release(val version: String, val notes: String, val apkUrl: String, val size: Long)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val percent: Int) : State
        data object Installing : State
        /** text: what went wrong, for the screen (the log has the details). release: the update that is still waiting, to try again. */
        data class Failed(val text: Int, val release: Release? = null) : State
    }

    /** The update that can be installed now, also after a try that failed. */
    fun waiting(): Release? = when (val s = state.value) {
        is State.Available -> s.release
        is State.Failed -> s.release
        else -> null
    }

    /** What the Settings screen and the home banner show. */
    val state = mutableStateOf<State>(State.Idle)

    const val CH_UPDATES = "updates"
    /** Tag of the "new version" notification (Hush's listener plays its sound under sound control). */
    const val TAG_NOTIFY = "update"
    /** Intent extra: open Settings → Updates (from the notification). */
    const val EXTRA_OPEN = "dev.hush.open"

    /** True after a tap on the notification (or "Update now"): the app shows Settings → Updates, then clears it. */
    val openUpdates = mutableStateOf(false)
    /** The pop-up has been answered (or is not wanted) since the app was opened. */
    val promptDone = mutableStateOf(false)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updater", Context.MODE_PRIVATE)

    /** "Later" in the pop-up: no pop-up for this version again (the card on the Rules page stays). */
    fun dismissedVersion(ctx: Context): String? = prefs(ctx).getString("dismissedVersion", null)
    fun dismiss(ctx: Context, version: String) {
        prefs(ctx).edit().putString("dismissedVersion", version).apply()
        HushLog.add("Update pop-up: Later for $version")
    }

    /** The "Updates" channel (normal importance: a sound, no pop-up over other apps). */
    fun channel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH_UPDATES, ctx.getString(R.string.ch_updates), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.ch_updates_desc)
            }
        )
    }

    /** Checks GitHub every 12 hours in the background, only when there is a network. */
    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("update-check", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /**
     * The background check (runs on a worker thread): one call to GitHub, and a notification for a
     * newer version that hasn't had one yet. Each step it decides is written to the log.
     */
    fun backgroundCheck(ctx: Context) {
        val app = ctx.applicationContext
        History.prune(app) // twice a day, also when nothing new is being saved
        val rel = try {
            fetchLatest()
        } catch (e: Exception) {
            HushLog.add("Update check (background) failed: ${e.message}")
            return
        }
        prefs(app).edit().putLong("updateCheckedAt", System.currentTimeMillis()).apply()
        val mine = installed(app)
        if (!newer(rel.version, mine)) {
            HushLog.add("Update check (background): $mine is the newest")
            return
        }
        Handler(Looper.getMainLooper()).post {
            val s = state.value
            if (s !is State.Downloading && s != State.Installing) {
                lastRelease = rel
                state.value = State.Available(rel)
            }
        }
        if (prefs(app).getString("notifiedVersion", null) == rel.version) {
            HushLog.add("Update check (background): ${rel.version} available, already notified")
            return
        }
        val nm = app.getSystemService(NotificationManager::class.java)
        if (!Own.mayShow(app, CH_UPDATES)) {
            HushLog.add("Update check (background): ${rel.version} available, not notified (notifications are off for Hush)")
            return
        }
        val open = PendingIntent.getActivity(
            app, 1,
            Intent(app, MainActivity::class.java).putExtra(EXTRA_OPEN, "updates")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = app.getString(R.string.update_banner, rel.version)
        val n = Notification.Builder(app, CH_UPDATES)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(app.getString(R.string.update_dialog_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(TAG_NOTIFY, 1, n)
        prefs(app).edit().putString("notifiedVersion", rel.version).apply()
        HushLog.add("Update check (background): ${rel.version} available, notified")
    }

    /** Removes the "new version" notification (after the update is installed). */
    fun clearNotification(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).cancel(TAG_NOTIFY, 1)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var lastRelease: Release? = null

    fun installed(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"

    /** True if [remote] (e.g. "0.5.0") is higher than [local] ("0.4.0"). */
    fun newer(remote: String, local: String): Boolean {
        val r = remote.split('.').map { it.toIntOrNull() ?: 0 }
        val l = local.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** Asks GitHub for the latest release. [quiet]: background check, keeps errors out of sight. */
    fun check(ctx: Context, quiet: Boolean = false) {
        val app = ctx.applicationContext
        if (state.value is State.Downloading || state.value is State.Installing || state.value is State.Checking) return
        val had = waiting()
        if (!quiet) state.value = State.Checking
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { fetchLatest() } }
            val rel = result.getOrNull()
            // Only a check that worked counts for the next 12 hours.
            if (rel != null) prefs(app).edit().putLong("updateCheckedAt", System.currentTimeMillis()).apply()
            state.value = when {
                rel == null -> {
                    HushLog.add("Update check failed: ${result.exceptionOrNull()?.message}")
                    // Quiet: an update that was already found stays.
                    if (quiet) state.value else State.Failed(updateErrorText(result.exceptionOrNull()), had)
                }
                newer(rel.version, installed(app)) -> {
                    lastRelease = rel
                    HushLog.add("Update available: ${rel.version} (installed ${installed(app)})")
                    State.Available(rel)
                }
                else -> if (quiet) State.Idle else State.UpToDate
            }
        }
    }

    /** At most every 12 hours when the app is opened, so the home screen can say an update is waiting. */
    fun checkNowAndThen(ctx: Context) {
        val at = prefs(ctx).getLong("updateCheckedAt", 0)
        if (System.currentTimeMillis() - at > 12 * 3600_000L) check(ctx, quiet = true)
    }

    private fun fetchLatest(): Release {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "Hush-app")
        c.connectTimeout = 15_000
        c.readTimeout = 15_000
        try {
            if (c.responseCode != 200) throw UpdateError(R.string.err_github, "GitHub answered ${c.responseCode}")
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val arr: JSONArray = o.getJSONArray("assets")
            val assets = (0 until arr.length()).map { arr.getJSONObject(it) }
            val apk = assets.firstOrNull { it.optString("name").endsWith(".apk") } ?: throw UpdateError(R.string.err_github, "no APK in the latest release")
            return Release(
                version = o.getString("tag_name").removePrefix("v"),
                notes = o.optString("body"),
                apkUrl = apk.getString("browser_download_url"),
                size = apk.optLong("size"),
            )
        } finally {
            c.disconnect()
        }
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates")

    /** Removes downloaded APKs (after an install, a cancel or a failure). */
    fun cleanup(ctx: Context) {
        dir(ctx).deleteRecursively()
    }

    /** Downloads the release and starts the install. Android asks you to confirm. */
    fun update(ctx: Context, rel: Release) {
        val app = ctx.applicationContext
        lastRelease = rel
        state.value = State.Downloading(rel, 0)
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { download(app, rel) }
                verify(app, file)
                state.value = State.Installing
                HushLog.add("Update ${rel.version} downloaded (${file.length() / 1024} KB); starting install")
                withContext(Dispatchers.IO) {
                    try {
                        install(app, file)
                    } catch (e: Exception) {
                        val space = updateErrorText(e) == R.string.err_space
                        throw UpdateError(if (space) R.string.err_space else R.string.err_install, "install: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
            } catch (e: Exception) {
                HushLog.add("Update failed: ${e.message}")
                cleanup(app)
                state.value = State.Failed(updateErrorText(e), rel)
            }
        }
    }

    private suspend fun download(ctx: Context, rel: Release): File {
        cleanup(ctx)
        val d = dir(ctx).apply { mkdirs() }
        val file = File(d, "Hush-${rel.version}.apk")
        val c = URL(rel.apkUrl).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "Hush-app")
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        try {
            if (c.responseCode != 200) throw UpdateError(R.string.err_github, "download failed: ${c.responseCode}")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: rel.size
            var done = 0L
            var shown = -1
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != shown) {
                            shown = pct
                            withContext(Dispatchers.Main) { state.value = State.Downloading(rel, pct) }
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        return file
    }

    /** Same app, higher version, signed with the same key as the installed app. */
    private fun verify(ctx: Context, file: File) {
        val pm = ctx.packageManager
        val info = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw UpdateError(R.string.err_download, "the download is not a valid app")
        if (info.packageName != ctx.packageName) throw UpdateError(R.string.err_download, "the download is another app (${info.packageName})")
        val mine = pm.getPackageInfo(ctx.packageName, 0).longVersionCode
        if (info.longVersionCode <= mine) throw UpdateError(R.string.err_download, "the download is not newer than this version")
        val certs = info.signingInfo?.apkContentsSigners ?: throw UpdateError(R.string.err_download, "the download is not signed")
        if (certs.none { pm.hasSigningCertificate(ctx.packageName, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) }) {
            throw UpdateError(R.string.err_download, "the download is signed with another key")
        }
    }

    private fun install(ctx: Context, file: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(file.length())
            // After the first update through the app, Android may skip the confirmation screen.
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("app.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val pi = PendingIntent.getBroadcast(
                ctx, id, Intent(ctx, UpdateReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pi.intentSender)
        }
    }

    internal fun onResult(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android's own "Do you want to update this app?" screen.
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (confirm != null) ctx.startActivity(confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                HushLog.add("Update installed")
                cleanup(ctx)
                clearNotification(ctx)
                state.value = State.Idle
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                HushLog.add("Update cancelled")
                cleanup(ctx)
                state.value = lastRelease?.let { State.Available(it) } ?: State.Idle
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                HushLog.add("Update failed: $msg")
                cleanup(ctx)
                state.value = State.Failed(
                    when (status) {
                        PackageInstaller.STATUS_FAILURE_STORAGE -> R.string.err_space
                        PackageInstaller.STATUS_FAILURE_BLOCKED -> R.string.err_blocked
                        else -> R.string.err_install
                    },
                    lastRelease,
                )
            }
        }
    }
}

/** Something Hush itself noticed: text for the screen, message for the log. */
class UpdateError(val text: Int, message: String) : Exception(message)

/** What went wrong, in the user's language. */
fun updateErrorText(e: Throwable?): Int = when {
    e is UpdateError -> e.text
    e?.message?.contains("ENOSPC") == true -> R.string.err_space
    e is java.io.IOException -> R.string.err_connection
    e is org.json.JSONException -> R.string.err_github
    else -> R.string.err_other
}

/** Receives the installer's answer for an update started by [Updater]. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Updater.onResult(ctx, intent)
    }
}

/** After an update (from the app or by hand): delete any downloaded APK that is still there. */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        HushLog.add("Hush was updated to ${Updater.installed(ctx)}")
        Updater.cleanup(ctx)
        Updater.clearNotification(ctx)
    }
}

/** The 12-hourly background update check. */
class UpdateWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        HushLog.init(applicationContext)
        Updater.backgroundCheck(applicationContext)
        return Result.success()
    }
}
