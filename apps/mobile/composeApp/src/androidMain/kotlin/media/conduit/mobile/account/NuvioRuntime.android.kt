package media.conduit.mobile.account

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import media.conduit.mobile.foundation.AndroidContextHolder
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

private val nuvioHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}

private val nuvioJson = Json { ignoreUnknownKeys = true; isLenient = true }

private class NuvioJsBridge(
    private val deferred: CompletableDeferred<String>,
) {
    @JavascriptInterface
    fun httpFetch(url: String, method: String, headersJson: String, body: String?): String {
        return runCatching {
            val builder = Request.Builder().url(url)
            val parsedHeaders = runCatching { nuvioJson.parseToJsonElement(headersJson).jsonObject }.getOrNull()
            parsedHeaders?.forEach { (k, v) ->
                v.jsonPrimitive.contentOrNull?.let { builder.header(k, it) }
            }
            val upper = method.uppercase()
            if (upper == "POST" || upper == "PUT" || upper == "PATCH") {
                val contentType = parsedHeaders?.entries
                    ?.firstOrNull { it.key.equals("content-type", ignoreCase = true) }
                    ?.value?.jsonPrimitive?.contentOrNull
                    ?: "application/json"
                builder.method(upper, (body ?: "").toRequestBody(contentType.toMediaTypeOrNull()))
            } else {
                builder.method(upper, null)
            }
            nuvioHttpClient.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val respHeaders = buildJsonObject {
                    for (i in 0 until resp.headers.size) {
                        put(resp.headers.name(i).lowercase(), resp.headers.value(i))
                    }
                }
                buildJsonObject {
                    put("ok", resp.isSuccessful)
                    put("status", resp.code)
                    put("url", resp.request.url.toString())
                    put("headers", respHeaders)
                    put("text", text)
                }.toString()
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("ok", false)
                put("status", 0)
                put("error", err.message ?: "fetch error")
                put("text", "")
            }.toString()
        }
    }

    @JavascriptInterface
    fun finish(resultJson: String) {
        if (!deferred.isCompleted) deferred.complete(resultJson)
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal actual suspend fun executeNuvioScraper(
    scriptCode: String,
    tmdbId: String,
    mediaType: String,
    season: Int?,
    episode: Int?,
): List<StreamItem> {
    val context: Context = AndroidContextHolder.applicationContext
    val deferred = CompletableDeferred<String>()
    val webViewHolder = arrayOfNulls<WebView>(1)

    val rawResult = withTimeoutOrNull(10_000L) {
        withContext(Dispatchers.Main) {
            val wv = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                addJavascriptInterface(NuvioJsBridge(deferred), "__NuvioBridge")
                val argsJson = buildJsonObject {
                    put("tmdbId", tmdbId)
                    put("mediaType", mediaType)
                    if (season != null) put("season", season)
                    if (episode != null) put("episode", episode)
                }.toString()
                val html = buildRunnerHtml(scriptCode, argsJson)
                loadDataWithBaseURL("https://nuvio.local/", html, "text/html", "utf-8", null)
            }
            webViewHolder[0] = wv
            deferred.await()
        }
    }

    withContext(Dispatchers.Main) {
        runCatching { webViewHolder[0]?.destroy() }
    }

    val jsonText = rawResult ?: return emptyList()
    val arr = runCatching { nuvioJson.parseToJsonElement(jsonText).jsonArray }.getOrNull() ?: return emptyList()
    return arr.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val url = obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val quality = obj["quality"]?.jsonPrimitive?.contentOrNull
        val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: quality ?: "Nuvio"
        val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: obj["name"]?.jsonPrimitive?.contentOrNull ?: url
        val headersObj = obj["headers"] as? JsonObject
        val requestHeaders = headersObj
            ?.mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to JsonPrimitive(it) } }
            ?.toMap()
            ?.takeIf { it.isNotEmpty() }
        val behaviorHints = requestHeaders?.let { req ->
            StreamBehaviorHints(proxyHeaders = StreamProxyHeaders(request = req))
        }
        StreamItem(
            name = name,
            title = title,
            url = url,
            behaviorHints = behaviorHints,
        )
    }
}

private fun buildRunnerHtml(scriptCode: String, argsJson: String): String {
    val safeScript = scriptCode.replace("</script>", "<\\/script>")
    return """
        <!doctype html>
        <html>
        <head><meta charset="utf-8"></head>
        <body>
        <script>
        (function() {
          const __args = $argsJson;
          window.fetch = function(url, opts) {
            return new Promise(function(resolve) {
              setTimeout(function() {
                try {
                  const o = opts || {};
                  const resStr = __NuvioBridge.httpFetch(
                    String(url),
                    String(o.method || 'GET'),
                    JSON.stringify(o.headers || {}),
                    o.body != null ? (typeof o.body === 'string' ? o.body : JSON.stringify(o.body)) : null
                  );
                  const res = JSON.parse(resStr);
                  const hdrs = res.headers || {};
                  resolve({
                    ok: !!res.ok,
                    status: res.status || 0,
                    statusText: '',
                    url: res.url || String(url),
                    headers: {
                      get: function(k) { return hdrs[String(k).toLowerCase()] || null; },
                      has: function(k) { return Object.prototype.hasOwnProperty.call(hdrs, String(k).toLowerCase()); }
                    },
                    text: function() { return Promise.resolve(res.text || ''); },
                    json: function() {
                      try { return Promise.resolve(JSON.parse(res.text || 'null')); }
                      catch (e) { return Promise.reject(e); }
                    }
                  });
                } catch (e) {
                  resolve({ ok: false, status: 0, url: String(url), headers: { get: () => null, has: () => false }, text: () => Promise.resolve(''), json: () => Promise.resolve(null) });
                }
              }, 0);
            });
          };
          const __axios = function(cfg) {
            const c = typeof cfg === 'string' ? { url: cfg } : (cfg || {});
            return window.fetch(c.url, { method: c.method || 'GET', headers: c.headers, body: c.data })
              .then(function(r) {
                return r.text().then(function(t) {
                  var d = t;
                  try { d = JSON.parse(t); } catch (_) {}
                  return { data: d, status: r.status, headers: r.headers };
                });
              });
          };
          __axios.get = function(url, cfg) { return __axios(Object.assign({}, cfg || {}, { url: url, method: 'GET' })); };
          __axios.post = function(url, data, cfg) { return __axios(Object.assign({}, cfg || {}, { url: url, method: 'POST', data: data })); };
          const __cheerio = {
            load: function(html) {
              const doc = new DOMParser().parseFromString(String(html || ''), 'text/html');
              function wrap(nodes) {
                const arr = Array.from(nodes || []);
                const obj = {
                  length: arr.length,
                  get: function(i) { return i === undefined ? arr : arr[i]; },
                  eq: function(i) { return wrap(arr[i] ? [arr[i]] : []); },
                  first: function() { return wrap(arr.length ? [arr[0]] : []); },
                  last: function() { return wrap(arr.length ? [arr[arr.length - 1]] : []); },
                  find: function(sel) {
                    const out = [];
                    arr.forEach(function(el) { if (el.querySelectorAll) el.querySelectorAll(sel).forEach(function(c) { out.push(c); }); });
                    return wrap(out);
                  },
                  attr: function(name) { return arr[0] && arr[0].getAttribute ? arr[0].getAttribute(name) : undefined; },
                  text: function() { return arr.map(function(el) { return el.textContent || ''; }).join(''); },
                  html: function() { return arr[0] ? arr[0].innerHTML : ''; },
                  each: function(fn) { arr.forEach(function(el, idx) { fn.call(el, idx, el); }); return obj; },
                  map: function(fn) { return { get: function() { return arr.map(function(el, idx) { return fn.call(el, idx, el); }); } }; },
                  toArray: function() { return arr; }
                };
                return obj;
              }
              return function(sel) {
                if (typeof sel === 'string') return wrap(doc.querySelectorAll(sel));
                if (sel && sel.nodeType) return wrap([sel]);
                return wrap([]);
              };
            }
          };
          window.require = function(mod) {
            const m = String(mod || '').toLowerCase();
            if (m === 'axios') return __axios;
            if (m === 'node-fetch') return window.fetch;
            if (m === 'cheerio') return __cheerio;
            return {};
          };
          const module = { exports: {} };
          const exports = module.exports;
          try {
            $safeScript
            const fn = typeof module.exports === 'function'
              ? module.exports
              : (module.exports && typeof module.exports.getStreams === 'function'
                  ? module.exports.getStreams
                  : (typeof exports.getStreams === 'function'
                      ? exports.getStreams
                      : (typeof getStreams === 'function' ? getStreams : null)));
            if (!fn) {
              __NuvioBridge.finish('[]');
              return;
            }
            Promise.resolve(fn(__args.tmdbId, __args.mediaType, __args.season, __args.episode))
              .then(function(out) {
                const list = Array.isArray(out) ? out : (out && Array.isArray(out.streams) ? out.streams : []);
                __NuvioBridge.finish(JSON.stringify(list));
              })
              .catch(function() { __NuvioBridge.finish('[]'); });
          } catch (e) {
            __NuvioBridge.finish('[]');
          }
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
