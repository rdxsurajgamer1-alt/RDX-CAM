package com.rdxcam.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.rdxcam.data.PhotoStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AiState(val busy: Boolean = false, val message: String = "", val result: Uri? = null)

/**
 * Prompt based image editing with Google's Gemini API. This is the only code that sends a photo
 * off the phone, and it runs only when the user presses the button.
 */
class AiPhoto(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AiState())
    val state = _state.asStateFlow()

    fun generate(source: Uri, shotId: String, prompt: String, key: String) {
        if (_state.value.busy) return
        _state.value = AiState(busy = true, message = "Creating your photo. This can take a minute…")
        scope.launch {
            _state.value = try {
                val image = request(key, "$prompt $KEEP_FACE", upload(source))
                val name = "${shotId}_A${System.currentTimeMillis()}${PhotoStore.ENHANCED}"
                val jpeg = android.graphics.BitmapFactory.decodeByteArray(image, 0, image.size)
                    ?: error("The reply was not an image.")
                val uri = PhotoStore(context).insert(name) {
                    check(jpeg.compress(Bitmap.CompressFormat.JPEG, 95, it))
                }
                jpeg.recycle()
                AiState(message = "Saved to the gallery.", result = uri)
            } catch (t: Throwable) {
                Log.e("RdxAi", "Generation failed", t)
                AiState(message = "Could not create the photo: ${t.message}")
            }
        }
    }

    /** A copy no larger than 2048 px, which keeps the upload small. */
    private fun upload(source: Uri): ByteArray {
        val bitmap = ImageDecoder.decodeBitmap(
            ImageDecoder.createSource(context.contentResolver, source)
        ) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > 2048) decoder.setTargetSize(
                info.size.width * 2048 / long, info.size.height * 2048 / long
            )
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun request(key: String, prompt: String, jpeg: ByteArray): ByteArray {
        val input = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(
                JSONObject().put("type", "image").put("mime_type", "image/jpeg")
                    .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
            )
        val body = JSONObject().put("model", MODEL).put("store", false).put("input", input)
        val connection = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 30_000
            connection.readTimeout = 180_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("x-goog-api-key", key)
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val ok = connection.responseCode in 200..299
            val text = (if (ok) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (!ok) {
                val reason = runCatching {
                    JSONObject(text).getJSONObject("error").getString("message")
                }.getOrDefault("HTTP ${connection.responseCode}")
                error(reason)
            }
            val data = findImage(JSONObject(text)) ?: error("No image in the reply. Try another prompt.")
            return Base64.decode(data, Base64.DEFAULT)
        } finally {
            connection.disconnect()
        }
    }

    private fun findImage(reply: JSONObject): String? {
        val steps = reply.optJSONArray("steps")
        if (steps != null) for (i in steps.length() - 1 downTo 0) {
            val step = steps.getJSONObject(i)
            if (step.optString("type") != "model_output") continue
            val content = step.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.getJSONObject(j)
                if (part.optString("type") == "image") return part.optString("data").ifEmpty { null }
            }
        }
        return reply.optJSONObject("output_image")?.optString("data")?.ifEmpty { null }
    }

    private companion object {
        const val MODEL = "gemini-nano-banana-2.1"
        const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/interactions"
        const val KEEP_FACE = "Keep the person's face and identity exactly the same."
    }
}
