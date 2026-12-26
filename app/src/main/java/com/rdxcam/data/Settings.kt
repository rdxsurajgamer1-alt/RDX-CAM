package com.rdxcam.data

import android.content.Context

class Settings(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("rdx", Context.MODE_PRIVATE)

    var aiEnabled: Boolean
        get() = p.getBoolean("ai", true)
        set(v) = p.edit().putBoolean("ai", v).apply()
    var saveOriginal: Boolean
        get() = p.getBoolean("orig", true)
        set(v) = p.edit().putBoolean("orig", v).apply()
    /** 0..100 */
    var blurStrength: Int
        get() = p.getInt("blur", 55)
        set(v) = p.edit().putInt("blur", v).apply()
    /** 0..100 sliders for the enhanced photo. */
    var hd: Int
        get() = p.getInt("hd", 70)
        set(v) = p.edit().putInt("hd", v).apply()
    var smooth: Int
        get() = p.getInt("smooth", 30)
        set(v) = p.edit().putInt("smooth", v).apply()
    var brightness: Int
        get() = p.getInt("bright", 25)
        set(v) = p.edit().putInt("bright", v).apply()
    /** true: selfie saved like the mirror-style preview. false: preview and photo not mirrored. */
    var noise: Int
        get() = p.getInt("noise", 50)
        set(v) = p.edit().putInt("noise", v).apply()
    /** The app chooses every value itself and runs the restoration network. */
    var autoAi: Boolean
        get() = p.getBoolean("auto", true)
        set(v) = p.edit().putBoolean("auto", v).apply()
    /** Saved Color Mix and Color Grading values, used by COLOR mode. */
    var colorRecipe: String
        get() = p.getString("color", "") ?: ""
        set(v) = p.edit().putString("color", v).apply()
    var mirrorSelfie: Boolean
        get() = p.getBoolean("mirror", true)
        set(v) = p.edit().putBoolean("mirror", v).apply()
    var jpegQuality: Int
        get() = p.getInt("quality", 95)
        set(v) = p.edit().putInt("quality", v).apply()
    /** Target megapixels, 0 = largest the camera offers. */
    var megapixels: Int
        get() = p.getInt("mp", 0)
        set(v) = p.edit().putInt("mp", v).apply()
    /** ImageCapture.FLASH_MODE_* */
    var flashMode: Int
        get() = p.getInt("flash", 2)
        set(v) = p.edit().putInt("flash", v).apply()
    var strongProcessing: Boolean
        get() = p.getBoolean("strong", false)
        set(v) = p.edit().putBoolean("strong", v).apply()
    var useGpu: Boolean
        get() = p.getBoolean("gpu", true)
        set(v) = p.edit().putBoolean("gpu", v).apply()
}
