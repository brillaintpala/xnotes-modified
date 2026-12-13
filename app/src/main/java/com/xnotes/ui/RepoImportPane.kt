package com.xnotes.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.platform.GitHubPdfImporter
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Hidden section (opened by tapping "xnotes" 3 times) to pull all PDFs from a GitHub repo. */
@Composable
internal fun RepoImportPane(
    editor: Editor,
    onBack: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var repoInput by remember { mutableStateOf("") }
    var panToken by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = textColor,
        unfocusedTextColor = textColor,
        focusedBorderColor = accentColor,
        unfocusedBorderColor = palette.border.toComposeColor(),
        focusedLabelColor = accentColor,
        unfocusedLabelColor = dimColor,
        cursorColor = accentColor,
    )

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                activeJob?.cancel()
                onBack()
            }) {
                Icon(XnotesIcons.prev, contentDescription = "Back", tint = textColor, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(4.dp))
            Text("GitHub PDF Import", color = textColor, fontWeight = FontWeight.Bold, fontSize = 19.sp)
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    "Enter a GitHub repository and your PAN (Personal Access Token) to pull all PDF files and import them into Xnotes.",
                    color = dimColor,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )

                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it; errorText = null },
                    label = { Text("Repository (owner/repo or URL)") },
                    placeholder = { Text("e.g. username/my-pdfs", color = dimColor) },
                    singleLine = true,
                    enabled = !busy,
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = panToken,
                    onValueChange = { panToken = it; errorText = null },
                    label = { Text("PAN / Personal Access Token (optional for public repos)") },
                    placeholder = { Text("ghp_… or github_pat_…", color = dimColor) },
                    singleLine = true,
                    enabled = !busy,
                    colors = fieldColors,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(
                                XnotesIcons.eye,
                                contentDescription = if (showToken) "Hide token" else "Show token",
                                tint = dimColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (busy) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (progressTotal > 0) {
                            LinearProgressIndicator(
                                progress = { (progressDone.toFloat() / progressTotal.toFloat()).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = accentColor,
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = accentColor,
                            )
                        }
                        statusText?.let {
                            Text(it, color = dimColor, fontSize = 13.sp)
                        }
                    }
                } else {
                    statusText?.let {
                        Text(it, color = accentColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }

                errorText?.let {
                    Text(it, color = palette.danger.toComposeColor(), fontSize = 13.sp)
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (busy) {
                        OutlinedButton(
                            onClick = { activeJob?.cancel() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(46.dp),
                        ) {
                            Text("Cancel", color = textColor)
                        }
                    } else {
                        Button(
                            onClick = {
                                errorText = null
                                statusText = null
                                progressDone = 0
                                progressTotal = 0
                                busy = true
                                activeJob = scope.launch {
                                    try {
                                        val result = GitHubPdfImporter.pullPdfs(
                                            context = context,
                                            repoInput = repoInput,
                                            token = panToken,
                                            onProgress = { done, total, msg ->
                                                progressDone = done
                                                progressTotal = total
                                                statusText = msg
                                            },
                                        )
                                        if (editor.browseRoot == null) {
                                            editor.useInternalStorage()
                                        }
                                        val imports = result.files.map { file ->
                                            PendingImport(
                                                defaultName = file.nameWithoutExtension,
                                                uri = Uri.fromFile(file).toString(),
                                            )
                                        }
                                        editor.requestImports(imports)
                                        busy = false
                                        onBack()
                                    } catch (_: CancellationException) {
                                        busy = false
                                        statusText = "Cancelled."
                                    } catch (e: Exception) {
                                        busy = false
                                        errorText = e.message ?: "Failed to pull PDFs from repository."
                                    }
                                }
                            },
                            enabled = repoInput.isNotBlank(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentColor,
                                contentColor = onAccentColor,
                            ),
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                        ) {
                            Icon(XnotesIcons.importDoc, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Pull & Import PDFs", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
