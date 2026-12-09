package com.termux.app.activities

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.ui.theme.TermuxTheme
import com.termux.app.ui.theme.isTermuxDarkThemeActive
import com.termux.app.ui.theme.shouldUseTermuxDarkTheme
import com.termux.shared.interact.ShareUtils
import com.termux.shared.termux.TermuxConstants

/**
 * Fast, offline Material 3 Cheat Sheet covering Termux Geka shortcuts,
 * gestures, split panes, terminal protocols, and styling/backup workflows.
 */
class HelpActivity : ComponentActivity() {

    private data class CheatSheetRow(
        val key: String,
        val description: String
    )

    private data class CheatSheetSection(
        val title: String,
        val rows: List<CheatSheetRow>
    )

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialDark = isTermuxDarkThemeActive(resources.configuration)
        val initialStyle = if (initialDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = initialStyle, navigationBarStyle = initialStyle)

        val sections = buildSections()

        setContent {
            val darkTheme = shouldUseTermuxDarkTheme()
            LaunchedEffect(darkTheme) {
                val style = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            TermuxTheme(darkTheme = darkTheme) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = {
                                Column {
                                    Text(
                                        text = stringResource(R.string.action_open_help),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = stringResource(R.string.help_offline_subtitle),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            navigationIcon = {
                                IconButton(onClick = { finish() }) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.common_back)
                                    )
                                }
                            },
                            actions = {
                                IconButton(
                                    onClick = { ShareUtils.openUrl(this@HelpActivity, TermuxConstants.TERMUX_WIKI_URL) }
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = stringResource(R.string.help_open_wiki)
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            )
                        )
                    },
                    containerColor = MaterialTheme.colorScheme.background
                ) { innerPadding ->
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        items(sections, key = { it.title }) { section ->
                            CheatSheetSectionCard(section = section)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun CheatSheetSectionCard(section: CheatSheetSection) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
            )
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    section.rows.forEachIndexed { idx, row ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                border = BorderStroke(
                                    0.75.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                            ) {
                                Text(
                                    text = row.key,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Text(
                                text = row.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (idx < section.rows.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                modifier = Modifier.padding(horizontal = 14.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                }
            }
        }
    }

    private fun buildSections(): List<CheatSheetSection> = listOf(
        CheatSheetSection(
            title = "Hardware Shortcuts",
            rows = listOf(
                CheatSheetRow("Ctrl+Alt+F", "Open scrollback & regex search bar"),
                CheatSheetRow("Ctrl+Shift+↑ / ↓", "Jump to previous / next shell prompt (OSC 133)"),
                CheatSheetRow("Ctrl+Alt+Z", "Zoom / unzoom active split pane"),
                CheatSheetRow("Ctrl+Alt+H / S", "Split horizontal / vertical or cycle panes"),
                CheatSheetRow("Ctrl+Alt+W", "Close active split pane"),
                CheatSheetRow("Ctrl+Alt+] / [ / Tab", "Cycle focus across split panes"),
                CheatSheetRow("Ctrl+Alt+C", "Create new terminal session"),
                CheatSheetRow("Ctrl+Alt+N / P / ↑ / ↓", "Switch to next / previous session"),
                CheatSheetRow("Ctrl+Alt+1..9", "Jump directly to session 1..9"),
                CheatSheetRow("Ctrl+Alt+V / + / -", "Paste text/image, increase/decrease font size"),
                CheatSheetRow("Ctrl+Alt+M / R / U", "Context menu, rename session, open URL picker")
            )
        ),
        CheatSheetSection(
            title = "Touch Gestures & Split Panes",
            rows = listOf(
                CheatSheetRow("Pinch / Two-Finger Scroll", "Zoom terminal font or scroll transcript / TUI"),
                CheatSheetRow("Drag Split Divider", "Resize split panes dynamically (up to 4 visible, 16 sessions)"),
                CheatSheetRow("Double-Tap Divider", "Reset split pane proportions back to 50/50"),
                CheatSheetRow("Tap Zoom Icon / Pill", "Temporarily maximize one pane and unzoom back"),
                CheatSheetRow("Long-Press Terminal", "Selection handles, URL actions, and Context Sheet (Find)")
            )
        ),
        CheatSheetSection(
            title = "Split CLI (termux-pane)",
            rows = listOf(
                CheatSheetRow("termux-pane list", "List all running sessions and split pane slots"),
                CheatSheetRow("termux-pane split -p split_2_h", "Apply horizontal/vertical/3-pane/4-grid layout"),
                CheatSheetRow("termux-pane send -t P2 \"cmd\"", "Send input to a specific pane or session name"),
                CheatSheetRow("termux-pane run -t ... -- cmd", "Execute command in a pane and wait for output"),
                CheatSheetRow("termux-pane focus / close", "Switch active pane focus or close a pane/session")
            )
        ),
        CheatSheetSection(
            title = "Productivity & Protocols",
            rows = listOf(
                CheatSheetRow("Image Paste", "Pasting clipboard/Gboard images saves to \$TMPDIR and types the path"),
                CheatSheetRow("OSC 7 & OSC 133", "Live CWD sync in drawer and instant prompt navigation in Zsh"),
                CheatSheetRow("OSC 9;4 Progress", "Displays native top progress bar (normal, error, paused, indeterminate)"),
                CheatSheetRow("OSC 9 / OSC 777", "Shows desktop-style terminal alerts as toast or background notification"),
                CheatSheetRow("Modern Terminal", "Supports Kitty keyboard (CSI u), DECSET 1004 focus events, and SGR 58 underlines")
            )
        ),
        CheatSheetSection(
            title = "Configuration & Backup",
            rows = listOf(
                CheatSheetRow("~/.termux/termux.properties", "Shell properties, bell behavior, cursor style, and Extra Keys"),
                CheatSheetRow("Theme & Font Import", "Import custom .properties color themes and .ttf/.otf fonts in Styling"),
                CheatSheetRow("ZIP Backup & Restore", "1-click export/restore of ~/.termux and Settings in Settings menu")
            )
        )
    )
}
