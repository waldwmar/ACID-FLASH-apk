package cz.acidflash.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.nfc.NfcAdapter
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import cz.acidflash.app.core.DeviceInfo
import cz.acidflash.app.core.RainMode
import cz.acidflash.app.core.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(
    phase: Float,
    rainMode: RainMode,
    onRainChange: (RainMode) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var diag by remember { mutableStateOf("") }
    var touchPoints by remember { mutableStateOf(0) }
    var displayColor by remember { mutableStateOf<Color?>(null) }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        AcidCard(Section.HOME, phase, "Zařízení") {
            if (info.isEmpty()) {
                Text("Načti informace o tomto telefonu.")
            } else {
                info.forEach { (label, value) -> InfoRow(label, value) }
                InfoRow("Teplota CPU", DeviceInfo.cpuTemperature())
            }
            AcidButton(Section.HOME, phase, "Načíst informace") {
                scope.launch { info = withContext(Dispatchers.IO) { DeviceInfo.summary(context) } }
            }
        }

        AcidCard(Section.HOME, phase, "HW diagnostika") {
            Text("Dotyk: přejeď prstem po ploše. Displej: přepínej barvy a hledej mrtvé pixely.")
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .background(displayColor ?: Color(0xFF12241A))
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            touchPoints++
                        }
                    }
            )
            Text("Dotykových událostí: $touchPoints")
            Row {
                listOf(Color.Red, Color.Green, Color.Blue, Color.White, Color.Black).forEach { c ->
                    AcidOutlinedButton("■", onClick = { displayColor = c })
                }
            }
            SensorReadout()
            Row {
                AcidButton(Section.HOME, phase, "Vibrace") {
                    val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        vibrator.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION") vibrator.vibrate(400)
                    }
                    diag = "Vibrace spuštěna."
                }
                AcidButton(Section.HOME, phase, "Reproduktor") {
                    ToneGenerator(AudioManager.STREAM_MUSIC, 80)
                        .startTone(ToneGenerator.TONE_PROP_BEEP, 600)
                    diag = "Tón přehrán."
                }
            }
            AcidButton(Section.HOME, phase, "Zkontrolovat NFC a GPS") {
                val nfc = NfcAdapter.getDefaultAdapter(context)
                val gps = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)
                diag = "NFC: ${if (nfc == null) "není" else if (nfc.isEnabled) "zapnuté" else "vypnuté"}\n" +
                    "GPS: ${if (gps) "ano" else "ne"}"
            }
            if (diag.isNotEmpty()) Text(diag)
        }

        AcidCard(Section.HOME, phase, "Vzhled") {
            Text("Matrix rain pozadí:")
            Row {
                AcidOutlinedButton("Animované", onClick = { onRainChange(RainMode.ANIMATED) })
                AcidOutlinedButton("Nehybné", onClick = { onRainChange(RainMode.STATIC) })
                AcidOutlinedButton("Vypnuto", onClick = { onRainChange(RainMode.OFF) })
            }
            Text("Aktuální pozadí: ${rainMode.name}")
            Text("Barvy sekcí se posunou o krok při každém kliknutí v aplikaci.")
        }
    }
}

@Composable
private fun SensorReadout() {
    val context = LocalContext.current
    var text by remember { mutableStateOf("Senzory: čekám na data…") }
    DisposableEffect(Unit) {
        // Senzory jsou jen diagnostika – jejich selhání nesmí shodit start.
        val manager = runCatching {
            context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        }.getOrNull()
        if (manager == null) {
            text = "Senzory: nejsou dostupné."
            return@DisposableEffect onDispose { }
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val name = when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> "Akcelerometr"
                    Sensor.TYPE_LIGHT -> "Světlo"
                    Sensor.TYPE_PROXIMITY -> "Přiblížení"
                    else -> event.sensor.name
                }
                text = "$name: " + event.values.joinToString(" / ") { "%.2f".format(it) }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY).forEach { type ->
            runCatching {
                manager.getDefaultSensor(type)?.let {
                    manager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
                }
            }
        }
        onDispose { runCatching { manager.unregisterListener(listener) } }
    }
    Text(text)
}

/** Pomocník pro oprávnění používaný na více obrazovkách. */
@Composable
fun rememberPermissionLauncher(onResult: (Boolean) -> Unit) =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        onResult(result.values.all { it })
    }

fun hasPermissions(context: Context, vararg permissions: String): Boolean =
    permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

val BACKUP_PERMISSIONS = arrayOf(
    Manifest.permission.READ_CONTACTS,
    Manifest.permission.READ_SMS,
    Manifest.permission.READ_CALL_LOG,
)
