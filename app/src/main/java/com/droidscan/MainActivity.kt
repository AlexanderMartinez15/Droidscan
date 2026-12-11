package com.droidscan

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.droidscan.i18n.Lang
import com.droidscan.i18n.LocalLang
import com.droidscan.i18n.tr
import com.droidscan.ui.AppViewModel
import com.droidscan.ui.screens.*
import com.droidscan.ui.theme.Bg
import com.droidscan.ui.theme.DroidScanTheme
import com.droidscan.ui.theme.Surface1

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { vm.toast.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() } }
            CompositionLocalProvider(LocalLang provides Lang.resolve(settings.language)) {
                DroidScanTheme {
                    val nav = rememberNavController()
                    val entry by nav.currentBackStackEntryAsState()
                    val route = entry?.destination?.route ?: "home"
                    val top = route in listOf("home", "history", "settings")
                    Scaffold(containerColor = Bg,
                        topBar = { if (!top) TopAppBar(title = { Text("DroidScan") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg)) },
                        bottomBar = { if (top) NavigationBar(containerColor = Surface1) {
                            listOf(Triple("home", Icons.Filled.Home, tr("Inicio", "Home")), Triple("history", Icons.Filled.History, tr("Historial", "History")), Triple("settings", Icons.Filled.Settings, tr("Ajustes", "Settings"))).forEach { (r, ic, n) ->
                                NavigationBarItem(route == r, { nav.navigate(r) { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true } }, { Icon(ic, n) }, label = { Text(n) })
                            } } }
                    ) { pad ->
                        NavHost(nav, "home", Modifier.padding(pad)) {
                            composable("home") { HomeScreen(vm, onStart = { nav.navigate("connection") }, onOpen = { nav.navigate("result/$it") }) }
                            composable("connection") { ConnectionScreen(vm) { id -> nav.navigate("scan/$id") { popUpTo("home") } } }
                            composable("scan/{id}", listOf(navArgument("id") { type = NavType.StringType })) { e -> val id = e.arguments!!.getString("id")!!
                                ScanScreen(vm, id, onResult = { nav.navigate("result/$id") { popUpTo("home") } }, onTests = { nav.navigate("tests/$id") }, onEquipment = { nav.navigate("equipment/${Uri.encode(it)}") }) }
                            composable("result/{id}") { e -> val id = e.arguments!!.getString("id")!!; ResultScreen(vm, id, onTests = { nav.navigate("tests/$id") }, onEquipment = { nav.navigate("equipment/${Uri.encode(it)}") }) }
                            composable("tests/{id}") { e -> PhysicalTestScreen(vm, e.arguments!!.getString("id")!!) }
                            composable("history") { HistoryScreen(vm, onOpen = { nav.navigate("result/$it") }, onCompare = { a, b -> nav.navigate("compare/$a/$b") }, onEquipment = { nav.navigate("equipment/${Uri.encode(it)}") }) }
                            composable("equipment/{key}") { e -> EquipmentScreen(vm, e.arguments!!.getString("key")!!, onOpen = { nav.navigate("result/$it") }, onCompare = { a, b -> nav.navigate("compare/$a/$b") }) }
                            composable("compare/{a}/{b}") { e -> CompareScreen(vm, e.arguments!!.getString("a")!!, e.arguments!!.getString("b")!!) }
                            composable("settings") { SettingsScreen(vm) }
                        }
                    }
                }
            }
        }
    }
}
