package com.hyper.fonts.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.LibsuHyperFontsCtlClient
import com.hyper.fonts.data.FontLibraryRepository
import com.hyper.fonts.data.ImportFontResult
import com.hyper.fonts.data.ImportedFontRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.File
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

enum class MainTab(val label: String) { LIBRARY("字体库"), MODULE_STATUS("模块状态") }

@Composable
fun HyperFontsApp() {
    val appContext = LocalContext.current.applicationContext
    val repository = remember(appContext) { FontLibraryRepository(appContext) }
    val ctlClient = remember { LibsuHyperFontsCtlClient() }
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(MainTab.LIBRARY) }
    var previewRecord by remember { mutableStateOf<ImportedFontRecord?>(null) }

    var fonts by remember { mutableStateOf(emptyList<ImportedFontRecord>()) }
    var importFeedback by remember { mutableStateOf<ImportFeedback?>(null) }

    var statusSnapshot by remember { mutableStateOf<DeviceModuleSnapshot?>(null) }
    var statusLoading by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }

    suspend fun refreshFonts() {
        fonts = withContext(Dispatchers.IO) { repository.store.listFonts() }
    }

    fun refreshStatus() {
        if (statusLoading) return
        statusLoading = true
        statusError = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { ctlClient.queryDeviceStatus() }
            }
            statusSnapshot = result.getOrNull()
            statusError = result.exceptionOrNull()?.message ?: result.getOrNull()?.error
            statusLoading = false
        }
    }

    // Cold start only reads the private app font library; Root is never requested here.
    LaunchedEffect(repository) { refreshFonts() }
    // Module status is queried on demand when the user switches to the status tab.
    LaunchedEffect(selectedTab) {
        if (selectedTab == MainTab.MODULE_STATUS) refreshStatus()
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importFeedback = ImportFeedback(ImportFeedbackKind.LOADING, "正在导入…")
        scope.launch {
            val result = runCatching { repository.importFromUri(uri) }.getOrElse { error ->
                ImportFontResult(false, errorMessage = error.message ?: "未知错误")
            }
            refreshFonts()
            importFeedback = when {
                !result.success -> ImportFeedback(
                    ImportFeedbackKind.ERROR,
                    "导入失败：${result.errorMessage ?: "未知原因"}",
                )
                result.alreadyExisted -> ImportFeedback(
                    ImportFeedbackKind.DUPLICATE,
                    "该字体已在库中（SHA-256 去重）",
                )
                else -> ImportFeedback(
                    ImportFeedbackKind.SUCCESS,
                    "已导入：${result.record?.originalDisplayName ?: "字体"}",
                )
            }
        }
    }

    BackHandler(enabled = previewRecord != null) {
        previewRecord = null
    }

    MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Scaffold(
            topBar = {
                val currentPreview = previewRecord
                when {
                    currentPreview != null -> TopAppBar(
                        title = displayNameOf(currentPreview),
                        navigationIcon = {
                            IconButton(onClick = { previewRecord = null }) {
                                Icon(MiuixIcons.Back, contentDescription = "返回字体库")
                            }
                        },
                    )
                    selectedTab == MainTab.LIBRARY -> TopAppBar(
                        title = "字体库",
                        actions = {
                            IconButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                                Icon(MiuixIcons.Add, contentDescription = "导入字体")
                            }
                        },
                    )
                    else -> TopAppBar(
                        title = "模块状态",
                        actions = {
                            IconButton(onClick = { refreshStatus() }) {
                                Icon(MiuixIcons.Refresh, contentDescription = "刷新模块状态")
                            }
                        },
                    )
                }
            },
            bottomBar = {
                if (previewRecord == null) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = selectedTab == MainTab.LIBRARY,
                            onClick = { selectedTab = MainTab.LIBRARY },
                            icon = MiuixIcons.File,
                            label = MainTab.LIBRARY.label,
                        )
                        NavigationBarItem(
                            selected = selectedTab == MainTab.MODULE_STATUS,
                            onClick = { selectedTab = MainTab.MODULE_STATUS },
                            icon = MiuixIcons.Info,
                            label = MainTab.MODULE_STATUS.label,
                        )
                    }
                }
            },
        ) { innerPadding ->
            val currentPreview = previewRecord
            if (currentPreview != null) {
                FontPreviewScreen(
                    record = currentPreview,
                    repository = repository,
                    modifier = Modifier.padding(innerPadding),
                )
            } else {
                when (selectedTab) {
                    MainTab.LIBRARY -> FontLibraryScreen(
                        fonts = fonts,
                        importFeedback = importFeedback,
                        onDismissFeedback = { importFeedback = null },
                        onImportClick = { importLauncher.launch(arrayOf("*/*")) },
                        onFontClick = { previewRecord = it },
                        onDeleteFont = { record ->
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    runCatching { repository.store.deleteFont(record.id) }.getOrDefault(false)
                                }
                                refreshFonts()
                                importFeedback = if (deleted) {
                                    ImportFeedback(ImportFeedbackKind.SUCCESS, "已删除：${displayNameOf(record)}")
                                } else {
                                    ImportFeedback(ImportFeedbackKind.ERROR, "删除失败：${displayNameOf(record)}")
                                }
                            }
                        },
                        modifier = Modifier.padding(innerPadding),
                    )
                    MainTab.MODULE_STATUS -> ModuleStatusScreen(
                        snapshot = statusSnapshot,
                        loading = statusLoading,
                        loadError = statusError,
                        modifier = Modifier.padding(innerPadding),
                    )
                }
            }
        }
    }
}
