package app.limpio

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model by viewModels<MainViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { LimpioTheme { App(model) } }
    }

    override fun onStart() {
        super.onStart()
        Updates.appVisible = true
    }

    override fun onStop() {
        super.onStop()
        Updates.appVisible = false
    }

    override fun onResume() {
        super.onResume()
        model.onResume()
    }
}

@Composable
private fun LimpioTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(model: MainViewModel) {
    var screen by rememberSaveable { mutableStateOf(Screen.INICIO) }
    var days by rememberSaveable { mutableIntStateOf(0) }
    var help by remember { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    BackHandler(enabled = screen != Screen.INICIO) { screen = Screen.INICIO }
    val explorer = model.explorer
    BackHandler(enabled = screen == Screen.ARCHIVOS && (explorer.folder != null || explorer.searchOpen)) { explorer.back() }
    BackHandler(enabled = model.openApp != null) { model.closeApp() }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    if (help) HelpSheet(screen) { help = false }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = screen != Screen.DESLIZAR || drawer.isOpen,
        drawerContent = {
            Menu(model, screen) {
                screen = it
                model.closeApp()
                if (it == Screen.PAPELERA && model.fileAccess) model.loadTrash()
                scope.launch { drawer.close() }
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        val name = model.openApp?.let { pkg -> model.analysis?.apps?.find { it.pkg == pkg }?.label ?: pkg }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (name == null) Icon(painterResource(screen.icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(name ?: screen.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    actions = {
                        if (model.openApp == null) {
                            IconButton(onClick = { help = true }) {
                                Icon(painterResource(R.drawable.ic_info), contentDescription = "Ayuda de esta sección")
                            }
                        }
                    },
                    navigationIcon = {
                        if (model.openApp != null) {
                            IconButton(onClick = model::closeApp) {
                                Icon(painterResource(R.drawable.ic_expand), "Volver", Modifier.rotate(90f))
                            }
                        } else {
                            IconButton(onClick = { scope.launch { drawer.open() } }) {
                                Icon(painterResource(R.drawable.ic_menu), contentDescription = "Abrir menú")
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (model.openApp != null) FilesBar(model, model.appFiles, model::deleteAppFiles)
                else when (screen) {
                    Screen.GRANDES -> FilesBar(model, model.big, model::deleteBig)
                    Screen.PROFUNDA -> FilesBar(model, model.deep, model::deleteDeep)
                    Screen.FOTOS -> FilesBar(model, model.photos.getValue(model.photoKind), model::deletePhotos)
                    Screen.WHATSAPP -> FilesBar(model, model.whatsApp, model::deleteWhatsApp)
                    Screen.DUPLICADOS -> DuplicatesBar(model)
                    Screen.COMPRIMIR -> CompressBar(model)
                    Screen.ARCHIVOS -> ExplorerBar(model)
                    Screen.DESLIZAR -> SwipeBar(model)
                    Screen.APPS -> AppsBar(model, days)
                    Screen.PAPELERA -> TrashBar(model)
                    else -> Unit
                }
            },
        ) { insets ->
            Column(Modifier.padding(insets).fillMaxSize()) {
                (model.progress ?: model.scanProgress)?.let { WaitBar(it, model::stop) }
                val openApp = model.openApp
                val inExplorer = screen == Screen.ARCHIVOS && openApp == null
                key(screen, openApp, if (inExplorer) explorer.folder else null) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = if (inExplorer) explorer.scroll() else rememberLazyListState(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (screen != Screen.CELULAR && !(model.usageAccess && model.fileAccess)) item { MissingPermissions(model) }
                        val safety = screen.safety
                        if (openApp == null && safety != null) item {
                            SafetyNote(safety, screen.brief, screen.worth) { help = true }
                        }
                        if (openApp != null) appDetailScreen(model, openApp)
                        else when (screen) {
                            Screen.INICIO -> homeScreen(model, onBigFiles = { screen = Screen.GRANDES }) { tip ->
                                if (tip.pkg != null) model.openApp(tip.pkg)
                                else {
                                    screen = tip.screen
                                    if (tip.screen == Screen.APPS) days = UNUSED_DAYS
                                    if (tip.screen == Screen.PAPELERA) model.loadTrash()
                                }
                            }
                            Screen.GRANDES -> bigScreen(model)
                            Screen.CELULAR -> item { DeviceScreen(model.shizuku) }
                            Screen.CACHE -> cacheScreen(model)
                            Screen.PROFUNDA -> deepScreen(model)
                            Screen.FOTOS -> photoScreen(model)
                            Screen.HISTORIAL -> historyScreen(model)
                            Screen.AVISOS -> item { AlertsScreen(model) }
                            Screen.ACTUALIZAR -> item { UpdatesScreen(model) }
                            Screen.WHATSAPP -> whatsAppScreen(model)
                            Screen.DUPLICADOS -> duplicatesScreen(model)
                            Screen.COMPRIMIR -> compressScreen(model)
                            Screen.ARCHIVOS -> explorerScreen(model)
                            Screen.DESLIZAR -> swipeScreen(model)
                            Screen.APPS -> appsScreen(model, days, onDays = {
                                days = it
                                model.selectedApps = emptySet()
                            })
                            Screen.PAPELERA -> trashScreen(model)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Menu(model: MainViewModel, current: Screen, onSelect: (Screen) -> Unit) {
    val analysis = model.analysis
    ModalDrawerSheet {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("Limpio", style = MaterialTheme.typography.headlineSmall)
                analysis?.let { Text("${size(it.space.free)} libres de ${size(it.space.total)}") }
            }
            Screen.entries.groupBy { it.section }.forEach { (section, screens) ->
                Text(
                    section,
                    Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                screens.forEach { screen ->
                    val bytes = when (screen) {
                        Screen.CACHE -> analysis?.apps?.sumOf { it.cache }
                        Screen.PAPELERA -> analysis?.trash?.takeIf { it > 0 }
                        else -> null
                    }
                    NavigationDrawerItem(
                        icon = { Icon(painterResource(screen.icon), contentDescription = null) },
                        label = { Text(screen.title) },
                        badge = { bytes?.let { Text(size(it)) } },
                        selected = screen == current,
                        onClick = { onSelect(screen) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MissingPermissions(model: MainViewModel) {
    val context = LocalContext.current
    val app = Uri.fromParts("package", context.packageName, null)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!model.usageAccess) {
            ActionCard("Hace falta el acceso de uso para medir cuánto ocupa cada app y su caché.", "Dar permiso") {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
        if (!model.fileAccess) {
            ActionCard("Hace falta el acceso a los archivos para medirlos y limpiarlos.", "Dar permiso") {
                context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, app))
            }
        }
    }
}
