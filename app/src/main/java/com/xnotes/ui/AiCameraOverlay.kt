package com.xnotes.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.xnotes.platform.AiImages
import kotlinx.coroutines.launch
import java.io.File

/**
 * Takes a photo for Ask AI with the device's camera app, so autofocus, flash and rotation work
 * everywhere. The camera writes the whole picture to a file: the preview it hands back otherwise is
 * a couple of hundred pixels wide, too small to read a question from.
 */
@Composable
fun AiCameraOverlay(
    onCaptured: (Bitmap) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val photo = remember { File(File(context.cacheDir, "camera").apply { mkdirs() }, "ask-ai-${System.currentTimeMillis()}.jpg") }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (!taken) {
            photo.delete()
            onCancel()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val picture = AiImages.load(photo)
            photo.delete()
            if (picture != null) {
                onCaptured(picture)
            } else {
                Toast.makeText(context, "The photo could not be read", Toast.LENGTH_SHORT).show()
                onCancel()
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photo)) }.onFailure {
            Toast.makeText(context, "No camera app is available", Toast.LENGTH_SHORT).show()
            onCancel()
        }
    }
    BackHandler { onCancel() }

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
