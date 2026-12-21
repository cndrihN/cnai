package io.github.mangi.eta.ui.screens.ubuntu

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import io.github.mangi.eta.agent.terminal.linux.UbuntuDesktopSessionManager

/** Full-window, in-app noVNC display for the local Ubuntu XFCE session. */
class UbuntuDesktopActivity : ComponentActivity() {
    private var desktopView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!UbuntuDesktopSessionManager.isRunning()) {
            finish()
            return
        }

        val view = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            isFocusable = true
            isFocusableInTouchMode = true
        }
        desktopView = view
        setContentView(view)
        view.loadUrl(
            "http://127.0.0.1:6080/vnc.html" +
                "?host=127.0.0.1&port=6080&path=websockify&autoconnect=true&resize=scale",
        )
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
        super.onDestroy()
    }
}
