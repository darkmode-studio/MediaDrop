package com.darkmodestudio.mediadrop

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class InstagramLoginActivity : Activity() {
    private lateinit var webView: WebView
    private var finished = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#0F131A"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 24, 24, 24)
            setBackgroundColor(Color.parseColor("#1A202C"))
        }

        val title = TextView(this).apply {
            text = "Sign in to Instagram"
            textSize = 17f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val doneBtn = Button(this).apply {
            text = "Done"
            setOnClickListener {
                if (!checkAndSaveCookies(forceFinish = true)) {
                    Toast.makeText(
                        this@InstagramLoginActivity,
                        "Session not found yet — finish signing in first.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        val cancelBtn = Button(this).apply {
            text = "Cancel"
            setOnClickListener {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        }

        topBar.addView(title)
        topBar.addView(cancelBtn)
        topBar.addView(doneBtn)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            cookieManager.setAcceptThirdPartyCookies(this, true)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 13; Redmi Note 12 5G) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = false

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    checkAndSaveCookies(forceFinish = false)
                }
            }
            loadUrl("https://www.instagram.com/accounts/login/")
        }

        root.addView(topBar)
        root.addView(webView)
        setContentView(root)
    }

    private fun checkAndSaveCookies(forceFinish: Boolean): Boolean {
        if (finished) return true
        val cm = CookieManager.getInstance()
        val rawWeb = cm.getCookie("https://www.instagram.com/") ?: ""
        val rawApi = cm.getCookie("https://i.instagram.com/") ?: ""
        val combined = listOf(rawWeb, rawApi).filter { it.isNotBlank() }.joinToString("; ")
        val sessionId = extractCookie(combined, "sessionid")
        if (!sessionId.isNullOrBlank()) {
            val cookieToSave = if (!extractCookie(rawWeb, "sessionid").isNullOrBlank()) rawWeb else combined
            val userId = extractCookie(combined, "ds_user_id") ?: ""
            val csrf = extractCookie(combined, "csrftoken") ?: ""
            cm.flush()
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_COOKIE, cookieToSave)
                .putString(KEY_USER_ID, userId)
                .putString(KEY_CSRF, csrf)
                .apply()
            finished = true
            setResult(Activity.RESULT_OK)
            finish()
            return true
        }
        return false
    }

    private fun extractCookie(cookieStr: String, key: String): String? {
        return cookieStr.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter("=")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val PREFS_NAME = "mediadrop_ig_auth"
        const val KEY_COOKIE = "cookie"
        const val KEY_USER_ID = "user_id"
        const val KEY_CSRF = "csrf"
    }
}
