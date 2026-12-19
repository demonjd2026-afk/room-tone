package dev.roomtone.app

import android.app.Application
import android.content.pm.PackageManager
import android.os.Bundle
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

private const val SPATIAL_DATA = "com.picovr.permission.SPATIAL_DATA"

class LaunchActivity : SpatialLaunchActivity() {
    /** Reading the room needs the user's consent; ask once, when the app opens. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(SPATIAL_DATA) != PackageManager.PERMISSION_GRANTED) {
            Log.i("RoomTone", "app: asking for the spatial data permission")
            requestPermissions(arrayOf(SPATIAL_DATA), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        Log.i("RoomTone", "app: permission answer ${permissions.toList()} -> ${grantResults.toList()}")
    }
}
