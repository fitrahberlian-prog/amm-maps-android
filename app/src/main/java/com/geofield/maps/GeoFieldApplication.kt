package com.geofield.maps

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class GeoFieldApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
    }
}
