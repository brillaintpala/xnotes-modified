package com.xnotes.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.xnotes.platform.AiImages
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class CameraMode { ASK, IN_APP, EXTERNAL }

/**
 * The camera behind "Ask AI" and photo insertions. It shoots in-app — the preview and shutter of
 * [InAppCameraView], built on Open Camera's capture path — and only falls back to the device's own
 * camera app when the camera permission is refused or the camera cannot be opened. [onCaptured]
 * receives the picture at most 2048px on its long side, as [AiImages] sends it.
 */
@Composable
fun AiCameraOverlay(
    onCaptured: (Bitmap) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val photo = remember {
        File(File(context.cacheDir, "camera").apply { mkdirs() }, "ask-ai-${System.currentTimeMillis()}.jpg")
    }

    var mode by remember {
        mutableStateOf(
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                CameraMode.IN_APP
            } else {
                CameraMode.ASK
            },
        )
    }

    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        mode = if (granted) CameraMode.IN_APP else CameraMode.ASK
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (!taken) {
            photo.delete()
            onCancel()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val picture = withContext(Dispatchers.IO) {
                AiImages.load(photo).also { photo.delete() }
            }
            if (picture != null) {
                onCaptured(picture)
            } else {
                android.widget.Toast.makeText(context, "The photo could not be read", android.widget.Toast.LENGTH_SHORT).show()
                onCancel()
            }
        }
    }

    fun goExternal() {
        // The EXTERNAL branch launches the device camera when it composes.
        mode = CameraMode.EXTERNAL
    }

    when (mode) {
        CameraMode.IN_APP -> InAppCameraView(
            onCaptured = { bmp ->
                scope.launch {
                    val fitted = withContext(Dispatchers.IO) { AiImages.fit(bmp) }
                    onCaptured(fitted)
                }
            },
            onUnavailable = { goExternal() },
            onCancel = onCancel,
        )
        CameraMode.EXTERNAL -> {
            // The device camera app has the screen; this card sits under it until the photo returns.
            LaunchedEffect(Unit) {
                runCatching {
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photo))
                }.onFailure { onCancel() }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF1A1A1A))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("Opening camera...", color = Color.White, fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onCancel) {
                        Text("Cancel")
                    }
                }
            }
        }
        CameraMode.ASK -> {
            // No camera permission yet: ask for the in-app camera, or hand over to the device's app.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF1A1A1A))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("Camera access", color = Color.White, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Allow the camera to take the photo here, without leaving the app.",
                        color = Color(0xFFB8B8B8),
                        fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = { askPermission.launch(Manifest.permission.CAMERA) }) {
                        Text("Allow camera")
                    }
                    TextButton(onClick = { goExternal() }) {
                        Text("Use the device camera instead", color = Color(0xFFB8B8B8))
                    }
                    TextButton(onClick = onCancel) {
                        Text("Cancel", color = Color(0xFFB8B8B8))
                    }
                }
            }
        }
    }
}
