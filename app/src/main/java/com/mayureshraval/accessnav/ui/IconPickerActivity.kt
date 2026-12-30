package com.mayureshraval.accessnav.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import java.io.File

/**
 * Free live icon search & color-tint picker powered by the public Iconify API
 * (200,000+ open-source icons from Lucide, Material Symbols, Tabler, Phosphor, MDI, etc.).
 * Selected icons are rasterized to a crisp 192×192 transparent PNG in app-private storage
 * so they work offline on any native ImageView with zero external dependencies.
 */
class IconPickerActivity : Activity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0A0F18")
        window.navigationBarColor = Color.parseColor("#0A0F18")

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0A0F18"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            addJavascriptInterface(IconBridge(), "IconBridge")
            loadDataWithBaseURL("https://api.iconify.design/", HTML, "text/html", "UTF-8", null)
        }
        setContentView(webView)
    }

    private inner class IconBridge {
        @JavascriptInterface
        fun saveIconPng(name: String, dataUrl: String) {
            try {
                val b64 = dataUrl.substringAfter("base64,", "")
                if (b64.isBlank()) throw IllegalArgumentException("Empty image data")
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val dir = File(filesDir, "studio_textures").apply { mkdirs() }
                val safe = name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(40)
                val out = File(dir, "icon_${safe}_${System.currentTimeMillis() % 100000}.png")
                out.writeBytes(bytes)
                runOnUiThread {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_ICON_PATH, out.absolutePath))
                    finish()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@IconPickerActivity, "Could not save icon: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun close() {
            runOnUiThread { finish() }
        }
    }

    companion object {
        const val EXTRA_ICON_PATH = "icon_path"

        private const val HTML = """<!DOCTYPE html>
<html><head>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>
  *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
  body{margin:0;background:#0a0f18;color:#f1f5f9;font-family:system-ui,-apple-system,sans-serif;padding:14px}
  .top{display:flex;gap:8px;align-items:center;margin-bottom:10px}
  .close{background:#1e293b;color:#fff;border:1px solid #334155;border-radius:10px;padding:8px 12px;font-weight:700}
  input{flex:1;background:#131b2b;color:#fff;border:1px solid #334155;border-radius:12px;padding:10px 12px;font-size:15px}
  .go{background:#38bdf8;color:#06131d;border:none;border-radius:12px;padding:10px 14px;font-weight:800}
  .colors{display:flex;gap:8px;overflow-x:auto;padding:4px 0 12px}
  .sw{width:28px;height:28px;border-radius:50%;flex-shrink:0;border:2px solid #334155}
  .sw.active{border-color:#fff;transform:scale(1.12)}
  .status{font-size:12px;color:#94a3b8;margin-bottom:10px}
  .grid{display:grid;grid-template-columns:repeat(4,1fr);gap:10px}
  .card{background:#131b2b;border:1px solid #263248;border-radius:14px;padding:12px 6px;display:flex;flex-direction:column;align-items:center;gap:6px}
  .card:active{background:#1e293b;transform:scale(.95)}
  .card img{width:38px;height:38px}
  .card small{font-size:9px;color:#94a3b8;text-align:center;max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
</style></head>
<body>
  <div class="top">
    <button class="close" onclick="IconBridge.close()">✕</button>
    <input id="q" value="scooter" placeholder="Search 200k+ free icons..." />
    <button class="go" onclick="search()">Search</button>
  </div>
  <div class="colors" id="colors"></div>
  <div class="status" id="status">Tap any icon to apply in the chosen color</div>
  <div class="grid" id="grid"></div>
<script>
  const COLORS = ['#ffffff','#38e8ff','#f5c451','#ff6b6b','#34d399','#c6ff3d','#a78bfa','#f97316','#000000'];
  let activeColor = '#ffffff';
  let lastIcons = [];

  const cDiv = document.getElementById('colors');
  COLORS.forEach(c => {
    const el = document.createElement('div');
    el.className = 'sw' + (c === activeColor ? ' active' : '');
    el.style.background = c;
    el.onclick = () => {
      activeColor = c;
      document.querySelectorAll('.sw').forEach(x => x.classList.toggle('active', x === el));
      render(lastIcons);
    };
    cDiv.appendChild(el);
  });

  document.getElementById('q').addEventListener('keydown', e => { if (e.key === 'Enter') search(); });

  async function search() {
    const q = document.getElementById('q').value.trim();
    if (!q) return;
    document.getElementById('status').textContent = 'Searching Iconify for "' + q + '"...';
    try {
      const res = await fetch('https://api.iconify.design/search?query=' + encodeURIComponent(q) + '&limit=60');
      const data = await res.json();
      lastIcons = data.icons || [];
      document.getElementById('status').textContent = lastIcons.length
        ? lastIcons.length + ' icons found · Tap to apply'
        : 'No icons found — try another word';
      render(lastIcons);
    } catch (e) {
      document.getElementById('status').textContent = 'Network error — check internet connection';
    }
  }

  function render(icons) {
    const grid = document.getElementById('grid');
    grid.innerHTML = '';
    const encColor = encodeURIComponent(activeColor);
    icons.forEach(id => {
      const url = 'https://api.iconify.design/' + id + '.svg?color=' + encColor + '&width=96&height=96';
      const card = document.createElement('div');
      card.className = 'card';
      const label = id.includes(':') ? id.split(':')[1] : id;
      card.innerHTML = '<img src="' + url + '" crossorigin="anonymous" /><small>' + label + '</small>';
      card.onclick = () => pick(id, url);
      grid.appendChild(card);
    });
  }

  async function pick(id, url) {
    document.getElementById('status').textContent = 'Saving ' + id + '...';
    try {
      const res = await fetch(url);
      const svg = await res.text();
      const blob = new Blob([svg], { type: 'image/svg+xml;charset=utf-8' });
      const objUrl = URL.createObjectURL(blob);
      const img = new Image();
      img.onload = () => {
        const cv = document.createElement('canvas');
        cv.width = 192; cv.height = 192;
        const ctx = cv.getContext('2d');
        ctx.drawImage(img, 0, 0, 192, 192);
        URL.revokeObjectURL(objUrl);
        IconBridge.saveIconPng(id, cv.toDataURL('image/png'));
      };
      img.onerror = () => {
        URL.revokeObjectURL(objUrl);
        document.getElementById('status').textContent = 'Could not render icon';
      };
      img.src = objUrl;
    } catch (e) {
      document.getElementById('status').textContent = 'Download failed: ' + e;
    }
  }

  search();
</script>
</body></html>"""
    }
}
