package io.github.hakunm.deepseekharness.ui

import android.view.ViewGroup
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/**
 * 视频播放器组件，使用 Android 原生 VideoView，点击视频切换播放/暂停
 * @param onAspectRatioAvailable 当视频宽高比可用时回调（宽/高）
 */
@Composable
fun VideoPlayerView(
    videoPath: String,
    modifier: Modifier = Modifier,
    onAspectRatioAvailable: (Float) -> Unit = {}
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    var videoView: VideoView? by remember { mutableStateOf(null) }

    Box(
        modifier = modifier
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                videoView?.let { vv ->
                    if (isPlaying) {
                        vv.pause()
                        isPlaying = false
                    } else {
                        vv.start()
                        isPlaying = true
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = {
                VideoView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setOnPreparedListener { mp ->
                        isPlaying = true
                        mp.isLooping = true
                        // 获取视频真实尺寸并回调宽高比
                        val width = mp.videoWidth
                        val height = mp.videoHeight
                        if (width > 0 && height > 0) {
                            onAspectRatioAvailable(width.toFloat() / height.toFloat())
                        }
                    }
                    setOnCompletionListener {
                        isPlaying = false
                    }
                    videoView = this

                    // 验证文件存在并加载
                    val file = File(videoPath)
                    if (file.exists() && file.canRead()) {
                        setVideoPath(videoPath)
                        start()
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        
        // 暂停时显示半透明遮罩和播放按钮
        if (!isPlaying) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.3f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "播放",
                    modifier = Modifier.size(64.dp),
                    tint = Color.White
                )
            }
        }
    }

    DisposableEffect(videoPath) {
        onDispose {
            try {
                videoView?.stopPlayback()
            } catch (_: Exception) {}
        }
    }
}
