package pl.strojenie.fortepianow

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import pl.strojenie.fortepianow.ui.MainScreen
import pl.strojenie.fortepianow.ui.TunerViewModel

class MainActivity : ComponentActivity() {

    private val tuner: TunerViewModel by viewModels()
    private var askedForMicrophone = false

    private val microphonePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) tuner.start() else tuner.setMicDenied(true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { MainScreen(tuner) }
    }

    override fun onStart() {
        super.onStart()
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            tuner.start()
        } else if (!askedForMicrophone) {
            askedForMicrophone = true
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            tuner.setMicDenied(true)
        }
    }

    override fun onStop() {
        tuner.stop()
        super.onStop()
    }
}
