package io.github.hakunm.deepseekharness.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.hakunm.deepseekharness.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AvatarCropDialog(source: Uri, store: AvatarStore, onCancel: () -> Unit, onSaved: (Uri) -> Unit) {
    var bitmap by remember(source) { mutableStateOf<Bitmap?>(null) }
    var error by remember(source) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var zoom by rememberSaveable(source.toString()) { mutableFloatStateOf(1f) }
    var x by rememberSaveable(source.toString()) { mutableFloatStateOf(0f) }
    var y by rememberSaveable(source.toString()) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(source) {
        try { bitmap = store.decode(source) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    fun geometry() = bitmap!!.let { AvatarCropGeometry(it.width, it.height, zoom, x, y).constrained() }
    fun update(c: AvatarCropGeometry) { zoom = c.zoom; x = c.x; y = c.y }
    val previewLabel = stringResource(R.string.avatar_crop_preview)
    val zoomLabel = stringResource(R.string.avatar_crop_zoom)
    Dialog(onDismissRequest = { if (!saving) onCancel() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        dismissOnBackPress = !saving, dismissOnClickOutside = !saving,
    )) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCancel, enabled = !saving, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.cancel))
                    }
                    Text(stringResource(R.string.avatar_crop_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(enabled = bitmap != null && !saving, onClick = {
                        val image = bitmap ?: return@TextButton
                        val c = geometry()
                        saving = true
                        scope.launch {
                            try { onSaved(store.saveCrop(image, c)) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { error = true }
                            finally { saving = false }
                        }
                    }) { Text(stringResource(R.string.avatar_crop_done)) }
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(R.string.avatar_crop_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val image = bitmap
                    if (image != null) {
                        val imageBitmap = remember(image) { image.asImageBitmap() }
                        val outline = MaterialTheme.colorScheme.primary
                        Canvas(Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f)
                            .semantics { contentDescription = previewLabel }
                            .pointerInput(image, saving) {
                                if (!saving) detectTransformGestures { centroid, pan, factor, _ ->
                                    val side = size.width.toFloat()
                                    if (side > 0) update(geometry().transform(factor, pan.x / side, pan.y / side, centroid.x / side, centroid.y / side))
                                }
                            }) {
                            val c = geometry()
                            clipRect {
                                withTransform({ translate(c.left * size.width, c.top * size.height); scale(c.scale * size.width, c.scale * size.height, Offset.Zero) }) {
                                    drawImage(imageBitmap)
                                }
                            }
                            // Circle is a guide only; the saved image remains exactly square.
                            drawCircle(outline, radius = size.width / 2f - 2.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.ZoomIn, zoomLabel)
                            Slider(value = zoom, onValueChange = { update(geometry().constrained(zoom = it)) },
                                valueRange = 1f..3f, enabled = !saving, modifier = Modifier.weight(1f).semantics { contentDescription = zoomLabel })
                            Text("${(zoom * 100).toInt()}%")
                        }
                    } else if (!error) CircularProgressIndicator()
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (error) Text(stringResource(R.string.avatar_crop_error), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onCancel, enabled = !saving) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
    }
}
