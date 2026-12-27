package com.ktlandrop.companion.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.DeleteOutline
import com.ktlandrop.companion.network.ComicRecyclePlan
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.ktlandrop.companion.KTLanDropApp
import com.ktlandrop.companion.network.ShelfBook
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ktlandrop.companion.network.ComicInfoResult
import org.json.JSONObject

internal class Bookshelf(context: Context, pc: String) {
    val prefs = context.getSharedPreferences("comic_shelf_" + android.net.Uri.encode(pc), Context.MODE_PRIVATE)

    fun record(info: ComicInfoResult, page: Int, endpoint: String, webtoon: Boolean) {
        if (info.pageUrls.isEmpty() || info.series.isBlank()) return
        val entry = JSONObject()
            .put("path", info.current).put("chapter", info.currentName)
            .put("cover", info.pageUrls.first().removePrefix(endpoint.trimEnd('/')))
            .put("page", page).put("total", info.pageUrls.size)
            .put("webtoon", webtoon).put("last", System.currentTimeMillis())
            .put("favorite", read(info.series)?.optBoolean("favorite") == true)
        prefs.edit().putString(info.series, entry.toString()).apply()
    }

    fun read(series: String) = prefs.getString(series, null)?.let { JSONObject(it) }
}

@Composable
internal fun BookshelfScreen(
    browser: PcBrowserState,
    onBack: (() -> Unit)? = null,
    open: (String, String) -> Unit
) {
    val context = LocalContext.current
    val api = (context.applicationContext as KTLanDropApp).apiClient
    val endpoint = browser.activeEndpoint.trimEnd('/')
    val local = remember(browser.pcId) { Bookshelf(context, browser.pcId) }
    val scope = rememberCoroutineScope()
    var books by remember(endpoint) { mutableStateOf(emptyList<ShelfBook>()) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var changing by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<ShelfBook?>(null) }
    var plan by remember(endpoint) { mutableStateOf<ComicRecyclePlan?>(null) }
    val grid = rememberLazyGridState()
    fun inspect(book: ShelfBook) {
        changing = book.series
        scope.launch {
            try {
                plan = api.previewComicRecycle(endpoint, book)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Toast.makeText(context, if (e is IllegalStateException) e.message else "无法核对漫画目录，请检查电脑连接", Toast.LENGTH_LONG).show()
            } finally { changing = null }
        }
    }
    plan?.let { preview ->
        RecycleDialog(preview.item, preview.authorized, busy || changing != null,
            comicSummary = "${preview.chapters} 章 · ${preview.files} 个文件", dismiss = { plan = null }) { item, code ->
            changing = item.path
            scope.launch {
                try {
                    api.recyclePcFile(endpoint, item, code, comic = true)
                    books = books.filterNot { it.series == item.path }
                    Toast.makeText(context, "《${item.name}》已移入电脑回收站", Toast.LENGTH_SHORT).show()
                    refresh++
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    val reason = if (e is IllegalStateException) e.message else "未收到回收确认，请刷新书架核对结果"
                    Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                } finally { changing = null }
            }
        }
    }
    LifecycleResumeEffect(endpoint) {
        refresh++
        onPauseOrDispose { }
    }
    LaunchedEffect(endpoint, refresh) {
        if (refresh == 0) return@LaunchedEffect
        if (endpoint.isBlank()) {
            busy = false
            message = "尚未连接电脑，请在「传输」页确认电脑连接后刷新"
            return@LaunchedEffect
        }
        busy = true
        message = ""
        try {
            val result = api.comicShelf(endpoint, manual)
            manual = false
            books = result.books
            if (result.partial) message = "部分目录未能扫描，请检查电脑共享目录"
            // Transfer legacy phone stars once. Never reapply after a remote unstar.
            for (book in result.books) {
                val old = local.read(book.series) ?: continue
                if (!old.optBoolean("favorite")) continue
                if (!book.favorite) api.favorite(endpoint, book, true)
                local.prefs.edit().putString(book.series, old.put("favorite", false).toString()).apply()
                books = books.map { if (it.series == book.series) it.copy(favorite = true) else it }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = e.message ?: "电脑连接失败，请重试" }
        finally { busy = false }
    }
    fun change(book: ShelfBook) {
        changing = book.series
        scope.launch {
            try {
                api.favorite(endpoint, book, !book.favorite)
                books = books.map { if (it.series == book.series) it.copy(favorite = !book.favorite) else it }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "收藏未保存，请刷新后重试" }
            finally { changing = null }
        }
    }
    confirm?.let { book ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("取消收藏？") },
            text = { Text("《${book.title}》将从所有设备的收藏中移除，阅读进度会保留。") },
            confirmButton = { TextButton(onClick = { confirm = null; change(book) }) { Text("移除") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("保留") } })
    }
    // Derive containers from the full shelf so filtering cannot reveal a group action.
    val groups = remember(books) {
        buildSet {
            add("/")
            books.forEach { book ->
                var path = book.series
                while ('/' in path) {
                    path = path.substringBeforeLast('/')
                    add(path)
                }
            }
        }
    }
    val visible = remember(books, tab, query) {
        val filtered = books.filter { it.series.contains(query.trim(), true) || it.title.contains(query.trim(), true) }
        when (tab) {
            1 -> filtered.filter { it.read }.sortedByDescending { it.last }
            2 -> filtered.filter { it.favorite }
            else -> filtered
        }
    }
    LaunchedEffect(tab, query) { grid.scrollToItem(0) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回电脑文件") }
                Text("我的书架", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            } else {
                Text(
                    "同步电脑漫画库",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurfaceVariant
                )
            }
            Spacer(Modifier.weight(1f))
            Text("${visible.size} 本", color = colors.onSurfaceVariant)
            IconButton(onClick = { manual = true; refresh++ }, enabled = !busy && changing == null) {
                Icon(Icons.Rounded.Refresh, "重新扫描电脑漫画库")
            }
        }
        OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), placeholder = { Text("搜索漫画或目录") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = RoundedCornerShape(18.dp))
        TabRow(selectedTabIndex = tab) {
            listOf("全部漫画", "最近阅读", "我的收藏").forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
            }
        }
        if (busy || changing != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotEmpty()) Text(message, Modifier.padding(vertical = 10.dp), color = colors.error)
        if (!busy && visible.isEmpty() && message.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(when {
                    query.isNotBlank() -> "没有匹配的漫画"
                    tab == 1 -> "读过的漫画会在这里显示"
                    tab == 2 -> "点书名旁的星标，收藏喜欢的漫画"
                    else -> "将漫画放入电脑共享目录下的 comic 文件夹后刷新"
                }, color = colors.onSurfaceVariant)
            }
        }
        LazyVerticalGrid(columns = GridCells.Adaptive(146.dp), state = grid,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
            contentPadding = PaddingValues(top = 18.dp, bottom = 32.dp)) {
            items(visible, key = { it.series }) { book ->
                Column {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.73f).clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceContainerHigh)) {
                        Text(book.title, Modifier.align(Alignment.Center).padding(12.dp), maxLines = 3)
                        AsyncImage(model = endpoint + book.cover, contentDescription = book.title,
                            contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize())
                        Box(Modifier.matchParentSize().clickable(enabled = changing == null,
                            onClickLabel = "打开${book.title}") { open(endpoint, book.path) })
                        if (book.series !in groups) {
                            Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                                var menu by remember(book.series) { mutableStateOf(false) }
                                IconButton(onClick = { menu = true }, enabled = !busy && changing == null,
                                    modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.MoreVert, "更多操作 · ${book.title}", tint = Color.White,
                                        modifier = Modifier.background(Color.Black.copy(alpha = .65f), RoundedCornerShape(18.dp))
                                            .padding(6.dp))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("整本移入电脑回收站", color = colors.error) },
                                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = colors.error) },
                                        onClick = { menu = false; inspect(book) })
                                }
                            }
                        }
                        if (book.read) {
                            Text(if (book.total > 0) "${book.page + 1} / ${book.total} 页" else "第 ${book.page + 1} 页",
                                Modifier.align(Alignment.BottomStart).padding(10.dp)
                                    .background(Color.Black.copy(alpha = .72f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                color = Color.White, style = MaterialTheme.typography.labelMedium)
                            if (book.total > 0) LinearProgressIndicator(
                                progress = { (book.page + 1f) / book.total },
                                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                        }
                    }
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(book.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        IconButton(enabled = !busy && changing == null, modifier = Modifier.size(48.dp),
                            onClick = { if (book.favorite) confirm = book else change(book) }) {
                            Icon(if (book.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                if (book.favorite) "取消收藏${book.title}" else "收藏${book.title}",
                                tint = if (book.favorite) Color(0xFFE49A18) else colors.onSurfaceVariant)
                        }
                    }
                    Text(if (book.read) "续读 · ${book.chapter}" else "开始阅读", maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = if (book.read) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
}
