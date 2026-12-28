package com.cndrih.cnai.ui.screens.ubuntu

import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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

    @Volatile
    internal var desktopCanvasReady: Boolean = false
        private set

    @Volatile
    internal var desktopCanvasError: String? = null
        private set

    @Volatile
    internal var desktopCanvasDiagnostic: String? = null
        private set

    @Volatile
    private var currentDesktopUrl: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var canvasPoll: Runnable? = null

    internal val desktopWebViewUrl: String
        get() = currentDesktopUrl.orEmpty()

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
                    currentDesktopUrl = url
                    desktopPageLoaded = false
                    desktopCanvasReady = false
                    desktopPageError = null
                    desktopCanvasError = null
                    status.visibility = View.VISIBLE
                    status.text = "Connecting to the Ubuntu desktop…"
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (url.startsWith(DESKTOP_PAGE_URL)) {
                        desktopPageLoaded = true
                        desktopPageError = null
                        status.visibility = View.VISIBLE
                        status.text = "noVNC loaded. Waiting for the Ubuntu display…"
                        waitForRemoteCanvas(view, status)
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

    private fun waitForRemoteCanvas(view: WebView, status: TextView) {
        canvasPoll?.let(mainHandler::removeCallbacks)
        val startedAt = SystemClock.elapsedRealtime()
        val poll = object : Runnable {
            override fun run() {
                if (view !== desktopView || isFinishing || isDestroyed) return
                view.evaluateJavascript(
                    """(function(){
                        var canvasElements=Array.prototype.slice.call(document.querySelectorAll('canvas'));
                        var canvas=canvasElements.find(function(x){return x.width>20 && x.height>20;});
                        var canvases=canvasElements.map(function(x){return {id:x.id,width:x.width,height:x.height};});
                        var active=canvas?{id:canvas.id,width:canvas.width,height:canvas.height}:null;
                        var connected=document.documentElement.classList.contains('noVNC_connected');
                        var pixelCount=0, pixelError=null;
                        if(canvas){
                            try {
                                var ctx=canvas.getContext('2d');
                                if(ctx){
                                    var sample=ctx.getImageData(0,0,canvas.width,canvas.height);
                                    var data=sample.data;
                                    var step=Math.max(1,Math.floor(Math.sqrt((canvas.width*canvas.height)/900)));
                                    for(var y=0;y<canvas.height;y+=step){
                                        for(var x=0;x<canvas.width;x+=step){
                                            var offset=(y*canvas.width+x)*4;
                                            if(data[offset]>24 || data[offset+1]>24 || data[offset+2]>24) pixelCount++;
                                        }
                                    }
                                }
                            } catch(e) { pixelError=String(e); }
                        }
                        var framebufferReady=!!active && pixelCount>=8;
                        return {
                            ready:connected && framebufferReady,
                            connected:connected,
                            canvasExists:!!active,
                            canvasId:active?active.id:null,
                            canvasWidth:active?active.width:0,
                            canvasHeight:active?active.height:0,
                            nonBackgroundPixels:pixelCount,
                            pixelError:pixelError,
                            noVncConnectedClass:document.documentElement.classList.contains('noVNC_connected'),
                            status:(document.getElementById('noVNC_status')||{}).innerText||null
                        };
                    })()""".trimIndent(),
                ) { result ->
                    desktopCanvasDiagnostic = result
                    if (result?.contains("\"ready\":true") == true) {
                        desktopCanvasReady = true
                        desktopCanvasError = null
                        status.visibility = View.GONE
                    } else if (SystemClock.elapsedRealtime() - startedAt >= CANVAS_READY_TIMEOUT_MS) {
                        desktopCanvasReady = false
                        desktopCanvasError =
                            "noVNC loaded, but the remote display canvas never became ready. WebView state=$result"
                        status.visibility = View.VISIBLE
                        status.text = "Ubuntu desktop did not attach to the VNC display. Tap to retry."
                    } else {
                        mainHandler.postDelayed(this, CANVAS_POLL_INTERVAL_MS)
                    }
                }
            }
        }
        canvasPoll = poll
        mainHandler.post(poll)
    }

    private fun showLoadError(status: TextView, detail: String?) {
        desktopPageLoaded = false
        desktopCanvasReady = false
        desktopPageError = detail ?: "Unknown WebView loading error"
        status.visibility = View.VISIBLE
        status.text = "Ubuntu desktop UI failed to load: ${desktopPageError}. Tap to retry."
    }

    override fun onDestroy() {
        canvasPoll?.let(mainHandler::removeCallbacks)
        canvasPoll = null
        desktopView?.apply {
            stopLoading()
            loadUrl("about:blank")
            clearHistory()
            (parent as? ViewGroup)?.removeView(this)
            removeAllViews()
            destroy()
        }
        desktopView = null
        statusView = null
        super.onDestroy()
    }

    companion object {
        internal const val DESKTOP_PAGE_URL = "http://127.0.0.1:6080/vnc.html"
        private const val CANVAS_READY_TIMEOUT_MS = 30_000L
        private const val CANVAS_POLL_INTERVAL_MS = 400L
    }
}
