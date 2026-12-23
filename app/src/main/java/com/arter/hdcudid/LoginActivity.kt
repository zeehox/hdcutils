package com.arter.hdcudid

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.UUID
import kotlin.concurrent.thread

/** Hosts the DevEco Huawei-account login page; returns RESULT_OK once tokens are stored. */
class LoginActivity : ComponentActivity() {

    private lateinit var server: LoginCallbackServer
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        title = "华为账号登录"

        val api = HwApi(this)
        val csrf = UUID.randomUUID().toString().replace("-", "")
        server = LoginCallbackServer(
            csrf,
            onToken = { token ->
                thread {
                    val err = runCatching { api.completeLogin(token) }.exceptionOrNull()
                    runOnUiThread {
                        if (err == null) {
                            setResult(Activity.RESULT_OK)
                        } else {
                            Toast.makeText(this, "登录失败：${err.message}", Toast.LENGTH_LONG).show()
                        }
                        finish()
                    }
                }
            },
            onError = { msg -> runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); finish() } },
        )
        server.start()

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { progress.visibility = View.VISIBLE }
                override fun onPageFinished(view: WebView, url: String) { progress.visibility = View.GONE }
            }
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        val root = FrameLayout(this).apply {
            addView(web, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(progress, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
        web.loadUrl(HwApi.loginUrl(server.port, csrf))
    }

    override fun onDestroy() {
        server.stop()
        web.destroy()
        super.onDestroy()
    }
}
