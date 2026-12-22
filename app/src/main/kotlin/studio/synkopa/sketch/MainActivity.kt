package studio.synkopa.sketch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val model by viewModels<SketchModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent { SketchTheme { App(model) } }
    }

    override fun onStop() { super.onStop(); if (!isChangingConfigurations) model.leave() }

    @Composable
    private fun App(m: SketchModel) {
        val ui by m.ui.collectAsStateWithLifecycle()
        var blocked by remember { mutableStateOf(false) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            // asked and refused for good: only the settings can change it now
            blocked = !ok && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            m.say(if (ok) "Ready. Go on." else "The app needs the microphone to hear you.")
        }
        LaunchedEffect(ui.mic, ui.finding != null) { window.run { if (ui.mic == Mic.RECORDING || ui.finding != null) addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }
        BackHandler(ui.screen != Screen.Capture() || ui.mic == Mic.RECORDING || ui.finding != null) { m.back() }
        Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            when (val s = ui.screen) {
                is Screen.Capture -> {
                    val live by m.live.collectAsStateWithLifecycle()
                    CaptureScreen(ui.mic, live, ui.message, ui.ideas, ui.idea(s.forIdea), blocked, down = {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { blocked = false; m.record(); m.ui.value.mic == Mic.RECORDING }
                        else { ask.launch(Manifest.permission.RECORD_AUDIO); false }
                    }, stop = m::finish, openIdeas = { m.go(Screen.Ideas) }, openSettings = { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) },
                        tempo = ui.tempo, beats = m::beats, setTempo = m::tempo, key = ui.key, keys = ui.keys, finding = ui.finding, setKey = m::key, findKey = {
                            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { blocked = false; m.findKey() } else ask.launch(Manifest.permission.RECORD_AUDIO)
                        })
                }
                is Screen.Open -> ui.idea(s.id)?.let { idea ->
                    IdeaScreen(idea, ui.playing, ui.busy, ui.message, m::position, m::change, { m.source(idea, it) }, m::play, m::stopPlaying, { m.back() }, { m.go(Screen.Capture(idea.id)) }, { m.go(Screen.FixNotes(idea.id)) }, { what -> m.send(idea, what) { startActivity(it) } }, { m.delete(idea.id) })
                }
                is Screen.FixNotes -> ui.idea(s.id)?.let { FixScreen(it, ui.playing, m::position, m::change, m::play, m::stopPlaying) { m.back() } }
                Screen.Ideas -> IdeasScreen(ui.ideas, System.currentTimeMillis(), { m.go(Screen.Open(it)) }) { m.back() }
            }
        }
    }
}
