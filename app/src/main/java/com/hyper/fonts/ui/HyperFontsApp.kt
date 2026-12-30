package com.hyper.fonts.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.HyperFontsCtlContract
import com.hyper.fonts.ctl.LibsuHyperFontsCtlClient
import com.hyper.fonts.data.FontLibraryRepository
import com.hyper.fonts.data.ImportFontResult
import com.hyper.fonts.data.ImportInspectionResult
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.data.SchemeLabelStore
import com.hyper.fonts.data.ZipFontEntry
import com.hyper.fonts.instancer.MetricsCalibrationRequest
import com.hyper.fonts.instancer.MetricsCalibrationResult
import com.hyper.fonts.instancer.OnDeviceFontInstancer
import com.hyper.fonts.instancer.OnDeviceMetricsCalibrator
import com.hyper.fonts.instancer.StaticInstanceRequest
import com.hyper.fonts.instancer.StaticInstanceResult
import com.hyper.fonts.scheme.FontSchemePublisher
import com.hyper.fonts.scheme.OverrideTargetPreset
import com.hyper.fonts.scheme.RebootVerifyResult
import com.hyper.fonts.scheme.WeightMappingConfig
import com.hyper.fonts.scheme.readNonRootFontDigest
import com.hyper.fonts.sfnt.ParsedFontFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.File
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Search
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
    val schemeLabelStore = remember(appContext) {
        SchemeLabelStore(File(appContext.filesDir, "hyperfonts/scheme_labels.tsv"))
    }
    val stagingWorkDir = remember(appContext) { File(appContext.cacheDir, "scheme_staging") }
    val instancerWorkDir = remember(appContext) { File(appContext.cacheDir, "instancer_tmp") }
    val fontInstancer = remember(repository, instancerWorkDir) {
        OnDeviceFontInstancer(store = repository.store, workDir = instancerWorkDir)
    }
    val metricsCalibrator = remember(repository, appContext) {
        OnDeviceMetricsCalibrator(store = repository.store, workDir = File(appContext.cacheDir, "metrics_work"))
    }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by remember { mutableStateOf(MainTab.LIBRARY) }
    var previewRecord by remember { mutableStateOf<ImportedFontRecord?>(null) }
    var postAdjustDeletePrompt by remember { mutableStateOf<PostAdjustDeletePrompt?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var confirmingReboot by remember { mutableStateOf(false) }
    var confirmingPublishReboot by remember { mutableStateOf(false) }
    var deploySheetOpen by remember { mutableStateOf(false) }
    var instantiating by remember { mutableStateOf(false) }
    var instantiateResult by remember { mutableStateOf<StaticInstanceResult?>(null) }
    var calibratingMetrics by remember { mutableStateOf(false) }
    var metricsCalibrationResult by remember { mutableStateOf<MetricsCalibrationResult?>(null) }

    var fonts by remember { mutableStateOf(emptyList<ImportedFontRecord>()) }
    var schemeLabels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var importing by remember { mutableStateOf(false) }
    var importFeedback by remember { mutableStateOf<ImportFeedback?>(null) }
    var zipSelection by remember { mutableStateOf<ImportInspectionResult.ZipSelection?>(null) }

    var statusSnapshot by remember { mutableStateOf<DeviceModuleSnapshot?>(null) }
    var statusLoading by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var nonRootProductSha256 by remember { mutableStateOf<String?>(null) }

    var actionBusy by remember { mutableStateOf(false) }
    var actionFeedback by remember { mutableStateOf<String?>(null) }
    var actionFeedbackIsError by remember { mutableStateOf(false) }
    var lastActionError by remember { mutableStateOf<String?>(null) }
    var lastVerifyResult by remember { mutableStateOf<RebootVerifyResult?>(null) }

    val currentDeviceFontSha256 = statusSnapshot?.preflight?.productMisansVfSha256
        ?.takeIf { HyperFontsCtlContract.isValidSha256(it) }
        ?: nonRootProductSha256
    val pendingFontName = resolvePendingFontName(statusSnapshot, fonts, schemeLabels)

    suspend fun refreshFonts() {
        fonts = withContext(Dispatchers.IO) { repository.store.listFonts() }
    }

    suspend fun loadStatusSnapshot(autoVerifyBootPromoted: Boolean = false) {
        val result = runCatching {
            withContext(Dispatchers.IO) { ctlClient.queryDeviceStatus() }
        }
        var snapshot = result.getOrNull()
        if (autoVerifyBootPromoted &&
            snapshot != null &&
            snapshot.rootGranted &&
            snapshot.ctlExecutable &&
            snapshot.status?.hasBootPromoted == true &&
            snapshot.status.pending.isNone
        ) {
            val verifyResult = runCatching {
                withContext(Dispatchers.IO) { publisher.verifyAfterReboot() }
            }.getOrNull()
            if (verifyResult != null) {
                lastVerifyResult = verifyResult
                if (verifyResult.verified) {
                    val refreshed = runCatching {
                        withContext(Dispatchers.IO) { ctlClient.queryDeviceStatus() }
                    }.getOrNull()
                    if (refreshed != null) {
                        snapshot = refreshed
                    }
                }
            }
        }
        statusSnapshot = snapshot
        statusError = result.exceptionOrNull()?.message ?: snapshot?.error
    }

    fun refreshStatus() {
        if (statusLoading || actionBusy) return
        statusLoading = true
        statusError = null
        scope.launch {
            loadStatusSnapshot(autoVerifyBootPromoted = true)
            statusLoading = false
        }
    }

    /** Runs one restricted module operation and always refreshes the status snapshot afterwards. */
    fun runModuleAction(
        showSuccessFeedback: Boolean = true,
        onSuccessFinished: () -> Unit = {},
        action: suspend () -> ModuleActionOutcome,
    ) {
        if (actionBusy) return
        actionBusy = true
        actionFeedback = null
        actionFeedbackIsError = false
        scope.launch {
            val outcome = runCatching { action() }.getOrElse { error ->
                ModuleActionOutcome(false, "操作异常：${error.message ?: "未知错误"}")
            }
            lastVerifyResult = outcome.verifyResult ?: lastVerifyResult
            actionFeedback = when {
                outcome.success -> outcome.message.takeIf { showSuccessFeedback }
                else -> "操作未完成，请在模块状态中查看技术诊断信息"
            }
            lastActionError = outcome.message.takeUnless { outcome.success }
            actionFeedbackIsError = !outcome.success
            loadStatusSnapshot()
            actionBusy = false
            if (outcome.success) onSuccessFinished()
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
        targetPreset: OverrideTargetPreset,
        fontLabel: String,
    ) {
        runModuleAction(
            showSuccessFeedback = false,
            onSuccessFinished = { confirmingPublishReboot = true },
        ) {
            val result = publisher.publish(
                parsedFont = parsedFont,
                fontFile = fontFile,
                selectedFaceIndex = faceIndex,
                mappingConfig = mappingConfig,
                snapshot = snapshot,
                workDir = stagingWorkDir,
                targetPreset = targetPreset,
            )
            if (result.success) {
                deploySheetOpen = false
                val id = result.releaseId
                if (id != null && fontLabel.isNotBlank()) {
                    schemeLabels = withContext(Dispatchers.IO) { schemeLabelStore.record(id, fontLabel) }
                }
            }
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) {
                    "字体方案已保存，重启手机后生效"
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
                message = if (result.success) "已重新记录系统状态" else actionError("记录基线", result),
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
                message = result.userSummary(),
                verifyResult = result,
            )
        }
    }

    fun onRollbackToEmpty() {
        runModuleAction {
            val result = ctlClient.rollbackToEmpty()
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) "重启后将恢复系统默认字体" else actionError("恢复系统默认字体", result),
            )
        }
    }

    fun onRollbackToLastVerified() {
        runModuleAction {
            val result = ctlClient.rollbackToLastVerified()
            ModuleActionOutcome(
                success = result.success,
                message = if (result.success) "已计划退回上次正常使用的字体，重启手机后生效" else actionError("退回上次正常使用的字体", result),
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
                if (previewRecord?.id == record.id) {
                    postAdjustDeletePrompt = buildPostAdjustDeletePrompt(
                        source = record,
                        generated = result.record,
                        success = result.success,
                        currentDeviceFontSha256 = currentDeviceFontSha256,
                        activeReleaseId = statusSnapshot?.status?.activeReleaseId,
                    )
                }
            } finally {
                instantiating = false
            }
        }
    }

    // Purely on-device vertical metrics calibration: no Root access and no reboot.
    fun onCalibrateMetrics(record: ImportedFontRecord, shiftEmPercent: Float) {
        if (calibratingMetrics || actionBusy) return
        calibratingMetrics = true
        metricsCalibrationResult = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        metricsCalibrator.calibrateAndImport(
                            MetricsCalibrationRequest(
                                sourceFile = repository.store.fontFileFor(record),
                                originalDisplayName = record.originalDisplayName,
                                shiftEmPercent = shiftEmPercent,
                            ),
                        )
                    }.getOrElse { error ->
                        MetricsCalibrationResult(
                            success = false,
                            errorMessage = "设备端基线校准异常：${error.message ?: "未知错误"}",
                        )
                    }
                }
                refreshFonts()
                metricsCalibrationResult = result
                if (previewRecord?.id == record.id) {
                    postAdjustDeletePrompt = buildPostAdjustDeletePrompt(
                        source = record,
                        generated = result.record,
                        success = result.success,
                        currentDeviceFontSha256 = currentDeviceFontSha256,
                        activeReleaseId = statusSnapshot?.status?.activeReleaseId,
                    )
                }
            } finally {
                calibratingMetrics = false
            }
        }
    }

    fun onOpenGeneratedFont(record: ImportedFontRecord) {
        postAdjustDeletePrompt = null
        actionFeedback = null
        instantiateResult = null
        metricsCalibrationResult = null
        previewRecord = record
    }

    // 启动时读取私有字体库、非 Root 摘要，并在后台静默执行一次环境检查并缓存，
    // 后续应用字体直接复用缓存，绝不自动重启。
    LaunchedEffect(repository) { refreshFonts() }
    LaunchedEffect(schemeLabelStore) {
        schemeLabels = withContext(Dispatchers.IO) { schemeLabelStore.loadAll() }
    }
    LaunchedEffect(Unit) {
        val digest = withContext(Dispatchers.IO) { readNonRootFontDigest("/product/fonts/MiSansVF.ttf") }
        val sha256 = digest.sha256?.takeIf { HyperFontsCtlContract.isValidSha256(it) }
        if (digest.readable && sha256 != null) {
            nonRootProductSha256 = sha256
        }
        refreshStatus()
    }
    // Reuse the cached snapshot when switching to the status tab; manual refresh stays available.
    LaunchedEffect(selectedTab) {
        if (selectedTab == MainTab.MODULE_STATUS && statusSnapshot == null && !statusLoading) {
            refreshStatus()
        }
    }

    // Only failures show a Snackbar; successful import/delete refreshes the list silently.
    LaunchedEffect(importFeedback) {
        val feedback = importFeedback ?: return@LaunchedEffect
        if (feedback.kind == ImportFeedbackKind.ERROR) {
            snackbarHostState.showSnackbar(message = feedback.message, duration = SnackbarDuration.Long)
        }
        importFeedback = null
    }
    LaunchedEffect(actionFeedback) {
        val message = actionFeedback ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = message,
            duration = if (actionFeedbackIsError) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        actionFeedback = null
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        zipSelection = null
        scope.launch {
            val inspection = runCatching { repository.inspectImportUri(uri) }.getOrElse { error ->
                ImportInspectionResult.Error("导入失败：${error.message ?: "未知原因"}")
            }
            when (inspection) {
                is ImportInspectionResult.SingleFont -> {
                    refreshFonts()
                    if (!inspection.result.success) {
                        importFeedback = ImportFeedback(
                            ImportFeedbackKind.ERROR,
                            "导入失败：${inspection.result.errorMessage ?: "未知原因"}",
                        )
                    }
                }
                is ImportInspectionResult.ZipSelection -> zipSelection = inspection
                is ImportInspectionResult.Error ->
                    importFeedback = ImportFeedback(ImportFeedbackKind.ERROR, inspection.message)
            }
            importing = false
        }
    }

    val onImportClick = {
        zipSelection = null
        repository.discardPendingZip()
        importLauncher.launch(arrayOf("*/*"))
    }

    fun onSelectZipEntry(selection: ImportInspectionResult.ZipSelection, entry: ZipFontEntry) {
        zipSelection = null
        importing = true
        scope.launch {
            val result = runCatching { repository.importFromZipEntry(selection.zipFile, entry) }
                .getOrElse { error -> ImportFontResult(false, errorMessage = error.message ?: "未知原因") }
            refreshFonts()
            importing = false
            if (!result.success) {
                importFeedback = ImportFeedback(
                    ImportFeedbackKind.ERROR,
                    "导入失败：${result.errorMessage ?: "未知原因"}",
                )
            }
        }
    }

    fun onDismissZipSelection() {
        repository.discardPendingZip()
        zipSelection = null
    }

    LaunchedEffect(previewRecord?.id) {
        postAdjustDeletePrompt = null
        deploySheetOpen = false
        metricsCalibrationResult = null
    }

    BackHandler(enabled = previewRecord != null) {
        postAdjustDeletePrompt = null
        actionFeedback = null
        instantiateResult = null
        metricsCalibrationResult = null
        previewRecord = null
    }

    val requestReboot = { confirmingReboot = true }

    MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        val colors = MiuixTheme.colorScheme
        val scroll = key(selectedTab, previewRecord != null) { MiuixScrollBehavior() }
        Scaffold(
            modifier = if (previewRecord == null) Modifier.nestedScroll(scroll.nestedScrollConnection) else Modifier,
            containerColor = colors.surface,
            topBar = {
                val currentPreview = previewRecord
                when {
                    currentPreview != null -> SmallTopAppBar(
                        title = detailTitleOf(currentPreview),
                        navigationIcon = {
                            IconButton(onClick = {
                                postAdjustDeletePrompt = null
                                actionFeedback = null
                                instantiateResult = null
                                metricsCalibrationResult = null
                                previewRecord = null
                            }) {
                                Icon(MiuixIcons.Back, contentDescription = "返回字体库")
                            }
                        },
                    )
                    selectedTab == MainTab.LIBRARY -> TopAppBar(
                        title = "字体库",
                        scrollBehavior = scroll,
                        actions = {
                            IconButton(
                                onClick = onImportClick,
                                enabled = !importing,
                            ) {
                                Icon(MiuixIcons.Add, contentDescription = "导入字体")
                            }
                            IconButton(onClick = { searchOpen = !searchOpen }) {
                                Icon(MiuixIcons.Search, contentDescription = "搜索字体")
                            }
                        },
                    )
                    else -> TopAppBar(
                        title = "模块状态",
                        scrollBehavior = scroll,
                        actions = {
                            IconButton(onClick = { refreshStatus() }) {
                                Icon(MiuixIcons.Refresh, contentDescription = "刷新模块状态")
                            }
                            val canReboot = statusSnapshot?.rootGranted == true && !actionBusy
                            IconButton(onClick = requestReboot, enabled = canReboot) {
                                PowerIcon(
                                    contentDescription = "重启手机",
                                    tint = if (canReboot) colors.onSurface
                                    else colors.onSurfaceVariantSummary.copy(alpha = 0.4f),
                                )
                            }
                        },
                    )
                }
            },
            bottomBar = {
                if (previewRecord == null) {
                    FloatingNavigationBar {
                        FloatingNavigationBarItem(
                            selected = selectedTab == MainTab.LIBRARY,
                            onClick = { selectedTab = MainTab.LIBRARY },
                            icon = MiuixIcons.File,
                            label = MainTab.LIBRARY.label,
                        )
                        FloatingNavigationBarItem(
                            selected = selectedTab == MainTab.MODULE_STATUS,
                            onClick = { selectedTab = MainTab.MODULE_STATUS },
                            icon = MiuixIcons.Info,
                            label = MainTab.MODULE_STATUS.label,
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            val currentPreview = previewRecord
            if (currentPreview != null) {
                FontPreviewScreen(
                    record = currentPreview,
                    repository = repository,
                    statusSnapshot = statusSnapshot,
                    statusLoading = statusLoading,
                    statusError = statusError,
                    actionBusy = actionBusy,
                    deploySheetOpen = deploySheetOpen,
                    onDeploySheetOpenChange = { deploySheetOpen = it },
                    onRefreshStatus = ::refreshStatus,
                    onPublishScheme = { parsed, file, faceIndex, mapping, snapshot, targetPreset ->
                        onPublishScheme(
                            parsed, file, faceIndex, mapping, snapshot, targetPreset,
                            fontLabel = detailTitleOf(currentPreview),
                        )
                    },
                    onRecordBaseline = ::onRecordBaseline,
                    onCancelPending = ::onCancelPending,
                    onRequestReboot = requestReboot,
                    instantiating = instantiating,
                    instantiateResult = instantiateResult,
                    onInstantiateStatic = ::onInstantiateStatic,
                    calibratingMetrics = calibratingMetrics,
                    metricsCalibrationResult = metricsCalibrationResult,
                    onCalibrateMetrics = ::onCalibrateMetrics,
                    onOpenGeneratedFont = ::onOpenGeneratedFont,
                    modifier = Modifier.padding(innerPadding),
                )
            } else {
                when (selectedTab) {
                    MainTab.LIBRARY -> FontLibraryScreen(
                        fonts = fonts,
                        repository = repository,
                        importing = importing,
                        searchOpen = searchOpen,
                        onSearchOpenChange = { searchOpen = it },
                        onImportClick = onImportClick,
                        onFontClick = { record ->
                            actionFeedback = null
                            instantiateResult = null
                            metricsCalibrationResult = null
                            searchOpen = false
                            previewRecord = record
                        },
                        onDeleteFont = { record ->
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    runCatching { repository.store.deleteFont(record.id) }.getOrDefault(false)
                                }
                                refreshFonts()
                                if (!deleted) {
                                    importFeedback = ImportFeedback(
                                        ImportFeedbackKind.ERROR,
                                        "删除失败：${displayNameOf(record)}",
                                    )
                                }
                            }
                        },
                        currentDeviceFontSha256 = currentDeviceFontSha256,
                        activeReleaseId = statusSnapshot?.status?.activeReleaseId,
                        contentPadding = innerPadding,
                        modifier = Modifier.fillMaxSize(),
                    )
                    MainTab.MODULE_STATUS -> ModuleStatusScreen(
                        snapshot = statusSnapshot,
                        loading = statusLoading,
                        loadError = statusError,
                        actionError = lastActionError,
                        actionBusy = actionBusy,
                        lastVerifyResult = lastVerifyResult,
                        onRefreshStatus = ::refreshStatus,
                        onRecordBaseline = ::onRecordBaseline,
                        onCancelPending = ::onCancelPending,
                        onRequestReboot = requestReboot,
                        onVerifyAfterReboot = ::onVerifyAfterReboot,
                        onRollbackToEmpty = ::onRollbackToEmpty,
                        onRollbackToLastVerified = ::onRollbackToLastVerified,
                        pendingFontName = pendingFontName,
                        contentPadding = innerPadding,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        MiuixConfirmDialog(
            show = confirmingPublishReboot,
            title = "方案已保存，立即重启生效？",
            summary = "重启手机后新字体即可生效；重启前可随时取消，应用绝不自动重启。",
            confirmLabel = "立即重启",
            cancelLabel = "稍后重启",
            onDismiss = { confirmingPublishReboot = false },
            onConfirm = {
                confirmingPublishReboot = false
                onRebootDevice()
            },
        )

        ZipFontPickerSheet(
            show = zipSelection != null,
            archiveDisplayName = zipSelection?.archiveDisplayName.orEmpty(),
            entries = zipSelection?.entries.orEmpty(),
            onDismiss = ::onDismissZipSelection,
            onEntrySelected = { entry -> zipSelection?.let { onSelectZipEntry(it, entry) } },
        )

        MiuixConfirmDialog(
            show = confirmingReboot,
            title = "立即重启手机",
            summary = "确认立即重启手机以使待生效方案生效？请确保其他应用数据已保存。应用绝不自动重启。",
            confirmLabel = "确认重启",
            onDismiss = { confirmingReboot = false },
            onConfirm = {
                confirmingReboot = false
                onRebootDevice()
            },
        )

        MiuixConfirmDialog(
            show = postAdjustDeletePrompt != null,
            title = "是否删除修改前的字体？",
            summary = postAdjustDeletePrompt?.summaryText().orEmpty(),
            confirmLabel = "删除原字体",
            cancelLabel = "保留原字体",
            onDismiss = { postAdjustDeletePrompt = null },
            onConfirm = {
                val prompt = postAdjustDeletePrompt ?: return@MiuixConfirmDialog
                postAdjustDeletePrompt = null
                scope.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        runCatching { repository.store.deleteFont(prompt.source.id) }.getOrDefault(false)
                    }
                    refreshFonts()
                    if (deleted) {
                        if (previewRecord?.id == prompt.source.id) {
                            onOpenGeneratedFont(prompt.generated)
                        }
                    } else {
                        importFeedback = ImportFeedback(
                            ImportFeedbackKind.ERROR,
                            "删除失败：${detailTitleOf(prompt.source)}",
                        )
                    }
                }
            },
        )
    }
}
