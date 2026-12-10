package dev.tap.app.ui.components

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.Context
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.tap.app.proximity.FileCategory
import dev.tap.app.proximity.ProximityFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun FilePreviewDialog(file: ProximityFile, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var bitmap by remember(file.uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(file.uri, file.category) {
        if (file.category == FileCategory.PHOTO) {
            bitmap = withContext(Dispatchers.IO) {
                runCatching { decodePreviewBitmap(context, file.uri) }.getOrNull()
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(file.name, color = TapText, maxLines = 1) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 360.dp)
                        .background(TapPanelLight, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    when (file.category) {
                        FileCategory.PHOTO -> bitmap?.let {
                            Image(
                                bitmap = it.asImageBitmap(),
                                contentDescription = "Preview of ${file.name}",
                                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                                contentScale = ContentScale.Fit
                            )
                        } ?: CircularProgressIndicator(color = TapAccent)

                        FileCategory.VIDEO -> AndroidView(
                            factory = { videoContext ->
                                VideoView(videoContext).apply {
                                    setVideoURI(file.uri)
                                    setOnPreparedListener { player ->
                                        player.isLooping = true
                                        start()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(280.dp)
                        )

                        else -> Icon(
                            imageVector = when (file.category) {
                                FileCategory.AUDIO -> Icons.Rounded.AudioFile
                                FileCategory.DOCUMENT -> Icons.Rounded.Description
                                FileCategory.ARCHIVE -> Icons.Rounded.Archive
                                else -> Icons.Rounded.InsertDriveFile
                            },
                            contentDescription = null,
                            tint = TapAccent,
                            modifier = Modifier.size(64.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "${ProximityFile.formatBytes(file.sizeBytes)} • ${file.mimeType}",
                    color = TapMuted,
                    fontSize = 12.sp
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(file.uri, file.mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(Intent.createChooser(intent, "Open with")) }
                },
                colors = ButtonDefaults.buttonColors(containerColor = TapAccent, contentColor = TapInk)
            ) { Text("Open") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close", color = TapMuted) } },
        containerColor = TapPanel
    )
}

private fun decodePreviewBitmap(context: Context, uri: Uri, maxDimension: Int = 1600): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize.coerceAtLeast(1) }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}
