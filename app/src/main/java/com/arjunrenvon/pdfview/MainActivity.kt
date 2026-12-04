package com.arjunrenvon.pdfview

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: EditorModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        val transparent = android.graphics.Color.TRANSPARENT
        val initialBars = if (model.state.value.dark) SystemBarStyle.dark(transparent)
            else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(statusBarStyle = initialBars, navigationBarStyle = initialBars)
        PDFBoxResourceLoader.init(applicationContext)
        if (savedInstanceState == null || model.state.value.pdf == null) {
            if (!openIntent(intent)) model.resume()
        }
        setContent { PdfViewApp(model) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openIntent(intent)
    }

    private fun openIntent(intent: Intent): Boolean {
        val uri = intent.data ?: return false
        if (intent.action != Intent.ACTION_VIEW || uri.scheme != "content") return false
        if (model.state.value.pdf?.uri != uri) {
            model.open(uri, intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
        }
        return true
    }
}

internal val Navy = Color(0xFF102444)
internal val Blue = Color(0xFF265DC5)
internal val Red = Color(0xFFE75155)

private val light = lightColorScheme(
    primary = Blue, onPrimary = Color.White, primaryContainer = Color(0xFFDDE9FF),
    onPrimaryContainer = Navy, secondary = Color(0xFF4B607E), secondaryContainer = Color(0xFFE6EEFA),
    onSecondaryContainer = Navy, background = Color(0xFFF3F6FB), onBackground = Navy,
    surface = Color(0xFFFCFDFF), onSurface = Navy, surfaceVariant = Color(0xFFE5EBF5),
    onSurfaceVariant = Color(0xFF465873), outline = Color(0xFF78869C),
    outlineVariant = Color(0xFFD5DEED), surfaceContainer = Color(0xFFEEF2F9),
    surfaceContainerHigh = Color(0xFFE7EDF7),
)
private val dark = darkColorScheme(
    primary = Color(0xFFABC7FF), onPrimary = Color(0xFF082657),
    primaryContainer = Color(0xFF254B85), onPrimaryContainer = Color(0xFFE2EDFF),
    secondary = Color(0xFFB6CAEB), secondaryContainer = Color(0xFF304464),
    onSecondaryContainer = Color(0xFFE1ECFF), background = Color(0xFF101827),
    onBackground = Color(0xFFEDF3FF), surface = Color(0xFF182337),
    onSurface = Color(0xFFEDF3FF), onSurfaceVariant = Color(0xFFBFCEE6),
    outline = Color(0xFF8799B5), outlineVariant = Color(0xFF374963),
    surfaceContainer = Color(0xFF1D2A40), surfaceContainerHigh = Color(0xFF24334B),
)

@Composable
private fun PdfViewApp(model: EditorModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val activity = checkNotNull(LocalActivity.current)
    val snack = remember { SnackbarHostState() }
    var splash by rememberSaveable { mutableStateOf(true) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.open(uri, true)
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) model.save(uri)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.addImage(uri)
    }
    LaunchedEffect(model, activity) {
        model.feedback.collect { event ->
            when (event) {
                is EditorEvent.Message -> launch { snack.showSnackbar(event.text, withDismissAction = true) }
                is EditorEvent.Share -> {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        putExtra(Intent.EXTRA_SUBJECT, event.title)
                        if (event.description.isNotBlank()) putExtra(Intent.EXTRA_TEXT, event.description)
                        clipData = ClipData.newUri(activity.contentResolver, event.title, event.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        Toast.makeText(activity, "PDF is ready to share.", Toast.LENGTH_SHORT).show()
                        activity.startActivity(Intent.createChooser(intent, "Share PDF"))
                    } catch (_: android.content.ActivityNotFoundException) {
                        model.message("No compatible sharing apps are installed.")
                    }
                }
            }
        }
    }
    LaunchedEffect(splash, state.dark) {
        withFrameNanos { }
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = !splash && !state.dark
        bars.isAppearanceLightNavigationBars = !splash && !state.dark
    }
    MaterialTheme(colorScheme = if (state.dark) dark else light) {
        if (splash) {
            BrandSplash { splash = false }
        } else {
            val browse = { open.launch(arrayOf("application/pdf")) }
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snack) },
                contentWindowInsets = WindowInsets.safeDrawing,
            ) { padding ->
                val pdf = state.pdf
                Box(Modifier.fillMaxSize().padding(padding)) {
                    if (pdf == null) {
                        Library(state, browse, { model.open(it, false) }, { settings = true })
                    } else key(pdf) {
                        Reader(
                            document = pdf, state = state, model = model,
                            saveAs = { save.launch(model.saveName()) },
                            pickImage = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        )
                    }
                    state.working?.let { working ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            shadowElevation = 5.dp,
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        ) {
                            Row(Modifier.padding(horizontal = 18.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                Text(working, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            if (settings) SettingsDialog(state, model) { settings = false }
            BackHandler(state.pdf != null) {
                when {
                    state.placement != null || state.selected != null -> model.prepare(null)
                    else -> model.close()
                }
            }
        }
    }
}

@Composable
private fun BrandSplash(onFinished: () -> Unit) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        reveal.animateTo(1f, tween(590, easing = FastOutSlowInEasing))
        delay(260)
        onFinished()
    }
    Box(Modifier.fillMaxSize().background(Navy), contentAlignment = Alignment.Center) {
        Column(
            Modifier.graphicsLayer {
                alpha = reveal.value
                scaleX = .78f + .22f * reveal.value
                scaleY = scaleX
                translationY = (1 - reveal.value) * 22.dp.toPx()
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.brand_mark), null, Modifier.size(130.dp))
            Text("PDFView", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 40.sp,
                letterSpacing = (-1.6).sp)
        }
        Text("Arjunren Von", color = Color(0xFFAEC5ED),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 25.dp)
                .graphicsLayer { alpha = reveal.value })
    }
}
