package pl.strojenie.fortepianow

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import pl.strojenie.fortepianow.ui.AppRoot
import pl.strojenie.fortepianow.ui.DataViewModel
import pl.strojenie.fortepianow.ui.TuningViewModel

class MainActivity : ComponentActivity() {

    // Te same instancje, których używa AppRoot (wspólny ViewModelStore aktywności).
    private val tuning: TuningViewModel by viewModels()
    private val data: DataViewModel by viewModels()

    private var askedForMicrophone = false

    private val microphonePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            tuning.start()
        } else {
            tuning.setMessage("Bez dostępu do mikrofonu aplikacja nie rozpozna dźwięku (Ustawienia → Aplikacje → Uprawnienia)")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Ekran nie gaśnie w trakcie strojenia.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { AppRoot() }
    }

    override fun onStart() {
        super.onStart()
        // Aplikacja od razu nasłuchuje: bez przycisku START.
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            tuning.start()
        } else if (!askedForMicrophone) {
            askedForMicrophone = true
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onStop() {
        tuning.stop()
        // Dane nie mogą zginąć: do instrumentu w bazie albo do zapisu roboczego sesji.
        val active = data.active.value
        if (active != null) data.saveInstrument(tuning.snapshot(active.instrument)) else tuning.saveScratch()
        super.onStop()
    }
}
