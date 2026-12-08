package com.termux.app.activities

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.R
import com.termux.app.ui.theme.TermuxTheme
import com.termux.app.ui.theme.isTermuxDarkThemeActive
import com.termux.app.ui.theme.shouldUseTermuxDarkTheme
import com.termux.shared.interact.ShareUtils
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.ui.ExpressiveToastHost

/**
 * Modern Material 3 Expressive Compose embedded browser for viewing Termux Wiki help pages.
 */
class HelpActivity : ComponentActivity() {

    private var webViewRef: WebView? = null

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

            var isLoading by remember { mutableStateOf(true) }
            var canGoBack by remember { mutableStateOf(false) }
            var currentUrl by remember { mutableStateOf(TermuxConstants.TERMUX_WIKI_URL) }

            BackHandler(enabled = canGoBack) {
                val wv = webViewRef
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else {
                    canGoBack = false
                }
            }

            TermuxTheme(darkTheme = darkTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.surface,
                        topBar = {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    titleContentColor = MaterialTheme.colorScheme.onSurface
                                ),
                                navigationIcon = {
                                    IconButton(onClick = { finish() }) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = stringResource(R.string.common_back)
                                        )
                                    }
                                },
                                title = {
                                    Column {
                                        Text(
                                            text = stringResource(R.string.action_open_help),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = currentUrl,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                },
                                actions = {
                                    IconButton(onClick = { webViewRef?.reload() }) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "Refresh"
                                        )
                                    }
                                    IconButton(onClick = { ShareUtils.openUrl(this@HelpActivity, currentUrl) }) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = stringResource(R.string.common_open)
                                        )
                                    }
                                }
                            )
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    createConfiguredWebView(
                                        context = ctx,
                                        onPageStarted = { url ->
                                            isLoading = true
                                            if (url != null) currentUrl = url
                                            canGoBack = webViewRef?.canGoBack() == true
                                        },
                                        onPageFinished = { url ->
                                            isLoading = false
                                            if (url != null) currentUrl = url
                                            canGoBack = webViewRef?.canGoBack() == true
                                        }
                                    ).also { wv ->
                                        webViewRef = wv
                                        wv.loadUrl(TermuxConstants.TERMUX_WIKI_URL)
                                    }
                                }
                            )

                            AnimatedVisibility(
                                visible = isLoading,
                                enter = fadeIn(),
                                exit = fadeOut()
                            ) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    ExpressiveToastHost()
                }
            }
        }
    }

    override fun onDestroy() {
        webViewRef?.let { wv ->
            wv.stopLoading()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webViewRef = null
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun createConfiguredWebView(
        context: android.content.Context,
        onPageStarted: (String?) -> Unit,
        onPageFinished: (String?) -> Unit
    ): WebView {
        return WebView(context).apply {
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            clearCache(true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString() ?: return false
                    return handleUrlOverride(url)
                }

                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    if (url == null) return false
                    return handleUrlOverride(url)
                }

                private fun handleUrlOverride(url: String): Boolean {
                    val scheme = Uri.parse(url).scheme?.lowercase(Locale.ROOT)
                    if (scheme != "http" && scheme != "https") {
                        return true
                    }
                    if (url == TermuxConstants.TERMUX_WIKI_URL ||
                        url.startsWith("${TermuxConstants.TERMUX_WIKI_URL}/")
                    ) {
                        onPageStarted(url)
                        return false
                    }
                    return try {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                        true
                    } catch (e: ActivityNotFoundException) {
                        // Android TV may not have a system browser; load inline.
                        onPageStarted(url)
                        false
                    }
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    onPageStarted(url)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    onPageFinished(url)
                }
            }
        }
    }
}
