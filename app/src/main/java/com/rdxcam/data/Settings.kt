package com.rdxcam.data

import android.content.Context

class Settings(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("rdx", Context.MODE_PRIVATE)

    private fun bool(key: String, default: Boolean) = p.getBoolean(key, default)
    private fun int(key: String, default: Int) = p.getInt(key, default)
    private fun string(key: String, default: String) = p.getString(key, default) ?: default
    private fun put(key: String, v: Boolean) = p.edit().putBoolean(key, v).apply()
    private fun put(key: String, v: Int) = p.edit().putInt(key, v).apply()
    private fun put(key: String, v: String) = p.edit().putString(key, v).apply()

    var aiEnabled: Boolean
        get() = bool("ai", true)
        set(v) = put("ai", v)
    var saveOriginal: Boolean
        get() = bool("orig", true)
        set(v) = put("orig", v)
    /** 0..100 */
    var blurStrength: Int
        get() = int("blur", 55)
        set(v) = put("blur", v)
    /** Color Mix and Color Grading values for VIDEO mode. */
    var colorRecipe: String
        get() = string("color", "")
        set(v) = put("color", v)
    /** true: selfie saved like the mirror-style preview. false: preview and photo not mirrored. */
    var mirrorSelfie: Boolean
        get() = bool("mirror", true)
        set(v) = put("mirror", v)
    var jpegQuality: Int
        get() = int("quality", 95)
        set(v) = put("quality", v)
    /** Target megapixels, 0 = largest the camera offers. */
    var megapixels: Int
        get() = int("mp", 0)
        set(v) = put("mp", v)
    /** ImageCapture.FLASH_MODE_* */
    var flashMode: Int
        get() = int("flash", 2)
        set(v) = put("flash", v)
    var useGpu: Boolean
        get() = bool("gpu", true)
        set(v) = put("gpu", v)
    /** The user's own Gemini API key. Stays on the phone; never put it in the code. */
    var apiKey: String
        get() = string("apikey", "")
        set(v) = put("apikey", v.trim())

    fun prompt(slot: Int): String = string("prompt$slot", DEFAULT_PROMPTS[slot])
    fun setPrompt(slot: Int, text: String) = put("prompt$slot", text)

    companion object {
        val DEFAULT_PROMPTS = listOf(
            "Apply realistic, professional cinematic colour grading to the original photograph. Create a beautiful deep teal-blue sky with soft white glowing haze and a smooth faded glow near the horizon. Add subtle atmospheric mist over distant mountains, cool teal-blue shadows, natural deep green forest tones, and balanced cinematic contrast. Enhance the overall image quality with crisp details, realistic textures, natural sharpness, and clean lighting. Create a premium cinematic teal and blue colour palette while maintaining realistic colours and natural skin tones. Add soft highlights, controlled shadows, and a professional DSLR photography finish. Preserve the exact facial identity, skin tone, hairstyle, clothing, body proportions, background, objects, and original composition. Do not add unnecessary elements. Avoid excessive saturation, artificial colours, over-sharpening, and unrealistic effects. The final image should look natural, detailed, high-resolution, and professionally colour graded.",
            "Apply this cinematic look: deep dark emerald-green trees and grass, rich muted forest greens, slightly cool teal-green shadows, soft warm-green highlights, strong but natural green sunlight glow, luminous green foliage, soft hazy atmosphere, diffused light rays, creamy highlights, gentle bloom around bright areas, subtle green light spill, dreamy cinematic glow, smooth contrast with preserved shadows. Add strong but realistic shallow depth of field: keep the main subject sharp and clear while heavily softening and blurring the background trees, grass and distant path. Create smooth creamy bokeh with gradual background falloff. Keep the green glow throughout the background and highlights. Photorealistic DSLR look, natural skin and clothing texture, realistic lighting, subtle film grain, no HDR, no oversaturation, no excessive sharpening, no plastic skin, no artificial or AI look, no change to the subject, face or pose.",
            "Clean up the image, enhance sharpness and natural colors, add a soft background blur with smooth bokeh, and apply a subtle warm cinematic tone. Keep the main subject sharp and preserve the original face, composition and realistic details."
        )
    }
}
