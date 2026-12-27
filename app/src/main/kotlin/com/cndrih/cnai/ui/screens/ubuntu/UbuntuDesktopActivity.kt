package com.cndrih.cnai.ui.screens.ubuntu

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.cndrih.cnai.agent.terminal.linux.UbuntuDesktopSessionManager

/** Full-window, in-app noVNC display for the local Ubuntu XFCE session. */
class UbuntuDesktopActivity : ComponentActivity() {
    private var desktopView: WebView? = null
    private var statusView: TextView? = null

    @Volatile
    internal var desktopPageLoaded: Boolean = false
        private set

    @Volatile
    internal var desktopPageError: String? = null
        private set

    internal val desktopWebViewUrl: String
        get() = desktopView?.url.orEmpty()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // isRunning() is a cached, main-thread-safe state. UbuntuDesktopSessionManager.start()
        // performs the TCP and HTTP readiness probes on Dispatchers.IO before this Activity opens.
        if (!UbuntuDesktopSessionManager.isRunning()) {
            finish()
            return
        }

        val status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(20, 14, 20, 14)
            setBackgroundColor(0xCC202124.toInt())
            text = "Connecting to the Ubuntu desktop… Tap here to retry if it does not load."
            setOnClickListener { desktopView?.reload() }
        }
        statusView = status

        val view = WebView(this).apply {
            tag = "cnai-ubuntu-desktop-webview"
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.loadsImagesAutomatically = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            setBackgroundColor(Color.BLACK)
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    desktopPageLoaded = false
                    desktopPageError = null
                    status.visibility = View.VISIBLE
                    status.text = "Connecting to the Ubuntu desktop…"
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (url.startsWith(DESKTOP_PAGE_URL)) {
                        desktopPageLoaded = true
                        desktopPageError = null
                        status.visibility = View.GONE
                    }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) showLoadError(status, error.description?.toString())
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    if (request.isForMainFrame) {
                        showLoadError(status, "HTTP ${errorResponse.statusCode}")
                    }
                }
            }
            webChromeClient = WebChromeClient()
            isFocusable = true
            isFocusableInTouchMode = true
        }
        desktopView = view

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(view)
            addView(
                status,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP,
                ),
            )
        }
        setContentView(root)
        view.loadUrl(
            "$DESKTOP_PAGE_URL?host=127.0.0.1&port=6080&path=websockify&autoconnect=true&resize=scale",
        )
    }

    private fun showLoadError(status: TextView, detail: String?) {
        desktopPageLoaded = false
        desktopPageError = detail ?: "Unknown WebView loading error"
        status.visibility = View.VISIBLE
        status.text = "Ubuntu desktop UI failed to load: ${desktopPageError}. Tap to retry."
    }

    override fun onDestroy() {
        desktopView?.apply {
            stopLoading()
            loadUrl("about:blank")
            clearHistory()
            removeAllViews()
            destroy()
        }
        desktopView = null
        statusView = null
        super.onDestroy()
    }

    companion object {
        internal const val DESKTOP_PAGE_URL = "http://127.0.0.1:6080/vnc.html"
    }
}
