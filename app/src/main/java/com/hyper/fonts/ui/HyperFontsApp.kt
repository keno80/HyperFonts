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
import com.hyper.fonts.ctl.HyperFontsCtlContract
import com.hyper.fonts.ctl.LibsuHyperFontsCtlClient
import com.hyper.fonts.data.FontLibraryRepository
import com.hyper.fonts.data.ImportFontResult
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.instancer.OnDeviceFontInstancer
import com.hyper.fonts.instancer.StaticInstanceRequest
import com.hyper.fonts.instancer.StaticInstanceResult
import com.hyper.fonts.scheme.FontSchemePublisher
import com.hyper.fonts.scheme.RebootVerifyResult
import com.hyper.fonts.scheme.WeightMappingConfig
import com.hyper.fonts.scheme.readNonRootFontDigest
import com.hyper.fonts.sfnt.ParsedFontFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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

private data class ModuleActionOutcome(
    val success: Boolean,
    val message: String,
    val verifyResult: RebootVerifyResult? = null,
)

@Composable
fun HyperFontsApp() {
    val appContext = LocalContext.current.applicationContext
    val repository = remember(appContext) { FontLibraryRepository(appContext) }
    val ctlClient = remember { LibsuHyperFontsCtlClient() }
    val publisher = remember(ctlClient) { FontSchemePublisher(ctlClient) }
    val stagingWorkDir = remember(appContext) { File(appContext.cacheDir, "scheme_staging") }
    val instancerWorkDir = remember(appContext) { File(appContext.cacheDir, "instancer_tmp") }
    val fontInstancer = remember(repository, instancerWorkDir) {
        OnDeviceFontInstancer(store = repository.store, workDir = instancerWorkDir)
    }
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(MainTab.LIBRARY) }
    var previewRecord by remember { mutableStateOf<ImportedFontRecord?>(null) }
    var instantiating by remember { mutableStateOf(false) }
    var instantiateResult by remember { mutableStateOf<StaticInstanceResult?>(null) }

    var fonts by remember { mutableStateOf(emptyList<ImportedFontRecord>()) }
    var importFeedback by remember { mutableStateOf<ImportFeedback?>(null) }

    var statusSnapshot by remember { mutableStateOf<DeviceModuleSnapshot?>(null) }
    var statusLoading by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var nonRootProductSha256 by remember { mutableStateOf<String?>(null) }

    var actionBusy by remember { mutableStateOf(false) }
    var actionFeedback by remember { mutableStateOf<String?>(null) }
    var actionFeedbackIsError by remember { mutableStateOf(false) }
    var lastVerifyResult by remember { mutableStateOf<RebootVerifyResult?>(null) }

    suspend fun refreshFonts() {
        fonts = withContext(Dispatchers.IO) { repository.store.listFonts() }
    }

    suspend fun loadStatusSnapshot() {
        val result = runCatching {
            withContext(Dispatchers.IO) { ctlClient.queryDeviceStatus() }
        }
        val snapshot = result.getOrNull()
        statusSnapshot = snapshot
        statusError = result.exceptionOrNull()?.message ?: snapshot?.error
    }

    fun refreshStatus() {
        if (statusLoading || actionBusy) return
        statusLoading = true
        statusError = null
        scope.launch {
            loadStatusSnapshot()
            statusLoading = false
        }
    }

    /** Runs one restricted module operation and always refreshes the status snapshot afterwards. */
    fun runModuleAction(action: suspend () -> ModuleActionOutcome) {
        if (actionBusy) return
        actionBusy = true
        actionFeedback = null
        actionFeedbackIsError = false
        scope.launch {
            val outcome = runCatching { action() }.getOrElse { error ->
                ModuleActionOutcome(false, "操作异常：${error.message ?: "未知错误"}")
            }
            lastVerifyResult = outcome.verifyResult ?: lastVerifyResult
            actionFeedback = outcome.message
            actionFeedbackIsError = !outcome.success
            loadStatusSnapshot()
            actionBusy = false
        }
    }

    fun actionError(actionName: String, result: com.hyper.fonts.ctl.CtlActionResult): String =
        "$actionName 失败：${result.stderr.ifBlank { result.stdout }.ifBlank { "exit=${result.exitCode}" }}"

    fun onPublishScheme(
        parsedFont: ParsedFontFile,
        fontFile: File,
        faceIndex: Int,
        mappingConfig: WeightMappingConfig,
        snapshot: DeviceModuleSnapshot,
    ) {
        runModuleAction {
            val result = publisher.publish(
                parsedFont = parsedFont,
                fontFile = fontFile,
                selectedFaceIndex = faceIndex,
                mappingConfig = mappingConfig,
                snapshot = snapshot,
                workDir = stagingWorkDir,
            )
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) {
                    "字体方案已保存，重启手机后生效（${result.releaseId}）" +
                        if (result.includesXmlOverlay) " · 已包含 XML 配置副本" else ""
                } else {
                    "保存字体方案失败：${result.message}" +
                        if (result.blockers.isNotEmpty()) "（${result.blockers.joinToString("；")}）" else ""
                },
            )
        }
    }

    fun onRecordBaseline() {
        runModuleAction {
            val result = ctlClient.recordBaseline("default")
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) "已记录 / 复扫当前基线，模块状态已刷新" else actionError("记录基线", result),
            )
        }
    }

    fun onCancelPending() {
        runModuleAction {
            val result = ctlClient.cancel()
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) "已撤销待生效方案，重启前仍保持当前生效配置" else actionError("撤销待生效方案", result),
            )
        }
    }

    fun onVerifyAfterReboot() {
        runModuleAction {
            val result = publisher.verifyAfterReboot()
            ModuleActionOutcome(
                success = result.verified,
                message = result.summary,
                verifyResult = result,
            )
        }
    }

    fun onRollbackToEmpty() {
        runModuleAction {
            val result = ctlClient.rollbackToEmpty()
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) "已计划清除覆盖并恢复系统默认字体，重启手机后生效" else actionError("恢复系统默认字体", result),
            )
        }
    }

    fun onRollbackToLastVerified() {
        runModuleAction {
            val result = ctlClient.rollbackToLastVerified()
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) "已计划回退上一份已验证方案，重启手机后生效" else actionError("回退上一份已验证方案", result),
            )
        }
    }

    fun onRebootDevice() {
        runModuleAction {
            val result = ctlClient.rebootDevice()
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) {
                    "已发起重启请求，设备即将重启以使方案生效"
                } else {
                    actionError("手动重启", result)
                },
            )
        }
    }

    // Purely on-device, private-directory work: never requests Root or reboots the device.
    fun onInstantiateStatic(
        record: ImportedFontRecord,
        faceIndex: Int,
        requestedAxes: Map<String, Float>,
    ) {
        if (instantiating || actionBusy) return
        instantiating = true
        instantiateResult = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        fontInstancer.instantiateAndImport(
                            StaticInstanceRequest(
                                sourceFile = repository.store.fontFileFor(record),
                                originalDisplayName = record.originalDisplayName,
                                faceIndex = faceIndex,
                                requestedAxes = requestedAxes,
                            ),
                        )
                    }.getOrElse { error ->
                        StaticInstanceResult(
                            success = false,
                            errorMessage = "设备端静态化异常：${error.message ?: "未知错误"}",
                        )
                    }
                }
                refreshFonts()
                instantiateResult = result
            } finally {
                instantiating = false
            }
        }
    }

    fun onOpenGeneratedFont(record: ImportedFontRecord) {
        actionFeedback = null
        instantiateResult = null
        previewRecord = record
    }

    // Cold start only reads the private app font library and a non-Root font digest;
    // Root is never requested here.
    LaunchedEffect(repository) { refreshFonts() }
    LaunchedEffect(Unit) {
        val digest = withContext(Dispatchers.IO) { readNonRootFontDigest("/product/fonts/MiSansVF.ttf") }
        val sha256 = digest.sha256?.takeIf { HyperFontsCtlContract.isValidSha256(it) }
        if (digest.readable && sha256 != null) {
            nonRootProductSha256 = sha256
        }
    }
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
        actionFeedback = null
        instantiateResult = null
        previewRecord = null
    }

    val currentDeviceFontSha256 = statusSnapshot?.preflight?.productMisansVfSha256
        ?.takeIf { HyperFontsCtlContract.isValidSha256(it) }
        ?: nonRootProductSha256

    MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Scaffold(
            topBar = {
                val currentPreview = previewRecord
                when {
                    currentPreview != null -> TopAppBar(
                        title = displayNameOf(currentPreview),
                        navigationIcon = {
                            IconButton(onClick = {
                                actionFeedback = null
                                instantiateResult = null
                                previewRecord = null
                            }) {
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
                    statusSnapshot = statusSnapshot,
                    statusLoading = statusLoading,
                    actionBusy = actionBusy,
                    actionFeedback = actionFeedback,
                    actionFeedbackIsError = actionFeedbackIsError,
                    onRefreshStatus = ::refreshStatus,
                    onPublishScheme = ::onPublishScheme,
                    onRecordBaseline = ::onRecordBaseline,
                    onCancelPending = ::onCancelPending,
                    onRebootDevice = ::onRebootDevice,
                    instantiating = instantiating,
                    instantiateResult = instantiateResult,
                    onInstantiateStatic = ::onInstantiateStatic,
                    onOpenGeneratedFont = ::onOpenGeneratedFont,
                    modifier = Modifier.padding(innerPadding),
                )
            } else {
                when (selectedTab) {
                    MainTab.LIBRARY -> FontLibraryScreen(
                        fonts = fonts,
                        importFeedback = importFeedback,
                        onDismissFeedback = { importFeedback = null },
                        onImportClick = { importLauncher.launch(arrayOf("*/*")) },
                        onFontClick = { record ->
                            actionFeedback = null
                            instantiateResult = null
                            previewRecord = record
                        },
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
                        currentDeviceFontSha256 = currentDeviceFontSha256,
                        activeReleaseId = statusSnapshot?.status?.activeReleaseId,
                        modifier = Modifier.padding(innerPadding),
                    )
                    MainTab.MODULE_STATUS -> ModuleStatusScreen(
                        snapshot = statusSnapshot,
                        loading = statusLoading,
                        loadError = statusError,
                        actionBusy = actionBusy,
                        actionFeedback = actionFeedback,
                        actionFeedbackIsError = actionFeedbackIsError,
                        lastVerifyResult = lastVerifyResult,
                        onRefreshStatus = ::refreshStatus,
                        onRecordBaseline = ::onRecordBaseline,
                        onCancelPending = ::onCancelPending,
                        onRebootDevice = ::onRebootDevice,
                        onVerifyAfterReboot = ::onVerifyAfterReboot,
                        onRollbackToEmpty = ::onRollbackToEmpty,
                        onRollbackToLastVerified = ::onRollbackToLastVerified,
                        onDismissActionFeedback = { actionFeedback = null },
                        modifier = Modifier.padding(innerPadding),
                    )
                }
            }
        }
    }
}
