package com.tripwire.app.enforce

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.tripwire.app.system.InstalledApps
import com.tripwire.app.ui.common.BlockText
import com.tripwire.app.ui.theme.TripwireTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject

/**
 * The solid block page: app icon and name, the reason, when it's available again, and a single
 * Go home button. Back also goes home. There is no continue or pause.
 */
@AndroidEntryPoint
class BlockActivity : ComponentActivity() {

    @Inject lateinit var apps: InstalledApps

    private var page by mutableStateOf<Page?>(null)

    private data class Page(val pkg: String, val headline: String, val untilMs: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        page = intent.toPage()
        setContent {
            TripwireTheme(dynamicColor = false) {
                page?.let { BlockPage(it) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.toPage()?.let { page = it }
    }

    @Composable
    private fun BlockPage(p: Page) {
        val label = remember(p.pkg) { apps.label(p.pkg) }
        val icon = remember(p.pkg) { apps.icon(p.pkg)?.toBitmap(168, 168)?.asImageBitmap() }
        var available by remember(p) { mutableStateOf(System.currentTimeMillis() >= p.untilMs) }
        val until = remember(p) { ZonedDateTime.ofInstant(Instant.ofEpochMilli(p.untilMs), ZoneId.systemDefault()) }

        // When the hour or day resets while the page is showing, switch to "available".
        LaunchedEffect(p) {
            val wait = p.untilMs - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            available = true
        }
        BackHandler { goHome() }

        val background = if (isSystemInDarkTheme()) Color(0xFF0E0E0E) else Color(0xFFF3F2EE)
        Column(
            Modifier.fillMaxSize().background(background).safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(56.dp)) }
            Spacer(Modifier.height(12.dp))
            Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
            val headline = if (available) "You can use $label again" else p.headline
            val body = if (available) "This block has ended." else BlockText.availableAgain(until, ZonedDateTime.now())
            Text(
                headline,
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { contentDescription = "$headline. $body" },
            )
            Spacer(Modifier.height(8.dp))
            Text(body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Text("You set this limit.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(40.dp))
            if (available) {
                OutlinedButton(onClick = { openApp(p.pkg) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Open $label") }
                Spacer(Modifier.height(12.dp))
            }
            FilledTonalButton(onClick = ::goHome, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Go home") }
        }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun openApp(pkg: String) {
        apps.launchIntent(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    private fun Intent.toPage(): Page? {
        val pkg = getStringExtra(EXTRA_PKG) ?: return null
        return Page(pkg, getStringExtra(EXTRA_HEADLINE).orEmpty(), getLongExtra(EXTRA_UNTIL, 0))
    }

    companion object {
        private const val EXTRA_PKG = "pkg"
        private const val EXTRA_HEADLINE = "headline"
        private const val EXTRA_UNTIL = "until"

        fun intent(context: Context, pkg: String, headline: String, untilMs: Long): Intent =
            Intent(context, BlockActivity::class.java)
                .putExtra(EXTRA_PKG, pkg)
                .putExtra(EXTRA_HEADLINE, headline)
                .putExtra(EXTRA_UNTIL, untilMs)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
