@file:androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)

package com.asd.coworker.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.asd.coworker.CoworkerTheme
import com.asd.coworker.app
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Lets agent tools open the camera and wait for what it saw. */
object CameraBroker {
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<String?>>()
    private val ids = AtomicInteger(100)

    suspend fun request(context: Context, mode: String, projectId: Long): String? {
        val id = ids.incrementAndGet()
        val d = CompletableDeferred<String?>()
        pending[id] = d
        context.startActivity(
            Intent(context, CameraActivity::class.java)
                .putExtra(CameraActivity.EXTRA_MODE, mode).putExtra(CameraActivity.EXTRA_PROJECT, projectId)
                .putExtra(CameraActivity.EXTRA_REQUEST, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return try { d.await() } finally { pending.remove(id) }
    }

    fun complete(id: Int, result: String?) { pending.remove(id)?.complete(result) }
}

/**
 * Live camera: SCAN reads barcodes/QR codes continuously (great for stock counts), TEXT reads printed text,
 * PHOTO takes a picture for the AI to look at. Returns to the chat or to an agent tool.
 */
class CameraActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = intent.getIntExtra(EXTRA_REQUEST, -1)
        val projectId = intent.getLongExtra(EXTRA_PROJECT, 0)
        val startMode = intent.getStringExtra(EXTRA_MODE) ?: MODE_SCAN
        setContent {
            CoworkerTheme {
                CameraScreen(
                    startMode = startMode,
                    lockMode = request >= 0,
                    photoFile = { app.files.resolve(projectId, "media/camera_${System.currentTimeMillis()}.jpg").apply { parentFile?.mkdirs() } },
                    photoPath = { f -> f.relativeTo(app.files.root(projectId)).path },
                    onDone = { text, path ->
                        if (request >= 0) CameraBroker.complete(request, path ?: text)
                        else setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_TEXT, text).putExtra(RESULT_PATH, path))
                        finish()
                    },
                    onCancel = {
                        if (request >= 0) CameraBroker.complete(request, null)
                        finish()
                    },
                )
            }
        }
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_PROJECT = "project"
        const val EXTRA_REQUEST = "request"
        const val RESULT_TEXT = "text"
        const val RESULT_PATH = "path"
        const val MODE_SCAN = "scan"
        const val MODE_TEXT = "text"
        const val MODE_PHOTO = "photo"
    }
}

@Composable
private fun CameraScreen(
    startMode: String,
    lockMode: Boolean,
    photoFile: () -> File,
    photoPath: (File) -> String,
    onDone: (String?, String?) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var mode by remember { mutableStateOf(startMode) }
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val codes = remember { mutableStateListOf<String>() }
    var text by remember { mutableStateOf("") }
    var frozenText by remember { mutableStateOf<String?>(null) }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val executor = remember { Executors.newSingleThreadExecutor() }

    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            val scanner = remember { BarcodeScanning.getClient() }
            val reader = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
            val currentMode by androidx.compose.runtime.rememberUpdatedState(mode)
            AndroidView(
                factory = { ctx ->
                    val view = PreviewView(ctx)
                    val providerFuture = ProcessCameraProvider.getInstance(ctx)
                    providerFuture.addListener({
                        val provider = providerFuture.get()
                        val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                        analysis.setAnalyzer(executor) { proxy ->
                            val media = proxy.image
                            if (media == null) { proxy.close(); return@setAnalyzer }
                            val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
                            when (currentMode) {
                                CameraActivity.MODE_SCAN -> scanner.process(image)
                                    .addOnSuccessListener { list ->
                                        list.mapNotNull { it.rawValue }.forEach { v -> if (v !in codes) codes.add(v) }
                                    }
                                    .addOnCompleteListener { proxy.close() }
                                CameraActivity.MODE_TEXT -> reader.process(image)
                                    .addOnSuccessListener { if (frozenText == null) text = it.text }
                                    .addOnCompleteListener { proxy.close() }
                                else -> proxy.close()
                            }
                        }
                        provider.unbindAll()
                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis, capture)
                    }, ContextCompat.getMainExecutor(ctx))
                    view
                },
                modifier = Modifier.fillMaxSize(),
            )
            DisposableEffect(Unit) { onDispose { executor.shutdown(); scanner.close(); reader.close() } }
        } else {
            Text("Camera permission is needed.", color = Color.White, modifier = Modifier.align(Alignment.Center))
        }

        Row(Modifier.statusBarsPadding().padding(8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel, modifier = Modifier.background(Color.Black.copy(alpha = 0.4f), CircleShape)) {
                Icon(Icons.Filled.Close, "Close", tint = Color.White)
            }
            if (!lockMode) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
                    listOf(CameraActivity.MODE_SCAN to "Barcodes", CameraActivity.MODE_TEXT to "Read text", CameraActivity.MODE_PHOTO to "Photo").forEach { (m, label) ->
                        FilterChip(selected = mode == m, onClick = { mode = m; frozenText = null }, label = { Text(label, color = Color.White) }, modifier = Modifier.padding(horizontal = 3.dp))
                    }
                }
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(20.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (mode) {
                CameraActivity.MODE_SCAN -> {
                    Text(if (codes.isEmpty()) "Point at a barcode or QR code" else "${codes.size} scanned", color = Color.White, fontWeight = FontWeight.Bold)
                    Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                        codes.forEachIndexed { i, c -> Text("${i + 1}. $c", color = Color.White, style = MaterialTheme.typography.bodySmall) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { codes.clear() }, enabled = codes.isNotEmpty()) { Text("Clear", color = Color.White) }
                        Button(onClick = { onDone("Scanned codes:\n" + codes.joinToString("\n"), null) }, enabled = codes.isNotEmpty()) { Text("Use these") }
                    }
                }
                CameraActivity.MODE_TEXT -> {
                    Text(if (frozenText != null) "Captured text" else "Reading text live…", color = Color.White, fontWeight = FontWeight.Bold)
                    Text((frozenText ?: text).take(600).ifBlank { "Point at printed text" }, color = Color.White, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { frozenText = if (frozenText == null) text else null }) { Text(if (frozenText == null) "Freeze" else "Live", color = Color.White) }
                        Button(onClick = { onDone("Text from the camera:\n" + (frozenText ?: text), null) }, enabled = (frozenText ?: text).isNotBlank()) { Text("Use text") }
                    }
                }
                else -> {
                    Text("Take a photo for the AI to look at", color = Color.White)
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        IconButton(
                            onClick = {
                                val f = photoFile()
                                capture.takePicture(
                                    ImageCapture.OutputFileOptions.Builder(f).build(),
                                    ContextCompat.getMainExecutor(context),
                                    object : ImageCapture.OnImageSavedCallback {
                                        override fun onImageSaved(r: ImageCapture.OutputFileResults) = onDone(null, photoPath(f))
                                        override fun onError(e: ImageCaptureException) = onDone("Photo failed: ${e.message}", null)
                                    },
                                )
                            },
                            modifier = Modifier.size(72.dp).background(Color.White, CircleShape),
                        ) { Box(Modifier.size(56.dp).background(Brand.Coral, CircleShape)) }
                    }
                }
            }
        }
    }
}
