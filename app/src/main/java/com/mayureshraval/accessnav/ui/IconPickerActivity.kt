package com.mayureshraval.accessnav.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Free live icon search & color-tint picker powered by the public Iconify API
 * (200,000+ open-source icons). Fetches search results and raw SVG XML natively
 * in Kotlin (no CORS/broken-image failures) and renders crisp inline SVGs inside
 * the WebView. Selected icons are rasterized to a 192×192 transparent PNG stored
 * locally in app-private storage so they work offline on any native ImageView.
 */
class IconPickerActivity : Activity() {

    private val foregroundUpdates by lazy {
        com.mayureshraval.accessnav.update.ForegroundUpdateMonitor(
            this, { com.mayureshraval.accessnav.BuildConfig.VERSION_NAME },
            { com.mayureshraval.accessnav.util.Prefs(this).checkUpdatesOnLaunch },
        )
    }

    override fun onResume() {
        super.onResume()
        if (!com.mayureshraval.accessnav.util.SimHooks.isSim &&
            com.mayureshraval.accessnav.util.Prefs(this).checkUpdatesOnLaunch) foregroundUpdates.start()
    }

    override fun onPause() {
        foregroundUpdates.stop()
        super.onPause()
    }


    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0A0F18")
        window.navigationBarColor = Color.parseColor("#0A0F18")

        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0A0F18"))
            fitsSystemWindows = true
        }
        if (Build.VERSION.SDK_INT >= 30) {
            container.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }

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
        container.addView(webView, FrameLayout.LayoutParams(-1, -1))
        setContentView(container)
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "AccessNav/1.0")
        }
        return try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private inner class IconBridge {
        @JavascriptInterface
        fun searchIcons(query: String, hexColor: String, seq: Int) {
            Thread {
                try {
                    val q = URLEncoder.encode(query.trim(), "UTF-8")
                    val json = JSONObject(httpGet("https://api.iconify.design/search?query=$q&limit=32"))
                    val arr = json.optJSONArray("icons") ?: JSONArray()
                    val ids = mutableListOf<String>()
                    val maxIcons = arr.length().coerceAtMost(24)
                    for (i in 0 until maxIcons) {
                        val id = arr.optString(i, "")
                        if (id.contains(':')) ids += id
                    }
                    val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
                    val futures = ids.map { id ->
                        pool.submit<JSONObject?> {
                            val prefix = id.substringBefore(':')
                            val name = id.substringAfter(':')
                            val svg = runCatching {
                                httpGet("https://api.iconify.design/$prefix/$name.svg?width=96&height=96")
                            }.getOrNull() ?: return@submit null
                            if (!svg.contains("<svg")) return@submit null
                            JSONObject().apply {
                                put("id", id)
                                put("svg", svg)
                            }
                        }
                    }
                    val result = JSONArray()
                    for (f in futures) {
                        runCatching { f.get() }.getOrNull()?.let { result.put(it) }
                    }
                    pool.shutdown()
                    val payload = result.toString()
                    runOnUiThread {
                        webView.evaluateJavascript("window.onIconsLoaded($payload, $seq);", null)
                    }
                } catch (e: Exception) {
                    val msg = JSONObject.quote("Network error: ${e.message ?: "offline"}")
                    runOnUiThread {
                        webView.evaluateJavascript("window.onSearchError($msg, $seq);", null)
                    }
                }
            }.start()
        }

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
  body{margin:0;background:#0a0f18;color:#f1f5f9;font-family:system-ui,-apple-system,sans-serif;padding:12px}
  .top{display:flex;gap:8px;align-items:center;margin-bottom:10px}
  .close{background:#1e293b;color:#fff;border:1px solid #334155;border-radius:10px;padding:8px 12px;font-weight:700}
  input{flex:1;background:#131b2b;color:#fff;border:1px solid #334155;border-radius:12px;padding:10px 12px;font-size:15px}
  .go{background:#38bdf8;color:#06131d;border:none;border-radius:12px;padding:10px 14px;font-weight:800}
  .colors{display:flex;gap:8px;overflow-x:auto;padding:4px 0 8px}
  .sw{width:28px;height:28px;border-radius:50%;flex-shrink:0;border:2px solid #334155}
  .sw.active{border-color:#fff;transform:scale(1.12)}
  .chips{display:flex;gap:6px;overflow-x:auto;padding:0 0 10px}
  .chip{background:#131b2b;color:#cbd5e1;border:1px solid #263248;border-radius:999px;padding:5px 11px;font-size:11.5px;font-weight:600;white-space:nowrap;flex-shrink:0}
  .chip:active{background:#1e293b;border-color:#38bdf8}
  .status{font-size:12px;color:#94a3b8;margin-bottom:10px}
  .grid{display:grid;grid-template-columns:repeat(4,1fr);gap:10px}
  .card{background:#131b2b;border:1px solid #263248;border-radius:14px;padding:12px 6px;display:flex;flex-direction:column;align-items:center;gap:6px}
  .card:active{background:#1e293b;transform:scale(.95)}
  .icon-box{width:38px;height:38px;display:flex;align-items:center;justify-content:center}
  .icon-box svg{width:36px;height:36px;display:block}
  .card small{font-size:9px;color:#94a3b8;text-align:center;max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
</style></head>
<body>
  <div class="top">
    <button class="close" onclick="IconBridge.close()">✕</button>
    <input id="q" value="" placeholder="Search 200k+ free icons..." autocomplete="off" />
    <button class="go" onclick="searchNow()">Search</button>
  </div>
  <div class="colors" id="colors"></div>
  <div class="chips" id="chips"></div>
  <div class="status" id="status">Tap any icon to apply in the chosen color</div>
  <div class="grid" id="grid"></div>
<script>
  const COLORS = ['#ffffff','#38e8ff','#f5c451','#ff6b6b','#34d399','#c6ff3d','#a78bfa','#f97316','#000000'];
  const SUGGEST = ['navigation','bike','home','map','music','settings','star','bolt','heart','fuel','shield','speed'];
  let activeColor = '#ffffff';
  let loaded = [];
  let searchSeq = 0;
  let debounceTimer = null;

  const cDiv = document.getElementById('colors');
  COLORS.forEach(c => {
    const el = document.createElement('div');
    el.className = 'sw' + (c === activeColor ? ' active' : '');
    el.style.background = c;
    el.onclick = () => {
      activeColor = c;
      document.querySelectorAll('.sw').forEach(x => x.classList.toggle('active', x === el));
      if (loaded.length) render(loaded);
      else searchQuery(document.getElementById('q').value.trim() || 'navigation');
    };
    cDiv.appendChild(el);
  });

  const chDiv = document.getElementById('chips');
  SUGGEST.forEach(word => {
    const el = document.createElement('div');
    el.className = 'chip';
    el.textContent = word;
    el.onclick = () => {
      document.getElementById('q').value = word;
      searchQuery(word);
    };
    chDiv.appendChild(el);
  });

  const inputEl = document.getElementById('q');
  inputEl.addEventListener('keydown', e => { if (e.key === 'Enter') searchNow(); });
  inputEl.addEventListener('input', () => {
    if (debounceTimer) clearTimeout(debounceTimer);
    debounceTimer = setTimeout(() => {
      const q = inputEl.value.trim();
      searchQuery(q || 'navigation', !q);
    }, 280);
  });

  function searchNow() {
    if (debounceTimer) clearTimeout(debounceTimer);
    const q = inputEl.value.trim();
    searchQuery(q || 'navigation', !q);
  }

  function searchQuery(q, isDefault) {
    searchSeq += 1;
    const seq = searchSeq;
    document.getElementById('status').textContent = isDefault
      ? 'Recommended icons · start typing to search'
      : 'Loading icons for "' + q + '"...';
    IconBridge.searchIcons(q, activeColor, seq);
  }

  function tintSvg(svg, color) {
    let s = svg.replace(/currentColor/g, color);
    if (!/width="/.test(s)) s = s.replace('<svg', '<svg width="192" height="192"');
    else s = s.replace(/width="[^"]*"/, 'width="192"').replace(/height="[^"]*"/, 'height="192"');
    return s;
  }

  window.onIconsLoaded = function(list, seq) {
    if (seq && seq !== searchSeq) return;
    loaded = list || [];
    const typed = inputEl.value.trim();
    document.getElementById('status').textContent = loaded.length
      ? (typed ? loaded.length + ' icons for "' + typed + '" · Tap to apply' : 'Recommended icons · Tap to apply')
      : 'No icons found — try another word';
    render(loaded);
  };

  window.onSearchError = function(msg, seq) {
    if (seq && seq !== searchSeq) return;
    document.getElementById('status').textContent = msg;
  };

  function render(icons) {
    const grid = document.getElementById('grid');
    grid.innerHTML = '';
    icons.forEach(item => {
      const card = document.createElement('div');
      card.className = 'card';
      const label = item.id.includes(':') ? item.id.split(':')[1] : item.id;
      const box = document.createElement('div');
      box.className = 'icon-box';
      box.innerHTML = item.svg.replace(/currentColor/g, activeColor);
      const sm = document.createElement('small');
      sm.textContent = label;
      card.appendChild(box);
      card.appendChild(sm);
      card.onclick = () => pick(item.id, item.svg);
      grid.appendChild(card);
    });
  }

  function pick(id, rawSvg) {
    document.getElementById('status').textContent = 'Rendering ' + id + '...';
    const tinted = tintSvg(rawSvg, activeColor);
    const dataUri = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(tinted);
    const img = new Image();
    img.onload = () => {
      const cv = document.createElement('canvas');
      cv.width = 192; cv.height = 192;
      const ctx = cv.getContext('2d');
      ctx.clearRect(0, 0, 192, 192);
      ctx.drawImage(img, 0, 0, 192, 192);
      IconBridge.saveIconPng(id, cv.toDataURL('image/png'));
    };
    img.onerror = () => {
      document.getElementById('status').textContent = 'Could not render icon';
    };
    img.src = dataUri;
  }

  searchQuery('navigation', true);
</script>
</body></html>"""
    }
}
