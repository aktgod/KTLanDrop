package com.ktlandrop.companion.reader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ktlandrop.companion.KTLanDropApp
import com.ktlandrop.companion.network.ComicInfoResult
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class ComicReaderActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()

        val endpoint = intent.getStringExtra(EXTRA_ENDPOINT).orEmpty()
        val initialPath = intent.getStringExtra(EXTRA_PATH).orEmpty()
        if (endpoint.isBlank() || initialPath.isBlank()) {
            finish()
            return
        }

        val app = application as KTLanDropApp
        setContent {
            ComicReaderScreen(
                app = app,
                endpoint = endpoint,
                initialPath = initialPath,
                pcId = intent.getStringExtra("pcId").orEmpty(),
                onBack = { finish() }
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    companion object {
        private const val EXTRA_ENDPOINT = "extra_endpoint"
        private const val EXTRA_PATH = "extra_path"

        fun launch(context: Context, endpoint: String, relPath: String, pcId: String) {
            context.startActivity(
                Intent(context, ComicReaderActivity::class.java).apply {
                    putExtra(EXTRA_ENDPOINT, endpoint)
                    putExtra(EXTRA_PATH, relPath)
                    putExtra("pcId", pcId)
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComicReaderScreen(
    app: KTLanDropApp,
    endpoint: String,
    initialPath: String,
    pcId: String,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val shelf = remember { com.ktlandrop.companion.ui.Bookshelf(context, pcId) }
    var chapterRequest by remember { mutableStateOf(0 to initialPath) }
    var positioned by remember { mutableStateOf(false) }
    var comicInfo by remember { mutableStateOf<ComicInfoResult?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var isWebtoonMode by remember { mutableStateOf(true) }
    var showHud by remember { mutableStateOf(false) }
    var showChaptersSheet by remember { mutableStateOf(false) }
    var targetStartPage by remember { mutableIntStateOf(0) }
    var firstLoad by remember { mutableStateOf(true) }

    LaunchedEffect(chapterRequest) {
        positioned = false
        loading = true
        error = null
        try {
            var info = app.apiClient.getComicInfo(endpoint, chapterRequest.second)
            var startPage = 0
            if (firstLoad && info.series.isNotBlank()) {
                firstLoad = false
                val local = shelf.read(info.series)
                isWebtoonMode = local?.optBoolean("webtoon", true) ?: true
                val remote = runCatching { app.apiClient.getComicProgress(endpoint, info.series) }.getOrNull()
                val saved = remote?.takeIf { it.found && it.path.isNotBlank() }
                if (remote != null && remote.mode.isNotBlank()) isWebtoonMode = remote.mode != "page"
                val resumePath = if (remote == null) local?.optString("path") else saved?.path
                if (resumePath != null && (resumePath == info.current || info.chapters.any { it.path == resumePath })) {
                    if (resumePath != info.current) info = app.apiClient.getComicInfo(endpoint, resumePath)
                    startPage = (saved?.page ?: local?.optInt("page") ?: 0).coerceIn(0, info.pageUrls.lastIndex.coerceAtLeast(0))
                }
            }
            targetStartPage = startPage
            comicInfo = info
        } catch (t: Throwable) {
            error = t.message ?: "加载漫画失败"
        } finally {
            loading = false
        }
    }

    val info = comicInfo
    val listState = rememberLazyListState()
    val pagerState = rememberPagerState(pageCount = { info?.pageUrls?.size ?: 0 })

    LaunchedEffect(info, targetStartPage, isWebtoonMode, loading) {
        if (!loading && info != null && info.pageUrls.isNotEmpty()) {
            val safe = targetStartPage.coerceIn(0, info.pageUrls.lastIndex)
            if (isWebtoonMode) {
                listState.scrollToItem(safe)
            } else {
                pagerState.scrollToPage(safe)
            }
            positioned = true
        }
    }

    val currentPage by remember(info, isWebtoonMode) {
        derivedStateOf {
            if (info == null || info.pageUrls.isEmpty()) 0
            else if (isWebtoonMode) listState.firstVisibleItemIndex.coerceIn(0, info.pageUrls.lastIndex)
            else pagerState.currentPage.coerceIn(0, info.pageUrls.lastIndex)
        }
    }

    var syncStatus by remember { mutableStateOf("等待同步") }
    // Auto-sync progress to PC (shared with iPad!)
    LaunchedEffect(info, currentPage, positioned, isWebtoonMode) {
        if (positioned && info != null && info.series.isNotBlank() && info.current.isNotBlank()) {
            shelf.record(info, currentPage, endpoint, isWebtoonMode)
            syncStatus = "同步中"
            syncStatus = if (app.apiClient.saveComicProgress(endpoint, info.series, info.current, currentPage,
                    info.pageUrls.size, isWebtoonMode)) "已同步到电脑" else "进度仅保存在本机"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0C))
    ) {
        when {
            loading -> {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            error != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(error ?: "加载失败", color = Color(0xFFFCA5A5))
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = onBack) { Text("返回", color = Color.White) }
                }
            }
            info != null && info.pageUrls.isEmpty() -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("该目录或压缩包内没有可显示的图片", color = Color.White.copy(alpha = 0.8f))
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = onBack) { Text("返回", color = Color.White) }
                }
            }
            info != null -> {
                if (isWebtoonMode) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { showHud = !showHud })
                            }
                    ) {
                        itemsIndexed(info.pageUrls, key = { idx, url -> "$idx:$url" }) { idx, pageUrl ->
                            val aspect = info.pageAspects.getOrNull(idx)
                            val mod = if (aspect != null && aspect > 0.1f && aspect < 10f) {
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(aspect)
                            } else {
                                Modifier.fillMaxWidth()
                            }
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(pageUrl)
                                    .crossfade(false)
                                    .build(),
                                contentDescription = "Page ${idx + 1}",
                                contentScale = ContentScale.FillWidth,
                                modifier = mod
                            )
                        }
                    }
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize()
                    ) { pageIdx ->
                        ZoomableComicPage(
                            url = info.pageUrls[pageIdx],
                            onTap = { showHud = !showHud }
                        )
                    }
                }
            }
        }

        // Top & Bottom HUD
        AnimatedVisibility(
            visible = showHud && info != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            if (info != null) {
                val chapterIdx = info.chapters.indexOfFirst { it.path == info.current }
                Box(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(Color.Black.copy(alpha = 0.84f))
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = info.currentName,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "第 ${currentPage + 1} / ${info.pageUrls.size} 页 · $syncStatus",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 11.sp
                            )
                        }
                        IconButton(onClick = {
                            positioned = false
                            targetStartPage = currentPage
                            isWebtoonMode = !isWebtoonMode
                        }) {
                            Icon(
                                imageVector = if (isWebtoonMode) Icons.Rounded.ViewCarousel else Icons.Rounded.ViewDay,
                                contentDescription = "切换条漫/翻页",
                                tint = Color.White
                            )
                        }
                        if (info.chapters.size > 1) {
                            IconButton(onClick = { showChaptersSheet = true }) {
                                Icon(Icons.AutoMirrored.Rounded.List, contentDescription = "章节目录", tint = Color.White)
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Color.Black.copy(alpha = 0.86f))
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        if (info.pageUrls.size > 1) {
                            Slider(
                                value = currentPage.toFloat(),
                                valueRange = 0f..info.pageUrls.lastIndex.toFloat(),
                                onValueChange = { v ->
                                    val target = v.roundToInt().coerceIn(0, info.pageUrls.lastIndex)
                                    scope.launch {
                                        if (isWebtoonMode) listState.scrollToItem(target)
                                        else pagerState.scrollToPage(target)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                enabled = chapterIdx > 0,
                                onClick = {
                                    if (chapterIdx > 0) {
                                        targetStartPage = 0
                                        chapterRequest = (chapterRequest.first + 1) to info.chapters[chapterIdx - 1].path
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.SkipPrevious, contentDescription = null, tint = Color.White)
                                Spacer(Modifier.width(4.dp))
                                Text("上一话", color = Color.White)
                            }
                            Text(
                                text = if (isWebtoonMode) "条漫模式" else "翻页模式",
                                color = Color.White.copy(alpha = 0.75f),
                                fontSize = 12.sp
                            )
                            TextButton(
                                enabled = chapterIdx >= 0 && chapterIdx < info.chapters.lastIndex,
                                onClick = {
                                    if (chapterIdx >= 0 && chapterIdx < info.chapters.lastIndex) {
                                        targetStartPage = 0
                                        chapterRequest = (chapterRequest.first + 1) to info.chapters[chapterIdx + 1].path
                                    }
                                }
                            ) {
                                Text("下一话", color = Color.White)
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Rounded.SkipNext, contentDescription = null, tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showChaptersSheet && info != null) {
        ModalBottomSheet(onDismissRequest = { showChaptersSheet = false }) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("章节列表 (${info.chapters.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    itemsIndexed(info.chapters) { _, ch ->
                        val active = ch.path == info.current
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showChaptersSheet = false
                                    showHud = false
                                    targetStartPage = 0
                                    chapterRequest = (chapterRequest.first + 1) to ch.path
                                }
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = ch.name,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) Color(0xFF2563EB) else Color.Unspecified,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (active) Text("当前", color = Color(0xFF2563EB), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomableComicPage(url: String, onTap: () -> Unit) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1.1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.2f
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 4f)
                    scale = nextScale
                    offset = if (nextScale > 1f) offset + pan else Offset.Zero
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context).data(url).crossfade(true).build(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )
    }
}
