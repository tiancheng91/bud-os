package net.appsvc.bud.device

import android.content.res.AssetManager
import android.media.MediaRecorder
import org.json.JSONObject

/** Build-time defaults only. Explicit parent choices always take precedence. */
internal class DeviceProfile(assets: AssetManager) {
    private val data = JSONObject(assets.open("device.json").bufferedReader().use { it.readText() })
    val id = data.getString("id")
    val immersive = data.getJSONObject("display").getBoolean("immersive")
    val contain = data.getJSONObject("display").getString("fit") == "contain"
    private val keys = data.getJSONObject("keys")
    fun key(code: Int): String = keys.optString(code.toString())

    private val audio = data.getJSONObject("audio")
    val source = when (audio.getString("source")) {
        "voice_recognition" -> MediaRecorder.AudioSource.VOICE_RECOGNITION
        else -> MediaRecorder.AudioSource.MIC
    }
    // 16 kHz, mono, 16-bit PCM is a protocol invariant.
    val bufferBytes = audio.getInt("bufferMs") * 32
    val vadThreshold = audio.getInt("vadPercent") / 100f
    val responseThreshold = audio.getInt("responseThreshold")
    val volumeCap = audio.getInt("volumeCap")

    private val power = data.getJSONObject("power")
    val idleMinutes = power.getInt("idleMinutes")
    val screenMicOnly = power.getBoolean("screenMicOnly")
    val musicSaveMs = power.getLong("musicSaveSeconds") * 1000
    val storySaveMs = power.getLong("storySaveSeconds") * 1000
}
