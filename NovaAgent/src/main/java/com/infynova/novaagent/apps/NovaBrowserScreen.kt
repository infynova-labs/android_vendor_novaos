package com.infynova.novaagent.apps

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.memory.MemoryKind
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import java.io.ByteArrayInputStream
import java.net.IDN
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun NovaBrowserScreen(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val bharatStatus by application.bharatModeController.status.collectAsState()
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var address by remember { mutableStateOf("") }
    var pageUrl by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("") }
    var pageLoading by remember { mutableStateOf(false) }
    var blockedRequestCount by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var savingPage by remember { mutableStateOf(false) }

    fun navigateTo(rawAddress: String) {
        val uri = normalizeWebUri(rawAddress)
        if (uri == null) {
            status = "Enter a valid HTTP or HTTPS address."
            return
        }
        val blockedHost = if (bharatStatus.enabled) blockedTrackerHost(uri) else null
        if (blockedHost != null) {
            blockedRequestCount += 1
            LocalPrivacyFilter.recordTrackersBlocked()
            status = "Bharat Mode blocked $blockedHost."
            return
        }
        address = uri.toString()
        status = null
        webView?.loadUrl(uri.toString())
    }

    fun shouldOverrideNavigation(uri: Uri): Boolean {
        val normalized = normalizeWebUri(uri.toString())
        if (normalized == null) {
            status = "Only HTTP and HTTPS pages can be opened."
            return true
        }
        val blockedHost = if (bharatStatus.enabled) blockedTrackerHost(normalized) else null
        if (blockedHost != null) {
            blockedRequestCount += 1
            LocalPrivacyFilter.recordTrackersBlocked()
            status = "Bharat Mode blocked $blockedHost."
            return true
        }
        return false
    }

    val webClient = remember(bharatStatus.enabled, mainHandler) {
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest
            ): Boolean = shouldOverrideNavigation(request.url)

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String): Boolean =
                shouldOverrideNavigation(Uri.parse(url))

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest
            ): WebResourceResponse? {
                if (!bharatStatus.enabled) return null
                val host = blockedTrackerHost(request.url) ?: return null
                LocalPrivacyFilter.recordTrackersBlocked()
                mainHandler.post {
                    blockedRequestCount += 1
                    status = "Bharat Mode is filtering tracker traffic."
                }
                return WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    ByteArrayInputStream(ByteArray(0))
                )
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                if (!url.isNullOrBlank()) {
                    pageUrl = url
                    address = url
                }
                pageLoading = true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) {
                    pageUrl = url
                    address = url
                }
                pageTitle = view?.title.orEmpty()
                pageLoading = false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                if (request.isForMainFrame) {
                    pageLoading = false
                    status = "Page could not load: ${error.description}"
                }
            }
        }
    }

    LaunchedEffect(webClient) {
        webView?.webViewClient = webClient
    }
    DisposableEffect(webView) {
        onDispose {
            webView?.apply {
                stopLoading()
                destroy()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text("NOVA BROWSER", style = NovaTypography.headlineMedium, color = AlabasterInk)
        AppsInstinctCommandBar(onVoiceInput)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                label = { Text("Web address") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigateTo(address) }),
                shape = RoundedCornerShape(14.dp),
                colors = browserFieldColors()
            )
            Button(
                onClick = { navigateTo(address) },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
            ) {
                Text("GO", color = ObsidianCanvas)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BrowserAction("BACK", enabled = webView?.canGoBack() == true) {
                webView?.goBack()
            }
            BrowserAction("FORWARD", enabled = webView?.canGoForward() == true) {
                webView?.goForward()
            }
            BrowserAction("RELOAD", enabled = pageUrl.isNotBlank()) {
                webView?.reload()
            }
            Button(
                onClick = {
                    val url = pageUrl
                    if (url.isBlank()) {
                        status = "Load a page before saving it to Capture Space."
                    } else {
                        scope.launch {
                            savingPage = true
                            try {
                                val title = pageTitle.ifBlank { url }
                                application.memoryVault.addMemory(
                                    kind = MemoryKind.CLIPBOARD,
                                    content = "$title\n$url",
                                    tags = listOf("browser_capture", "saved_link")
                                )
                                status = "Page title and link saved to Capture Space."
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                status = "Page was not saved: " +
                                    (error.message ?: "memory vault unavailable.")
                            } finally {
                                savingPage = false
                            }
                        }
                    }
                },
                enabled = pageUrl.isNotBlank() && !savingPage,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 10.dp,
                    vertical = 8.dp
                )
            ) {
                Text(if (savingPage) "SAVING" else "SEND TO CAPTURE", color = ObsidianCanvas)
            }
        }
        Text(
            if (bharatStatus.enabled) {
                "BHARAT MODE ACTIVE  ·  $blockedRequestCount tracker request(s) blocked"
            } else {
                "TRACKER BLOCKING OFF  ·  Turn on Bharat Mode to filter known ad/tracker domains"
            },
            style = NovaTypography.labelSmall,
            color = if (bharatStatus.enabled) ElectricCyan else SlateMuted,
            modifier = Modifier.padding(bottom = 5.dp)
        )
        status?.let {
            Text(
                it,
                style = NovaTypography.bodySmall,
                color = if (it.contains("could not", ignoreCase = true) ||
                    it.contains("not saved", ignoreCase = true)
                ) SensorAmber else SlateMuted,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        if (pageLoading) {
            CircularProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                color = ElectricCyan
            )
        }
        AndroidView(
            factory = { viewContext ->
                WebView(viewContext).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        settings.safeBrowsingEnabled = true
                    }
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webViewClient = webClient
                    webView = this
                    setBackgroundColor(android.graphics.Color.rgb(5, 7, 11))
                }
            },
            update = { view ->
                view.webViewClient = webClient
                webView = view
            },
            modifier = Modifier
                .fillMaxSize()
                .border(1.dp, HairlineStroke, RoundedCornerShape(14.dp))
        )
    }
}

@Composable
private fun BrowserAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = CarbonElevated,
            contentColor = AlabasterInk
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = 10.dp,
            vertical = 8.dp
        )
    ) {
        Text(label, style = NovaTypography.labelSmall)
    }
}

@Composable
private fun browserFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ElectricCyan,
    unfocusedBorderColor = HairlineStroke,
    focusedTextColor = AlabasterInk,
    unfocusedTextColor = AlabasterInk,
    focusedLabelColor = ElectricCyan,
    unfocusedLabelColor = SlateMuted,
    cursorColor = ElectricCyan
)

private fun normalizeWebUri(rawAddress: String): Uri? {
    val candidate = rawAddress.trim().let { value ->
        if (value.startsWith("http://", true) || value.startsWith("https://", true)) value
        else "https://$value"
    }
    val uri = Uri.parse(candidate)
    val host = uri.host ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme !in setOf("http", "https") || uri.userInfo != null) return null
    return try {
        val asciiHost = if (host.contains(':')) "[$host]" else IDN.toASCII(host)
        uri.buildUpon()
            .scheme(scheme)
            .encodedAuthority(
            asciiHost.lowercase(Locale.ROOT) +
                (uri.port.takeIf { it >= 0 }?.let { ":$it" } ?: "")
            )
            .build()
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun blockedTrackerHost(uri: Uri): String? {
    val host = uri.host
        ?.trimEnd('.')
        ?.lowercase(Locale.ROOT)
        ?.takeIf(String::isNotBlank)
        ?: return null
    return TRACKER_DOMAINS.firstOrNull { domain ->
        host == domain || host.endsWith(".$domain")
    }
}

private val TRACKER_DOMAINS = setOf(
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "google-analytics.com",
    "googletagmanager.com",
    "adservice.google.com",
    "scorecardresearch.com",
    "quantserve.com",
    "hotjar.com",
    "segment.io",
    "mixpanel.com",
    "amplitude.com",
    "connect.facebook.net",
    "pixel.facebook.com",
    "analytics.tiktok.com",
    "bat.bing.com",
    "ads-twitter.com"
)
