package com.example.ui.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.domain.model.CaptureItem
import com.example.domain.model.OcrStatus
import com.example.ui.components.HighlightedText
import com.example.ui.components.MonoBadge
import com.example.util.PermissionHelper
import java.io.File
import kotlin.math.roundToInt

@Composable
fun EditorScreen(
    capture: CaptureItem?,
    isOcrRunning: Boolean,
    ocrProgress: Float,
    isCroppingBusy: Boolean,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onApplyCrop: (Float, Float) -> Unit,
    onSaveToGallery: () -> Unit,
    onShareImage: () -> Unit,
    onShareText: (String) -> Unit,
    onRunOcr: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (capture == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
        return
    }

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Preview, 1 = OCR Text
    var isCropMode by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember(capture.title) { mutableStateOf(capture.title) }

    var cropTopFrac by remember { mutableFloatStateOf(0.05f) }
    var cropBottomFrac by remember { mutableFloatStateOf(0.95f) }

    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("editor_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = capture.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${capture.width}×${capture.height} · ${capture.frameCount}F · ${PermissionHelper.formatFileSize(capture.fileSizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            IconButton(
                onClick = {
                    renameText = capture.title
                    showRenameDialog = true
                },
                modifier = Modifier.testTag("editor_rename_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.cd_rename),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { showDeleteDialog = true },
                modifier = Modifier.testTag("editor_delete_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.editor_action_delete),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }

        // Segmented Preview / OCR Text switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SegmentTabButton(
                label = stringResource(R.string.editor_tab_preview),
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                modifier = Modifier
                    .weight(1f)
                    .testTag("editor_tab_preview")
            )
            SegmentTabButton(
                label = if (capture.ocrBlocks.isNotEmpty()) {
                    "${stringResource(R.string.editor_tab_text)} (${capture.ocrBlocks.size})"
                } else {
                    stringResource(R.string.editor_tab_text)
                },
                selected = selectedTab == 1,
                onClick = {
                    selectedTab = 1
                    isCropMode = false
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("editor_tab_ocr")
            )
        }

        // Main Workspace
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (selectedTab == 0) {
                if (isCropMode) {
                    CropOverlayViewer(
                        capture = capture,
                        cropTopFrac = cropTopFrac,
                        cropBottomFrac = cropBottomFrac,
                        onCropTopChange = { cropTopFrac = it },
                        onCropBottomChange = { cropBottomFrac = it }
                    )
                } else {
                    ZoomableImageViewer(capture = capture)
                }
            } else {
                OcrTextPanel(
                    capture = capture,
                    isOcrRunning = isOcrRunning,
                    ocrProgress = ocrProgress,
                    onRunOcr = onRunOcr,
                    onCopyText = { text ->
                        copyToClipboard(context, text)
                        Toast.makeText(
                            context,
                            context.getString(R.string.editor_copied_toast),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onShareText = { onShareText(it) }
                )
            }
        }

        // Bottom Toolbar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                if (isCropMode && selectedTab == 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = { isCropMode = false },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.editor_cancel))
                        }
                        Button(
                            onClick = {
                                onApplyCrop(cropTopFrac, cropBottomFrac)
                                isCropMode = false
                            },
                            enabled = !isCroppingBusy,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("apply_crop_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            if (isCroppingBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.editor_action_apply_crop))
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EditorToolbarAction(
                            icon = Icons.Rounded.Crop,
                            label = stringResource(R.string.editor_action_crop),
                            onClick = {
                                selectedTab = 0
                                cropTopFrac = 0.05f
                                cropBottomFrac = 0.95f
                                isCropMode = true
                            },
                            testTag = "editor_crop_button"
                        )
                        EditorToolbarAction(
                            icon = Icons.Rounded.DocumentScanner,
                            label = stringResource(R.string.editor_tab_text),
                            onClick = {
                                selectedTab = 1
                                if (capture.ocrStatus == OcrStatus.NONE && !isOcrRunning) {
                                    onRunOcr()
                                }
                            },
                            highlighted = capture.ocrStatus == OcrStatus.DONE && capture.ocrText.isNotBlank(),
                            testTag = "editor_ocr_button"
                        )
                        EditorToolbarAction(
                            icon = Icons.Rounded.Download,
                            label = stringResource(R.string.editor_action_save),
                            onClick = onSaveToGallery,
                            testTag = "editor_save_button"
                        )
                        EditorToolbarAction(
                            icon = Icons.Rounded.Share,
                            label = stringResource(R.string.editor_action_share),
                            onClick = onShareImage,
                            testTag = "editor_share_button"
                        )
                    }
                }
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.editor_delete_title)) },
            text = { Text(stringResource(R.string.editor_delete_desc)) },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteDialog = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.editor_action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.editor_cancel))
                }
            }
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text(stringResource(R.string.editor_rename_title)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRenameDialog = false
                        onRename(renameText)
                    }
                ) {
                    Text(stringResource(R.string.editor_rename_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text(stringResource(R.string.editor_cancel))
                }
            }
        )
    }
}

@Composable
private fun ZoomableImageViewer(capture: CaptureItem) {
    var scale by remember(capture.id) { mutableFloatStateOf(1f) }
    var offset by remember(capture.id) { mutableStateOf(Offset.Zero) }
    val context = LocalContext.current

    // Cache-busting key ensures cropped updates immediately reload
    val imageRequest = remember(capture.filePath, capture.fileSizeBytes, capture.height) {
        ImageRequest.Builder(context)
            .data(File(capture.filePath))
            .memoryCacheKey("${capture.filePath}_${capture.fileSizeBytes}_${capture.height}")
            .diskCacheKey("${capture.filePath}_${capture.fileSizeBytes}_${capture.height}")
            .crossfade(true)
            .build()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.4f
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 6f)
                    scale = newScale
                    offset = if (newScale > 1.01f) {
                        Offset(
                            x = (offset.x + pan.x).coerceIn(-1200f * newScale, 1200f * newScale),
                            y = (offset.y + pan.y).coerceIn(-2400f * newScale, 2400f * newScale)
                        )
                    } else {
                        Offset.Zero
                    }
                }
            }
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = stringResource(R.string.cd_stitched_preview),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        )

        // Subtle floating zoom pill
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(14.dp),
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            onClick = {
                if (scale > 1.2f) {
                    scale = 1f
                    offset = Offset.Zero
                } else {
                    scale = 2.2f
                }
            }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ZoomIn,
                    contentDescription = stringResource(R.string.cd_zoom_toggle),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "${String.format("%.1f", scale)}×",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun CropOverlayViewer(
    capture: CaptureItem,
    cropTopFrac: Float,
    cropBottomFrac: Float,
    onCropTopChange: (Float) -> Unit,
    onCropBottomChange: (Float) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scrimColor = Color.Black.copy(alpha = 0.62f)
    val railColor = MaterialTheme.colorScheme.primary

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 24.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        val boxHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(100f)

        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(File(capture.filePath))
                    .memoryCacheKey("${capture.filePath}_${capture.fileSizeBytes}_${capture.height}")
                    .build(),
                contentDescription = stringResource(R.string.cd_stitched_preview),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )

            // Top masked scrim
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { (cropTopFrac * boxHeightPx).toDp() })
                    .align(Alignment.TopCenter)
                    .background(scrimColor)
            )

            // Bottom masked scrim
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { ((1f - cropBottomFrac) * boxHeightPx).toDp() })
                    .align(Alignment.BottomCenter)
                    .background(scrimColor)
            )

            // Draggable top rail
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .offset {
                        IntOffset(0, (cropTopFrac * boxHeightPx).roundToInt() - with(density) { 24.dp.roundToPx() })
                    }
                    .pointerInput(boxHeightPx, cropBottomFrac) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            val next = (cropTopFrac + dragAmount / boxHeightPx)
                                .coerceIn(0f, (cropBottomFrac - 0.08f).coerceAtLeast(0.05f))
                            onCropTopChange(next)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(railColor)
                )
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(railColor)
                )
            }

            // Draggable bottom rail
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .offset {
                        IntOffset(0, (cropBottomFrac * boxHeightPx).roundToInt() - with(density) { 24.dp.roundToPx() })
                    }
                    .pointerInput(boxHeightPx, cropTopFrac) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            val next = (cropBottomFrac + dragAmount / boxHeightPx)
                                .coerceIn((cropTopFrac + 0.08f).coerceAtMost(0.95f), 1f)
                            onCropBottomChange(next)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(railColor)
                )
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(railColor)
                )
            }

            // Live pixel range pill
            val startPx = (cropTopFrac * capture.height).roundToInt()
            val endPx = (cropBottomFrac * capture.height).roundToInt()
            MonoBadge(
                text = "KEEP Y: $startPx → ${endPx}px",
                containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
                contentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun OcrTextPanel(
    capture: CaptureItem,
    isOcrRunning: Boolean,
    ocrProgress: Float,
    onRunOcr: () -> Unit,
    onCopyText: (String) -> Unit,
    onShareText: (String) -> Unit
) {
    var localQuery by remember { mutableStateOf("") }

    val matchingBlocks = remember(capture.ocrBlocks, localQuery) {
        val q = localQuery.trim()
        if (q.isEmpty()) capture.ocrBlocks
        else capture.ocrBlocks.filter { it.text.contains(q, ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        // Action row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = onRunOcr,
                enabled = !isOcrRunning,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("run_ocr_button")
            ) {
                Icon(
                    imageVector = if (capture.ocrStatus == OcrStatus.DONE) Icons.Rounded.Refresh
                    else Icons.Rounded.DocumentScanner,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (capture.ocrStatus == OcrStatus.DONE) {
                        stringResource(R.string.editor_action_rerun_ocr)
                    } else {
                        stringResource(R.string.editor_action_run_ocr)
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }

            if (capture.ocrText.isNotBlank()) {
                FilledTonalButton(
                    onClick = { onCopyText(capture.ocrText) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("copy_all_ocr_button")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.editor_action_copy_all))
                }
                IconButton(
                    onClick = { onShareText(capture.ocrText) },
                    modifier = Modifier.testTag("share_ocr_text_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = stringResource(R.string.editor_action_share_text),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        if (isOcrRunning) {
            Spacer(modifier = Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Scanning screenshot blocks offline (ML Kit)… ${(ocrProgress * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                LinearProgressIndicator(
                    progress = { ocrProgress.coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (capture.ocrBlocks.isNotEmpty()) {
            OutlinedTextField(
                value = localQuery,
                onValueChange = { localQuery = it },
                placeholder = {
                    Text(
                        text = stringResource(R.string.editor_ocr_search_hint),
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                },
                trailingIcon = {
                    if (localQuery.isNotEmpty()) {
                        IconButton(onClick = { localQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_clear_search))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("editor_ocr_search_input")
            )
            if (localQuery.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${matchingBlocks.size} matching block${if (matchingBlocks.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                modifier = Modifier.weight(1f)
            ) {
                itemsIndexed(matchingBlocks) { index, block ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "BLOCK ${(index + 1).toString().padStart(2, '0')}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                HighlightedText(
                                    text = block.text,
                                    query = localQuery,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(
                                onClick = { onCopyText(block.text) },
                                modifier = Modifier.testTag("copy_block_$index")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = stringResource(R.string.cd_copy_block),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else if (!isOcrRunning) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (capture.ocrStatus == OcrStatus.DONE) {
                        stringResource(R.string.editor_ocr_none_found)
                    } else {
                        stringResource(R.string.editor_ocr_empty)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        }
    }
}

@Composable
private fun SegmentTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun EditorToolbarAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
    highlighted: Boolean = false
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        modifier = Modifier
            .height(54.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (highlighted) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
                if (highlighted) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .align(Alignment.TopEnd)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (highlighted) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("ScrollSnap OCR", text))
}
