package dev.roomtone.app

import android.app.Application
import android.content.pm.PackageManager
import android.util.Log
import com.pico.spatial.ui.foundation.dsl.launch
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class RoomToneApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.i("RoomTone", "app: spatial data permission granted = " +
            (checkSelfPermission("com.picovr.permission.SPATIAL_DATA") == PackageManager.PERMISSION_GRANTED))
        launch(::mainApp)
    }
}

class LaunchActivity : SpatialLaunchActivity()
