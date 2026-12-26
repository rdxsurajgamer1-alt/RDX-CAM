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
