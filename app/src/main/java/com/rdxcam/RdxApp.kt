package com.rdxcam

import android.app.Application
import com.rdxcam.ai.AiPhoto
import com.rdxcam.processing.PhotoProcessor

class RdxApp : Application() {
    val processor by lazy { PhotoProcessor(this) }
    val ai by lazy { AiPhoto(this) }

    override fun onCreate() {
        super.onCreate()
        processor.recover()
    }
}
