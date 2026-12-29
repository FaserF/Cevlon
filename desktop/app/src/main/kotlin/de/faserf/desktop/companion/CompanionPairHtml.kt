// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.companion

import com.sun.net.httpserver.HttpExchange
import org.json.JSONObject

internal fun handleLocalPairRequest(
    ex: HttpExchange,
    method: String,
    path: String,
    deviceName: String,
    activePin: String,
    onProvision: (JSONObject) -> Unit,
    onRotatePin: () -> Unit,
): Boolean {
    if (method == "GET" && path == "/pair") {
        val html = buildLocalPairHtml(deviceName, activePin).toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "text/html; charset=utf-8")
        ex.sendResponseHeaders(200, html.size.toLong())
        ex.responseBody.use { it.write(html) }
        return true
    }
    if (method == "POST" && path == "/api/pair/provision") {
        val raw = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val body = if (raw.isBlank()) JSONObject() else runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        val code = body.optString("code", body.optString("pin")).trim()
        val ok = CompanionWsRouter.constantTimeEquals(activePin, code)
        val resp = if (ok) {
            onProvision(body)
            onRotatePin()
            JSONObject().put("ok", true)
        } else {
            JSONObject().put("ok", false).put("error", "Invalid pairing code")
        }
        val bytes = resp.toString().toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(if (ok) 200 else 401, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
        return true
    }
    return false
}

/** Self-contained mobile-responsive HTML provisioning form served at `GET /pair` on `:8765`. */
internal fun buildLocalPairHtml(deviceName: String, activePin: String): String {
    val safeName = deviceName
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
    val safePin = activePin.filter { it.isLetterOrDigit() }
    return """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Set up $safeName</title>
<style>
  body{margin:0;background:#070b14;color:#eef4ff;font-family:system-ui,-apple-system,sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;padding:16px}
  .card{width:100%;max-width:420px;background:#111a2c;border:1px solid #24334d;border-radius:20px;padding:24px;box-sizing:border-box}
  h1{margin:0 0 6px;font-size:20px}p{margin:0 0 18px;font-size:13px;color:#9eb0ca}
  label{display:block;font-size:12px;color:#9eb0ca;margin:10px 0 4px}
  input,select{width:100%;box-sizing:border-box;border-radius:10px;border:1px solid #2d4060;background:#0a111f;color:#fff;padding:10px 12px;font-size:14px}
  button{margin-top:18px;width:100%;border:0;border-radius:999px;background:#7cb7ff;color:#06101f;font-weight:700;padding:12px;font-size:15px;cursor:pointer}
  #status{margin-top:12px;font-size:13px;text-align:center}
</style></head><body><div class="card">
<h1>Set up $safeName</h1><p>Zero-touch phone provisioning &amp; mode selection.</p>
<form id="f">
  <label>Pairing Code</label><input id="code" value="$safePin" required>
  <label>TV Mode</label>
  <select id="mode">
    <option value="cast_only" selected>Cast-Only (Chromecast Ambient)</option>
    <option value="full_tv">Full TV Launcher</option>
  </select>
  <label>Cevlon Hub URL (optional)</label><input id="hubUrl" placeholder="http://192.168.1.x:8198">
  <label>Home Assistant URL (optional)</label><input id="haUrl" placeholder="http://homeassistant.local:8123">
  <label>Home Assistant Token (optional)</label><input id="haToken" type="password" placeholder="Long-lived access token">
  <button type="submit">Save &amp; Start TV</button>
</form><div id="status"></div></div>
<script>
document.getElementById('f').addEventListener('submit',async(e)=>{
  e.preventDefault();
  const s=document.getElementById('status');s.textContent='Provisioning…';
  try{
    const r=await fetch('/api/pair/provision',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({
      code:document.getElementById('code').value.trim(),
      operating_mode:document.getElementById('mode').value,
      hub_url:document.getElementById('hubUrl').value.trim(),
      ha_url:document.getElementById('haUrl').value.trim(),
      ha_token:document.getElementById('haToken').value.trim()
    })});
    const j=await r.json();
    s.textContent=j.ok?'Done! Your TV is starting…':('Error: '+(j.error||'failed'));
  }catch(err){s.textContent='Connection error: '+err;}
});
</script></body></html>"""
}
