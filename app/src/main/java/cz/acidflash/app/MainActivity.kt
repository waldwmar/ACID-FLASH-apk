package cz.acidflash.app

import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.acidflash.app.core.AcidFont
import cz.acidflash.app.core.AcidTheme
import cz.acidflash.app.core.MatrixRain
import cz.acidflash.app.core.Notifications
import cz.acidflash.app.core.Prefs
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.observeTaps
import cz.acidflash.app.core.sectionColor
import cz.acidflash.app.ui.BackupScreen
import cz.acidflash.app.ui.CatalogsScreen
import cz.acidflash.app.ui.ExpertScreen
import cz.acidflash.app.ui.HomeScreen
import cz.acidflash.app.ui.PcScreen
import cz.acidflash.app.ui.ServiceScreen
import cz.acidflash.app.ui.ToolsScreen

class AcidFlashApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // ShizukuProvider jinak při startu automaticky inicializuje Sui
        // (transakce na IActivityManager ještě před UI). Sui nepoužíváme,
        // Shizuku binder chodí přes provider call() jako dřív.
        // attachBaseContext běží před instalací providerů, takže to stihne.
        runCatching {
            rikka.shizuku.ShizukuProvider.disableAutomaticSuiInitialization()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Kanál notifikací nesmí shodit start aplikace.
        runCatching { Notifications.ensureChannel(this) }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AcidTheme { AcidRoot() } }
    }
}

@Composable
fun AcidRoot() {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var section by remember { mutableStateOf(Section.HOME) }
    var rainMode by remember { mutableStateOf(prefs.rainMode) }
    // Odstíny sekcí se posunou jen při kliknutí, žádná automatická animace.
    var hueClicks by remember { mutableIntStateOf(prefs.hueClicks) }
    val phase = hueClicks.toFloat()

    Scaffold(
        modifier = Modifier.observeTaps {
            hueClicks += 1
            prefs.hueClicks = hueClicks
        },
        containerColor = Color(0xFF050807),
        bottomBar = {
            NavigationBar(containerColor = Color(0xF20B120E)) {
                val items = listOf(
                    Section.HOME to Icons.Filled.Home,
                    Section.BACKUP to Icons.Filled.Backup,
                    Section.TOOLS to Icons.Filled.Build,
                    Section.CATALOGS to Icons.Filled.MenuBook,
                    Section.PC to Icons.Filled.Computer,
                    Section.EXPERT to Icons.Filled.Terminal,
                    Section.SERVICE to Icons.Filled.Usb,
                )
                for ((item, icon) in items) {
                    val color = sectionColor(item, phase)
                    NavigationBarItem(
                        selected = section == item,
                        onClick = { section = item },
                        icon = { Icon(icon, contentDescription = item.title) },
                        label = { Text(item.title, fontFamily = AcidFont, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color.Black,
                            selectedTextColor = color,
                            indicatorColor = color,
                            unselectedIconColor = Color(0xFF9FB8AA),
                            unselectedTextColor = Color(0xFF9FB8AA),
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF050807))
                .padding(padding)
        ) {
            MatrixRain(rainMode)
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "ACID",
                        fontFamily = AcidFont,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = sectionColor(section, phase),
                    )
                    Text(
                        " FLASH",
                        fontFamily = AcidFont,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        "  ${section.title}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF9FB8AA),
                    )
                }
                when (section) {
                    Section.HOME -> HomeScreen(phase, rainMode,
                        onRainChange = { rainMode = it; prefs.rainMode = it })
                    Section.BACKUP -> BackupScreen(phase)
                    Section.TOOLS -> ToolsScreen(phase)
                    Section.CATALOGS -> CatalogsScreen(phase)
                    Section.PC -> PcScreen(phase)
                    Section.EXPERT -> ExpertScreen(phase)
                    Section.SERVICE -> ServiceScreen(phase)
                }
            }
        }
    }
}
