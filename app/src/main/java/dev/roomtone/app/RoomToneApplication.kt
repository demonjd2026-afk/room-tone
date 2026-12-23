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
    /** Reading the room needs the user's consent. It is asked for when they choose to read the room, not before. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = java.lang.ref.WeakReference(this)
    }

    companion object {
        private var current: java.lang.ref.WeakReference<LaunchActivity>? = null
        /** The user's answer to the last prompt: true allowed, false refused, null not answered yet. */
        @Volatile var answer: Boolean? = null
        /** The same for the microphone, which is asked for only when the user wants to check the model with a clap. */
        @Volatile var micAnswer: Boolean? = null

        fun micGranted(context: android.content.Context) =
            context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun askMic(context: android.content.Context): Boolean {
            val activity = (context as? android.app.Activity) ?: current?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
            micAnswer = null
            activity?.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 2) ?: return false
            return true
        }

        fun granted(context: android.content.Context) =
            context.checkSelfPermission(SPATIAL_DATA) == PackageManager.PERMISSION_GRANTED

        /** Shows the system's prompt. False when there is no screen of ours left to ask from. */
        fun ask(context: android.content.Context): Boolean {
            val activity = (context as? android.app.Activity) ?: current?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
            Log.i("RoomTone", "app: asking for the spatial data permission from ${activity?.javaClass?.simpleName}")
            answer = null
            activity?.requestPermissions(arrayOf(SPATIAL_DATA), 1) ?: return false
            return true
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        Log.i("RoomTone", "app: permission answer ${permissions.toList()} -> ${grantResults.toList()}")
        // An empty result means the prompt was interrupted, not that the user refused.
        if (grantResults.isEmpty()) return
        val allowed = grantResults.first() == PackageManager.PERMISSION_GRANTED
        if (requestCode == 2) micAnswer = allowed else answer = allowed
    }
}
