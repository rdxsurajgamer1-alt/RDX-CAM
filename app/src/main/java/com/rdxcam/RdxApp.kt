package com.rdxcam

import android.app.Application
import com.rdxcam.processing.PhotoProcessor

class RdxApp : Application() {
    val processor by lazy { PhotoProcessor(this) }

    override fun onCreate() {
        super.onCreate()
        processor.recover()
    }
}
