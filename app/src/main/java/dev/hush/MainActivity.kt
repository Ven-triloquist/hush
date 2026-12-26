package dev.hush

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.notification.NotificationListenerService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.hush.ui.App
import dev.hush.ui.HushTheme

class HushApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        HushLog.init(this)
        Own.channels(this)
        Updater.channel(this)
        Updater.schedule(this)
    }
}

/** Has the user switched on notification access for Hush? */
fun hasAccess(ctx: Context): Boolean =
    ctx.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(ctx, HushListener::class.java))

class MainActivity : ComponentActivity() {

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Delete a downloaded update that is no longer needed; ask GitHub at most every 12 hours.
        if (Updater.state.value !is Updater.State.Downloading && Updater.state.value != Updater.State.Installing) Updater.cleanup(this)
        Updater.checkNowAndThen(this)
        if (savedInstanceState == null) {
            // A fresh start may show the update pop-up again, unless it came from the update notification.
            Updater.promptDone.value = false
            openFrom(intent)
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            HushTheme {
                App()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openFrom(intent)
    }

    /** The update notification opens Settings → Updates. */
    private fun openFrom(intent: Intent?) {
        if (intent == null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        if (intent.getStringExtra(Updater.EXTRA_OPEN) == "updates") {
            Updater.promptDone.value = true
            Updater.openUpdates.value = true
        }
    }

    override fun onResume() {
        super.onResume()
        // Android sometimes leaves a listener unbound (after an update, for example); ask it to bind again.
        if (hasAccess(this) && HushListener.instance == null) {
            runCatching { NotificationListenerService.requestRebind(ComponentName(this, HushListener::class.java)) }
        }
        // Back from Android's settings: what couldn't be put back before may be allowed now.
        HushListener.instance?.checkRestored()
    }
}
