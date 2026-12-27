package org.openblocker.android

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.openblocker.android.ui.BlockedScreen
import org.openblocker.android.ui.OpenBlockerTheme

/** Covers a blocked app. Leaving it leads to the home screen, not back to the app. */
class BlockedActivity : ComponentActivity() {
    private var app by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        app = intent.getStringExtra(APP).orEmpty()
        onBackPressedDispatcher.addCallback { goHome() }
        setContent {
            OpenBlockerTheme {
                BlockedScreen(
                    blocker,
                    app,
                    onHome = ::goHome,
                    onOpenBlocker = {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    },
                    onOver = ::finish,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        app = intent.getStringExtra(APP).orEmpty()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    private fun goHome() {
        startActivity(homeIntent())
        finish()
    }

    companion object {
        private const val APP = "app"

        fun intent(context: Context, app: String): Intent =
            Intent(context, BlockedActivity::class.java).putExtra(APP, app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        fun homeIntent(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
