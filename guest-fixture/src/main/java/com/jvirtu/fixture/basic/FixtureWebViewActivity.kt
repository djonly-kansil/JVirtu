package com.jvirtu.fixture.basic

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class FixtureWebViewActivity : Activity() {
  private lateinit var webView: WebView

  @SuppressLint("SetJavaScriptEnabled")
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setBackgroundColor(Color.parseColor("#0B0F17"))
      setPadding(32, 64, 32, 32)
    }

    val webPkg = WebView.getCurrentWebViewPackage()?.packageName ?: "unknown"
    val info = TextView(this).apply {
      text = "${getString(R.string.fixture_webview_title)} | WebView pkg: $webPkg"
      setTextColor(Color.parseColor("#38BDF8"))
      textSize = 14f
      setPadding(0, 0, 0, 16)
    }

    webView = WebView(this).apply {
      settings.javaScriptEnabled = true
      settings.domStorageEnabled = true
      webViewClient = WebViewClient()
      val html = """
        <!DOCTYPE html>
        <html>
        <body style="background:#111827;color:#E5E7EB;font-family:sans-serif;padding:16px;">
          <h3>JVirtu WebView Probe</h3>
          <p id="status">Checking localStorage...</p>
          <button onclick="inc()" style="padding:10px 16px;font-size:15px;">Increment Web Counter</button>
          <script>
            function render() {
              var v = localStorage.getItem('jvirtu_web_count') || '0';
              document.getElementById('status').innerText = 'localStorage counter = ' + v;
            }
            function inc() {
              var v = parseInt(localStorage.getItem('jvirtu_web_count') || '0', 10) + 1;
              localStorage.setItem('jvirtu_web_count', String(v));
              render();
            }
            render();
          </script>
        </body>
        </html>
      """.trimIndent()
      loadDataWithBaseURL("https://jvirtu.local/", html, "text/html", "UTF-8", null)
    }

    val closeBtn = Button(this).apply {
      text = "Close WebView"
      setOnClickListener { finish() }
    }

    root.addView(info)
    root.addView(
      webView,
      LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        0,
        1f,
      ),
    )
    root.addView(closeBtn)
    setContentView(root)
  }

  override fun onDestroy() {
    if (::webView.isInitialized) {
      webView.destroy()
    }
    super.onDestroy()
  }
}
