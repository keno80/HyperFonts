# HyperFonts · 进度跟踪

> 里程碑路线：M0 → M4。每次完成里程碑、重要修复或关键决策后同步更新本文件。

## 里程碑路线

| 里程碑 | 目标 | 状态 |
| :--- | :--- | :--- |
| M0 | 仓库骨架、工程规范与真机只读探测（确认字体布局、主题覆盖、元模块行为） | 已完成 |
| M1 | 最小 Systemless 挂载验证：单文件覆盖、撤销、重启生效与显示验收 | 已完成 |
| M2 | Android 客户端基础：字体导入、元数据解析与实时预览 | 已完成 |
| M3 | 方案发布与恢复：独立暂存、完整校验、字重映射、重启生效与系统字体恢复 | 已完成 |
| M4 | 稳定性验收：异常处理、配置指纹变化复扫、完整真机验证与发布准备 | 已完成 |
| v0.2.0 | 客户端迭代：兼容通道识别、字重策略 UI 对齐 M4 实证、生效高亮与手动重启入口 | 已完成 |
| v0.3.0 | 客户端迭代：设备端 HarfBuzz `hb-subset` 静态化引擎、强校验与去重导入闭环、预览页一键静态化与部署跳转 | 已完成（离线验收与真机端到端实测通过） |
| UI 改版 + ZIP 导入增量（客户端源码仍为 v0.3.0） | Miuix `0.9.4` 规范界面重构、字体库体验优化、模块状态通俗化与 ZIP 多字体单选提取导入 | 已完成（离线验收与真机端到端实测通过） |
| 垂直基线校准 + 多目标联动覆盖增量（客户端源码仍为 v0.3.0，模块仍为 v0.1.0） | 可选 `hhea`/`OS/2` 垂直度量校准与 `glyf` 自动诊断、多目标 `MiSans*VF.ttf` 联动覆盖策略 | 已完成（离线验收与真机端到端实测通过） |
| 客户端交互与视觉优化增量（客户端源码仍为 v0.3.0，模块仍为 v0.1.0） | 自适应启动图标、调整后原字体删除询问、模块状态页副文本淡化与待生效方案字体名称展示 | 已完成（全量离线验收通过） |

## M0 已完成 · 仓库骨架与真机只读探测

- 已完成 `AGENTS.md`、`.gitignore`、`PROGRESS.md` 与 `probe/` 真机只读探测脚本、离线 SFNT 解析器及单测；尚未建立可安装 APK 或刷机模块。
- 已在小米 17 Pro Max 上完成 M0 只读探测（未写入、未挂载、未切主题、未重启），脱敏结论见 [docs/m0-probe-report.md](./docs/m0-probe-report.md)。

### M0 核心发现（脱敏）

- 环境与元模块：Android 17 / API 37 / HyperOS `OS4.0`，SukiSU Ultra / KernelSU（`su -v = 4.2.1-2-gdfae9237:KernelSU`，`ksud 4.2.1-2-gdfae9237 (uapi: 5)`）；活跃元模块 `/data/adb/metamodule` → `/data/adb/modules/hybrid_mount`（`enabled = true`，`default_mode = "overlay"`、`overlay_mode = "ext4"`），其名称与版本因 `module.prop` 全零填充保持未知；未发现其他含字体覆盖路径的 Root 模块。
- **基线判定**：设备处于主题管理器字体覆盖态（`/system/fonts/MiSansVF_Overlay.ttf` → `/data/system/fonts/theme_webview/Roboto-Regular.ttf` → `/data/system/theme/fonts/Roboto-Regular.ttf`，离线解析为第三方静态主题字体，`ro.miui.ui.font.theme_apply = true`）。本次结果只能记为**当前可见配置**，不得认定为出厂基线。
- 配置链：`/system/etc/fonts.xml` 与 `font_fallback.xml` 经 `theme_webview` 桥接至 `/system_ext/etc/hyper_fonts.xml`、`hyper_font_fallback.xml`；另有 `/product/etc/mi_fonts_customization.xml` 与 `/product/etc/misans_variable_fonts.xml`；`/product/etc/fonts_customization.xml` 未发现。
- 字体与轴：`hyper_fonts.xml` / `hyper_font_fallback.xml` 主 `sans-serif` 及各语言家族引用 `MiSansVF.ttf` / `MiSansLatinVF.ttf` / `MiSansTCVF.ttf`（`wght 150.0~700.0`，默认 `330.0`，11 档 `weight → wght` 硬编码映射），生僻字为静态 `MiSansL3.otf`，数字未见独立家族；`dumpsys font` 与 XML 配置存在差异，表明 HyperOS 框架层存在独立/定制加载逻辑。
- 未知项（`hybrid_mount` 路径支持、运行中更新模块文件是否影响当前视图、模块与主题覆盖优先级、粗细滑块与自定义映射联动、元模块名称与版本）均保留为未知，待 M1/M2 实测。

## M1 已完成 · 最小 Systemless 挂载验证

- 已落地 `module/` 骨架与受限管理 CLI，离线单测（`module/` 16 项、`probe/` 28 项）与打包验收通过；M1-A 探针挂载、M1-B 单文件安全字体挂载与恢复验收均已通过，脱敏结论见 [docs/m1-validation-report.md](./docs/m1-validation-report.md)。

### M1 核心发现（脱敏）

- **默认字体态基线补采**：切回系统默认字体后 `/data/system/theme/fonts` 不再存在，`/data/system/fonts/theme_webview` 常驻存在；`/system/fonts/MiSansVF_Overlay.ttf` 经桥接指向 `/product/fonts/MiSansVF.ttf`（小米默认 `MiSans VF`，`wght 150.0~700.0`、默认 `330.0`，SHA-256 前缀 `0ddef906...`，20.09 MB）；`ro.miui.ui.font.theme_apply = true` 在默认字体态仍为 `true`，确认为只读系统构建属性而非当前主题启用状态。
- **元模块与启动顺序**：原元模块 `module.prop` 全零损坏导致 `ksud` 跳过挂载脚本，升级至 `Hybrid Mount 6.3.0`（`metamodule=1`，默认 `overlay` + `ext4`，内置 `hm1` VFS 模块）并迁移默认 `config.toml` 后恢复；`ksud` 日志实证 `/data/adb/modules/hyperfonts/post-fs-data.sh` **先于** `/data/adb/metamodule/metamount.sh` 执行，验证了「运行期只写 `pending`、开机 `post-fs-data` 校验并安全切换载荷、随后由元模块挂载」的发布机制。
- **三路径挂载与运行态隔离**：3 个 `.hyperfonts_m1_canary` 探针在 `/system/fonts`、`/product/fonts`、`/system_ext/etc` 经 `overlay` + `ext4` 全部挂载成功（`0644`、`u:object_r:system_file:s0`、非 Root 可读、`hyperfonts-ctl verify = VERIFIED`）；ext4 模式开机复制载荷到独立镜像再挂 overlay，运行中修改模块内文件不影响已挂载视图，叠加 CLI 不改动 `$MOD_DIR/system` 实现双重隔离。
- **`kernel_umount` 关键发现与对策**：默认 OverlayFS + SukiSU Ultra `kernel_umount` 启用时 `/product/fonts` 被加入 `ksud umount list`，SystemUI 与普通第三方应用启动时 overlay 被内核自动卸载而回退原版字体；改为仅针对 `hyperfonts` 启用 VFS 规则（`[rules.hyperfonts] default_mode = "vfs"`）后全局生效，三条字体路径非 Root 读取均命中新字体 SHA-256，SystemUI、系统桌面、系统设置及多个第三方应用均内存映射 17.51 MB 新字体，设置界面目视确认无缺字截断或行距异常。
- **`dumpsys font` 差异解开**：新字体已全局渲染生效时 `dumpsys font` 仍报告 `Roboto-Regular.ttf`，而 `/proc/<pid>/maps` 证实 HyperOS 界面进程实际加载 `/product/fonts/MiSansVF.ttf`；因此生效判据以非 Root 校验值、进程映射与界面目视为准。
- **恢复验收**：App 外 `ksud module disable hyperfonts` 并重启后，三条路径全部还原原版 `MiSansVF.ttf`（SHA-256 `0ddef906...`），`Hybrid Mount` 报告 `vfs_modules: []`、`active_mounts: []`、`rules: []`，SystemUI 映射恢复原版 20.09 MB。
- **仍为「未知」**：主题管理器覆盖开启时与 Systemless 模块的优先级；粗细滑块与自定义**可变字体** `wght` 轴映射联动；配置副本挂载（`/system_ext/etc/hyper_fonts.xml`、`hyper_font_fallback.xml`）生效与回退；非 VFS 元模块下通过 `post-mount` 或 `disable_umount` 绕过 `kernel_umount` 的兼容性。

## M2 已完成 · Android 客户端基础

- **工程与技术栈**：`app/` Android 工程（Gradle 9.7.1 + AGP 9.5.3 + Kotlin 2.4.20 + Compose BOM `2026.12.00` + `activity-compose 1.13.1` + Miuix `0.9.4` 模块化产物 `miuix-ui-android` / `miuix-preference-android` / `miuix-icons-android` + `libsu:core:6.0.0`）；`minSdk = 37` / `targetSdk = 37` / `compileSdk = 37.1`（Compose 1.13.1 AAR 元数据要求 `minorApiLevel = 1`）。
- **核心模块**：
  - `com.hyper.fonts.sfnt`：纯 Kotlin `RandomAccessFile` 逐表 SFNT/OTF/TTC 解析器（`name` / `OS/2` / `fvar` / `cmap` Format 4 & 12、8 区块覆盖与默认混排样例、可预览/可部署评估）。
  - `com.hyper.fonts.data`：普通应用私有目录 SAF 导入与 SHA-256 去重索引。
  - `com.hyper.fonts.ctl`：受限 `hyperfonts-ctl` 白名单校验与命令构造器、8 键四态解析器、`Hybrid Mount` VFS 规则只读解析器、`libsu` 网关。
  - `com.hyper.fonts.ui`：Miuix 双 Tab 字体库 + 模块只读状态页 + Android 原生 `Typeface.Builder` / `FontVariationAxis` 实时预览与可变轴/TTC 试调页。
- **验证状态**：JVM 单测与 `:app:assembleDebug` 构建通过，并已在小米 17 Pro Max 亮屏真机完成交互实测：通过 SAF 真实导入 `MiSansVF.ttf`（可变 TTF）、`MiSansL3.otf`（静态 OTF）、`NotoSansCJK-Regular.ttc`（5 字面可变 TTC）；`wght` 可变轴滑块拖动实时重绘；TTC 多字面切换联动正常；SukiSU Ultra 授予 Root 权限后不杀进程、点击刷新立即恢复 Root 会话，`hyperfonts-ctl status` 四态与 `/data/adb/hybrid-mount/config.toml` 中 `[rules.hyperfonts] default_mode = "vfs"` 规则核对一致。
- **真机实测发现并修复的 4 项问题**：① 预览深色前景色与行高修正；② `libsu` 缓存非 Root Shell 导致授权后刷新失效，改为丢弃非 Root 缓存 Shell 再获取；③ 空态卡片改为全宽，未授权时 `hyperfonts-ctl` 状态按未知口径展示；④ Hybrid Mount 配置文件实际为连字符路径 `/data/adb/hybrid-mount/config.toml`（保留 `/data/adb/hybrid_mount/config.toml` 作为只读回退）。
- 基于 M1 已验证的 VFS 后端与 `post-fs-data` 发布机制，客户端与 `hyperfonts-ctl` 的暂存/发布/撤销交互边界已按白名单只读契约落地；继续保留 M1 未知项待后续阶段实测。

## M3 已完成 · 方案发布与恢复

- **M3-1 模块侧（`module/`）**：`hyperfonts-ctl` 新增只读 `preflight`（10 键：主题覆盖、配置指纹、原始 XML 快照就绪态等）、多文件原子暂存 `stage-bundle`（1–16 条目，支持字体 + `system_ext/etc/*.xml`、主题覆盖阻断、指纹校验、失败清理），以及开机 `post-fs-data` 挂载前自动采集 `boot_config_fingerprint.env` 与 `baseline_xml/` 快照并拒绝指纹变更后的过期 release。
- **M3-2 方案与配置副本引擎（`com.hyper.fonts.scheme`）**：实现 `WeightMappingEngine`（保持默认 / 简单偏移 / 专业分档单调性校验与 `fvar.wght` 轴范围约束）、`HyperFontXmlGenerator`（安全 `DocumentBuilderFactory` 禁 DOCTYPE/XXE，仅改写 `MiSansVF_Overlay.ttf` / `MiSansVF.ttf` 的 `wght` `stylevalue` 并字节级保留注释/其他家族/别名/生僻字/等宽/Emoji 与 DOM 一致性复核）与 `DeploymentPlanValidator`（同名覆盖仅允许 TTF、区分旧版模块缺失 `preflight` 与主题覆盖阻断）。
- **M3-3 受限网关与发布协调器（`com.hyper.fonts.ctl` / `FontSchemePublisher`）**：扩展 `preflight` / `record-baseline` / `stage-bundle` / 固定路径原始 XML 读取，落地 `FontSchemePublisher`（端到端校验→临时目录生成 XML→暂存→提交 `pending`→自动清理临时文件，绝不自动重启）及重启后 CLI + 非 Root 文件 SHA-256 核验（不依赖 `dumpsys font`）。
- **M3-4 Miuix 界面闭环（`app/ui`）**：预览页接入字重映射三模式编辑、前置检查与保存/撤销；模块状态页接入前置检查明细、基线复扫、撤销待生效、重启后非 Root 核验及恢复系统默认/回退上一份已验证方案的二次确认流程。
- **M3-5 开发机辅助工具（`tools/`）**：新增 `tools/font_inspector.py`（基于 `fontTools` 的 `inspect` / `instantiate` / `check-xml` 离线校验与可变字体实例化工具）及单测。
- **验收状态**：
  - 全量离线单测通过（共 122 项：`module/` 23 + `probe/` 28 + `tools/` 8 + `:app:testDebugUnitTest` 63，无失败），`:app:assembleDebug`、`:app:assembleRelease`（含 R8 混淆、资源压缩与 `lintVitalRelease`）及 `local/dist/hyperfonts-m3.zip`（11,096 B）构建打包通过。
  - 小米 17 Pro Max 真机安装 Debug APK 只读验看通过：冷启动不请求 Root，模块状态页与预览页字重映射/发布卡片排版清晰，面对设备上既有 M1 禁用模块能准确阻断并提示升级至 M3 模块（已修复初版将 `preflight == null` 误报为主题覆盖的缺陷）。
  - 已完成真机 M3 闭环：修复 Android `mksh` 将未转义 `|` 按扩展通配符解析、导致 `baseline_xml` 快照失败且无法自愈的问题（commit `5b651e9`）；回归单测与静态扫描通过，模块重装重启后开机自动补齐两份与系统原文件摘要一致的 XML 快照，`baseline_xml_ready=1` 且启动日志零报错。
  - 真机验证覆盖默认基线记录、双 XML `+200 wght` 副本、三文件原子暂存和运行态隔离、重启前撤销、重启发布、非 Root SHA-256 核验、恢复出厂与回退上一份已验证方案；详细脱敏结论见 [docs/m3-validation-report.md](./docs/m3-validation-report.md)。
  - 已确认本次改写 XML `stylevalue` 未改变 MiSansVF 实际渲染粗细；原因与未验证项见报告，转入 M4 专项评估。

## M4 已完成 · 稳定性验收、可变字体链路与发布准备

- 暂存异常注入 9 项均以 `rc=1` 安全失败，`staging/` 无残留，状态与三个现网覆盖文件 SHA-256 不变；OTA 指纹变化会阻断暂存及开机过期 release，原生效方案保持完好。
- 修复 `record-baseline` 错用 `compute_config_fingerprint` 的问题，改为复用 `effective_config_fingerprint`；回归单测与真机 `config_fingerprint_status=match` 验证通过。
- 实测非 VFS `overlay + disable_umount = true` 可兼容绕过 `kernel_umount`，但会全局关闭 umount 隐藏；VFS 仍为首选。
- HyperOS 4 粗细滑块以 `key_miui_font_weight_scale` 显式传入可变字体轴坐标：保留联动应覆盖可变 TTF；锁定字重应以 `tools/font_inspector.py instantiate` 静态化后单文件覆盖。主题管理器覆盖优先于 VFS，保持暂存前置阻断。
- `v0.1.0`（`versionCode=4`）发布包已刷入真机并通过 `rollback --to-empty` 重启恢复；最终 `verify=VERIFIED_CLEAR`，非 Root 三目标文件摘要恢复出厂。详细脱敏结论见 [docs/m4-validation-report.md](./docs/m4-validation-report.md)。

## v0.2.0 客户端迭代（已完成）

客户端版本升级至 `v0.2.0`（`versionCode=2`），模块保持 `v0.1.0`（`versionCode=4`）未改动。本轮仅迭代客户端只读识别与交互引导，不变更发布契约与挂载策略。

1. **兼容通道与只读状态识别**：识别非 VFS 兼容通道（`overlay + disable_umount = true`）予以放行，并附带全局关闭 umount 隐藏、降低其他模块 Root 隐蔽性的风险提示，仍优先推荐 `[rules.hyperfonts] default_mode = "vfs"`；模块状态页展示只读模块版本与 HyperOS 4 系统字体状态（`key_miui_font_weight_scale`、`is_default_font`）。
2. **预览页字重策略 UI 对齐 M4 实证**：突出「可变 TTF 单文件覆盖保留滑块联动」与「离线静态化锁定字重 + 当前预览 `wght` 命令联动复制」两条路径；实验性 XML 映射默认折叠并标明 HyperOS 4 实测限制（仅改写 `stylevalue` 不改变实际渲染粗细）。
3. **字体库生效高亮与手动重启入口**：字体库零 Root 非阻塞 SHA-256 生效字体高亮，区分「当前生效方案 / 系统当前字体 / 当前设备字体」；待生效态提供「稍后重启 / 立即重启（二次确认）」手动入口，严守绝不自动重启。

- **全量离线验收**：共 139 项单测全部通过（`probe/` 28、`tools/` 8、`module/` 26、`:app:testDebugUnitTest` 77，无失败/错误/跳过）；`:app:assembleDebug` 与 `:app:assembleRelease`（含 R8 混淆、资源压缩与 `lintVitalRelease`）构建通过。

## v0.3.0 客户端迭代（已完成离线验收与真机端到端静态化实测）

客户端版本升级至 `v0.3.0`（`versionCode=3`），模块保持 `v0.1.0`（`versionCode=4`）未改动。本轮仅迭代客户端设备端静态化能力与引导，不变更发布契约与挂载策略。

1. **Native 静态化引擎**：固定 NDK r28c（`28.2.13676358`）与 CMake `3.22.1`，Gradle 下载并校验固定 SHA-256 的 HarfBuzz `15.2.0` 源码后编译 `hb-subset`（`harfbuzz-subset.cc` amalgamation，仅 `arm64-v8a`，链接参数 `-Wl,-z,max-page-size=16384` / `common-page-size=16384` 满足 16KB 页对齐）；JNI 桥接 `com.hyper.fonts.instancer.NativeFontInstancer` 暴露 `nativeInstantiate` 与 `nativeHarfBuzzVersion`，`proguard-rules.pro` 保留 JNI 类与方法名。
2. **设备端静态化强校验与去重导入闭环**：`com.hyper.fonts.instancer` 在普通应用私有目录离线生成单字面静态字体，无需 Root；对产物执行 SFNT 解析、单字面、无 `fvar` 等可变表残留、有效 `cmap`、混排样例覆盖与可部署性强校验，按原字体 + 固定轴坐标去重后导入字体库，并给出缺字告警。
3. **预览页一键静态化与部署跳转 UI**：锁定目标字重路径改为应用内直接执行设备端静态化，提供「生成静态字体并加入字体库」与「打开该静态字体去部署」一键跳转；原 `tools/font_inspector.py instantiate` 开发机命令行保留为高级折叠项。

- **全量离线验收**：共 155 项单测全部通过（`probe/` 28、`tools/` 8、`module/` 26、`:app:testDebugUnitTest` 93，无失败/错误/跳过）；`:app:assembleDebug` 与 `:app:assembleRelease`（含 R8 混淆、资源压缩与 `lintVitalRelease`）构建成功。
  - Debug APK `45,390,271` B（`lib/arm64-v8a/libhyperfonts_instancer.so` `3,859,400` B）；Release APK `5,078,925` B（`lib/arm64-v8a/libhyperfonts_instancer.so` `2,514,216` B）；仅 `arm64-v8a` ABI，除客户端自身静态化 `.so` 外仅有 Compose 依赖 `libandroidx.graphics.path.so`（`9,952` B）。
  - 对 Release APK 解出的 `libhyperfonts_instancer.so` 用 NDK `llvm-readelf -l` 复核：4 个 `LOAD` 段 `Align` 均为 `0x4000`（16KB）；`--dyn-syms` 中 `Java_com_hyper_fonts_instancer_NativeFontInstancer_nativeInstantiate` 与 `..._nativeHarfBuzzVersion` 导出完好；R8 `mapping.txt` 中 `com.hyper.fonts.instancer.NativeFontInstancer` 未改名，Release DEX 中两个 `native` 方法名与签名完好。
- **真机状态**：**已在小米 17 Pro Max 完成端到端静态化实测并通过**，详见下文「小米 17 Pro Max 端到端真机实测结论」。

## UI 改版与 ZIP 多字体导入增量（客户端源码仍为 v0.3.0，已完成真机端到端实测）

客户端源码仍为 `v0.3.0`（`versionCode=3`），模块保持 `v0.1.0`（`versionCode=4`）未改动。本轮仅迭代客户端界面与 ZIP 导入能力，不变更发布契约、挂载策略与自动重启红线；`v0.3.0` 设备端 `hb-subset` 静态化已完成真机端到端实测。

1. **Miuix `0.9.4` 规范界面重构**：统一 `12.dp` 卡片外边距 / `16.dp` 内边距 / `28.dp` 标题对齐线；主 Tab 使用 `MiuixScrollBehavior` 折叠大标题，二级页改用 `SmallTopAppBar`；原生居中悬浮底栏（`FloatingNavigationBar`）替代普通底部导航；`WindowBottomSheet` 内边距收紧至 `16.dp`；补充 `UiComponents.kt` 统一卡片、标签与重启二次确认弹窗样式。
2. **字体库体验优化**：激活/正在使用字体稳定置顶；卡片标题、样字与元信息直接按该字体自身样式渲染；移除卡片右箭头与底部 FAB，将 `+` 导入与搜索并排置于顶栏；导入/删除仅在失败时提示，成功静默刷新。
3. **模块状态与部署全面通俗化**：主视图使用通俗中文，并保持四类方案状态严格区分（初始基线 / 当前可见配置、当前生效、待生效、上一份已验证方案）；底层排障字段收入「技术诊断信息」底部抽屉。进入 App 后台静默一次性检查环境并缓存，后续应用字体直接复用缓存；详情页保存方案成功后自动收起抽屉并直接弹出重启二次确认弹窗，绝不自动重启。
4. **ZIP 多字体压缩包安全读取与单选提取导入**：新增 `FontArchiveInspector` + `ZipFontPickerSheet`，含 SFNT 魔数校验、`__MACOSX` / `._*` 过滤、Zip-Slip 路径穿越防护与 150 MB Zip-Bomb 防护。

- **全量离线验收**：共 170 项单测全部通过（`probe/` 28、`tools/` 8、`module/` 26、`:app:testDebugUnitTest` 108，无失败/错误/跳过）；`:app:assembleDebug` 与 `:app:assembleRelease`（含 R8 混淆、资源压缩与 `lintVitalRelease`）构建成功。
  - Debug APK `46,000,727` B；Release APK `5,341,217` B；Release `lib/arm64-v8a/libhyperfonts_instancer.so` `2,514,216` B，仅 `arm64-v8a` ABI，除客户端自身静态化 `.so` 外仅有 Compose 依赖 `libandroidx.graphics.path.so`。
  - 对 Release APK 解出的 `.so` 用 NDK `llvm-readelf -l` 复核：4 个 `LOAD` 段 `Align` 均为 `0x4000`（16KB）；`--dyn-syms` 中 `Java_com_hyper_fonts_instancer_NativeFontInstancer_nativeInstantiate` 与 `..._nativeHarfBuzzVersion` 导出完好；R8 `mapping.txt` 中 `com.hyper.fonts.instancer.NativeFontInstancer` 未改名。
- **真机状态**：本轮 UI 改版与 `v0.3.0` 设备端 `hb-subset` 静态化已在小米 17 Pro Max 完成端到端实测，详见下文「小米 17 Pro Max 端到端真机实测结论」。

## 本轮客户端 UI 三项重构增量（客户端源码仍为 v0.3.0，模块仍为 v0.1.0）

客户端源码仍为 `v0.3.0`（`versionCode=3`），模块保持 `v0.1.0`（`versionCode=4`）未改动；本轮仅迭代客户端界面呈现与交互，不变更发布契约、挂载策略与自动重启红线。

1. **模块状态页类 SukiSU 布局重构**（`7c3490e`）：顶部语义色 Hero 状态卡搭配右下角半裁剪状态圆圈图标；图标 + 双行信息流卡片；顶栏新增带二次确认的重启入口，绝不自动重启。
2. **字体详情页六分区综合预览样张**（`71120fb`）：接入中文 / 英文 / 韩文 / Emoji 表情 / 颜文字 / 数字&符号六分区，并取消预览样张截断限制。
3. **字体库卡片重构**（`fa92872`）：整卡统一点击，激活态语义边框与三态徽章，双行中英数展示舞台与去分割线紧凑元数据行。

- **全量离线验收（实际运行结果）**：共执行 170 项单测，169 项通过、1 项失败（`probe/` 28 项通过、`tools/` 8 项通过、`module/` 26 项中 25 项通过、`:app:testDebugUnitTest` 108 项通过，0 错误、0 跳过）。失败项为 `module/test_module.py` 的 `test_template_files_use_lf`：当前 Windows 检出启用 `core.autocrlf=true`，将仓库中以 LF 存储的 `module/template/bin/hyperfonts-ctl` 检出为 CRLF，触发 `CRLF/CR in template/bin/hyperfonts-ctl` 断言；`git ls-files --eol` 核实为 `i/lf w/crlf`，工作区无业务代码改动，属于检出环境行尾转换问题，非本轮 UI 变更引入。按约束未改动业务代码或 Git 配置。
- **构建验收**：`.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` 成功（含 R8 混淆、资源压缩与 `lintVitalRelease`）；`app/build/outputs/apk/debug/app-debug.apk` `45,619,855` B；`app/build/outputs/apk/release/app-release-unsigned.apk` `5,390,369` B。
- **真机 UI 精调与实测发现**：
  - 已在小米 17 Pro Max 覆盖安装最新 Debug APK 并完成真机目视验收：移除首页激活卡片绿框、改用 Miuix 原生 `Card(PressFeedbackType.Sink)`，大标题与右侧胶囊/删除按钮对齐并将「类型·大小·文件名」移至标题正下方、去除「可直接应用」标签；修复 `Scaffold` + `FloatingNavigationBar` `contentPadding` 透传与 `overScrollVertical()`，彻底消除悬浮岛底部空白裁切；启动/刷新检测到 `boot_promoted` 时后台自动静默执行 `verifyAfterReboot()`，消除每次换字体重启后的手动核验提示；模块状态页 Hero 卡改为淡彩底深色字 + 粗描边圆圈图标，下方改用 Miuix 原生 `BasicComponent` 拆分为「模块与权限」+「方案备份与检查」两张卡片，去除与 Hero 卡重复项。
  - **真机排查新发现两项待优化点（纳入下一阶段）**：① 部分第三方打包字体因自身 `hhea`/`OS/2` 垂直度量与字形轮廓中心偏低（实测较原版 `MiSansVF.ttf` 低约 43 UPM ≈ 4.3% em），在状态栏/胶囊等控件中视觉下沉，可评估增加可选「垂直基线/度量校准」；② Google Play / Instagram 等应用自带私有西文字体或静态字体触发 CJK 回退时，因仅单文件覆盖 `MiSansVF.ttf`，回退链会被未覆盖的 `MiSansJapaneseVF.ttf` / `MiSansTCVF.ttf` / `NotoSansCJK-Regular.ttc` 截胡，导致同句简繁字粗细混杂，可评估扩展安全可控的「多目标联动覆盖」。
  - 该阶段提出的两项待优化点（垂直基线校准、多目标联动覆盖）已于后续增量落地并完成真机实测；`v0.3.0` 设备端 `hb-subset` 静态化亦已完成真机端到端实测。

## 垂直基线校准与多目标联动覆盖增量（客户端源码仍为 v0.3.0，模块仍为 v0.1.0）

客户端源码仍为 `v0.3.0`（`versionCode=3`），模块保持 `v0.1.0`（`versionCode=4`）未改动；本轮仅迭代客户端能力，不变更发布契约、挂载策略与绝不自动重启红线。`v0.3.0` 设备端 `hb-subset` 静态化已完成真机端到端实测。

1. **垂直基线/度量校准**（`3f19fdb`）：新增纯 Kotlin `VerticalMetricsRewriter`，对单字面 TTF 的 `hhea` / `OS/2` 垂直度量（`ascender`、`descender`、`typo`/`win` 字段及 `head.checkSumAdjustment`）做 ±15% em 原位修补，`glyf` / `gvar` / hinting 等其余表逐字节复制，静态与可变 TTF 均支持且无需实例化、不改动源文件；`SfntParser` / `SfntModels` 扩展 `VerticalMetrics` 与无关表校验和兼容；`OnDeviceMetricsCalibrator` 在普通应用私有目录完成离线校准、强校验与按原字体 + 校准量去重导入闭环；字体详情页新增「基线校准」Tab（`BaselineCalibrationSection`），配合状态栏/胶囊实时预览直观核对下沉修正效果。
2. **多目标 `MiSans*VF.ttf` 联动覆盖**（`69d35c1`，真机驱动补齐 `b2fa772`）：复用现有 `v0.1.0` 模块 `stage-bundle`，不触碰 `.ttc`，不新增系统字体文件；`OverrideTargetPolicy` 定义 5 个白名单目标（`MiSansVF.ttf`、`MiSansTCVF.ttf`、`MiSansJapaneseVF.ttf`、`MiSansKoreanVF.ttf`、`MiSansLatinVF.ttf`）与 3 档预设「仅主字体 / 简繁日韩联动（推荐，4 目标） / 全联动含拉丁（5 目标）」，按设备只读存在性检查自动跳过缺失目标并提示；`FontSchemePublisher` 按解析后的目标集合构造 bundle 并返回 `deployedTargets` / `skippedTargets`，部署抽屉新增「覆盖范围」选择器。

- **全量离线验收（实际运行结果）**：共执行 198 项单测，197 项通过、1 项失败（`probe/` 28 项全部通过、`tools/` 8 项全部通过、`module/` 26 项中 25 项通过、`:app:testDebugUnitTest` 136 项全部通过，0 错误、0 跳过）。失败项为 `module/test_module.py` 的 `test_template_files_use_lf`：Windows 检出启用 `core.autocrlf=true`，`git ls-files --eol` 核实 `module/template/bin/hyperfonts-ctl` 为 `i/lf w/crlf`，工作区检出 CRLF 触发断言，属检出环境行尾转换问题而非本轮变更引入；按约束未改动 `module/` 或 Git 配置。
- **构建验收**：`.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --console=plain` 成功（含 R8 混淆、资源压缩与 `lintVitalRelease`）；`app/build/outputs/apk/debug/app-debug.apk` `46,373,315` B；`app/build/outputs/apk/release/app-release-unsigned.apk` `5,439,521` B。

### 小米 17 Pro Max 端到端真机实测结论（脱敏）

- **v0.3.0 设备端 HarfBuzz `hb-subset` 静态化真机闭环通过**：通过 SAF 导入出厂可变字体（`19.2 MB`，`20,093,424 B`），选择 `Light (wght=250)`，ARM64 16KB 对齐 `libhyperfonts_instancer.so` 无 Root 离线静态化生成 `8.6 MB`（`8,977,968 B`、`TTF · READY`）单字面静态字体；强校验导入、重复生成去重提示、一键跳转详情页验证 `fvar` 移除与细字重渲染全部通过。
- **多目标 `MiSans*VF.ttf` 联动覆盖真机实证与 `MiSansKoreanVF.ttf` 补齐（`b2fa772`）**：
  - 普通应用沙盒确认 `/product/fonts/MiSans*.ttf` 全部非 Root 可读，无 SELinux 阻断。
  - 实测仅覆盖 `MiSansVF` / `MiSansTCVF` / `MiSansJapaneseVF` 3 目标时，Google Play 与 Instagram 仍出现同句汉字粗细混杂；经 `/proc/<pid>/maps` 与 `hyper_font_fallback.xml` 实证，`<family lang="ko">` 对应的 `/product/fonts/MiSansKoreanVF.ttf` 排在 `zh-Hant` 之前并截胡中韩共用汉字。
  - 客户端将 `MiSansKoreanVF.ttf` 纳入白名单与「简繁日韩联动（推荐）」4 目标及「全联动含拉丁」5 目标（复用现有 `v0.1.0` 模块，未改动 `module/`）；重装并重启后 `hyperfonts-ctl verify = VERIFIED`，自动静默核验通过，非 Root 核对 4 目标 SHA-256 全部命中、`MiSansLatinVF.ttf` 保持出厂；Google Play 与 Instagram 实拍确认汉字粗细 100% 统一。
- **垂直基线校准真机像素级实测与 `glyf` 轮廓自动诊断（`f3013f5`）**：
  - 初次对原版第三方字体盲选 `+4.3%` 后，经 5x 放大像素测量发现电池百分比数字（上 `6px` / 下 `10px`）与蓝色「正在使用」胶囊（上 `12px` / 下 `16px`）均偏上 `4px`；离线 `glyf` 分析证实单字体控件居中取决于 `hhea 行框中心 − 字体自身 glyf 轮廓中心`，而非与 `MiSansVF` 行框中心的绝对差。
  - 升级 `SfntParser` 对 `glyf` 仅按 10 字节头随机采样常用汉字与数字几何中心，计算偏移与综合推荐值取代误导性硬编码 `+4.3%` 预设；对原版字体自动推荐 `-2.0%`（下移 `20 UPM`）校准并重启生效后，5x 像素复核电池数字（上 `8px` / 下 `8px`）与蓝色「正在使用」胶囊（上 `14px` / 下 `14px`）均实现 `0px` 绝对居中，新校准产物自动诊断为「已基本居中，通常无需校准」。
  - 实证边界：HyperOS 4 SystemUI 左侧状态栏时钟字体样式与字重随覆盖字体改变，但垂直位置在 `63 UPM`（`+4.3%` → `-2.0%`）跨度下零位移，表明其不响应 `hhea`/`OS/2` 垂直度量修补。
  - **真机 UI 细节修复（`f3013f5`）**：详情页 4 个 Tab 精简为「`粗细 / 基线 / 覆盖 / 信息`」消除省略号截断；新增 `detailTitleOf` 区分派生字体（校准/静态化）在详情页标题栏与部署确认页中的显示名，真机复核通过。
- **最终全量离线验收数据**：共执行 202 项单测，201 项通过、1 项失败（`probe/` 28 项全部通过、`tools/` 8 项全部通过、`module/` 26 项中 25 项通过、`:app:testDebugUnitTest` 140 项全部通过，0 错误、0 跳过）。失败项为 `module/test_module.py` 的 `test_template_files_use_lf`：Windows 检出启用 `core.autocrlf=true`，`git ls-files --eol` 核实 `module/template/bin/hyperfonts-ctl` 为 `i/lf w/crlf`，工作区 CRLF 触发断言，属检出环境行尾转换问题而非本轮变更引入；按约束未改动 `module/` 或 Git 配置。`.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --console=plain` 构建成功（含 R8 混淆、资源压缩与 `lintVitalRelease`）；`app/build/outputs/apk/debug/app-debug.apk` `46,378,447` B，`app/build/outputs/apk/release/app-release-unsigned.apk` `5,455,905` B。

## 客户端交互与视觉优化增量（客户端源码仍为 v0.3.0，模块仍为 v0.1.0）

客户端源码仍为 `v0.3.0`（`versionCode=3`），模块保持 `v0.1.0`（`versionCode=4`）未改动；本轮仅迭代客户端交互与视觉，不变更发布契约、挂载策略与绝不自动重启红线。4 项改动均已同步 `origin/main`：

1. **自适应启动图标重设计**（`ea46f93`）：深海钴蓝斜向渐变背景 + 左粗右细几何 `H` 与中央微调滑轨圆珠前景，新增 `ic_launcher_monochrome.xml` 单色主题图标并接入 `ic_launcher.xml` / `ic_launcher_round.xml`。
2. **字体调整后原字体删除询问**（`444c3dd`）：设备端静态化 / 垂直基线校准成功后弹窗询问是否删除修改前的本地原字体，含原字体正处于系统使用态的安全提示，确认删除后自动切换至新生成字体详情页；新增 `PostAdjustCleanup` 与单测。
3. **模块状态页副文本颜色调淡**（`ec44346`）：基于 Miuix `0.9.4` 半透明 `onSurfaceVariantSummary` 按比例衰减 alpha，高亮错误项保持红色；新增 `MutedSummaryColorTest`。
4. **模块状态页与 Hero 状态卡展示待生效方案字体名称**（`b3a94a6`）：不改动 `module/`，优先只读解析 `releases/<releaseId>/manifest.tsv` 主字体 SHA-256 匹配本地字体库，其次回退应用私有 `SchemeLabelStore` 持久化标签；新增 `ReleaseManifestParser` 与相关单测。

- **全量离线验收（实际运行结果）**：共执行 221 项单测，220 项通过、1 项失败（`probe/` 28 项全部通过、`tools/` 8 项全部通过、`module/` 26 项中 25 项通过、`:app:testDebugUnitTest` 159 项全部通过，0 错误、0 跳过）。失败项为 `module/test_module.py` 的 `test_template_files_use_lf`：Windows 检出启用 `core.autocrlf=true`，`git ls-files --eol` 核实 `module/template/bin/hyperfonts-ctl` 为 `i/lf w/crlf`，工作区 CRLF 触发断言，属检出环境行尾转换问题而非本轮变更引入；按约束未改动 `module/` 或 Git 配置。
- **构建验收**：`.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --console=plain` 成功（含 R8 混淆、资源压缩与 `lintVitalRelease`）；`app/build/outputs/apk/debug/app-debug.apk` `46,400,809` B；`app/build/outputs/apk/release/app-release-unsigned.apk` `5,459,681` B。

## 已完成决策

- 包名 / Application ID / Namespace：`com.hyper.fonts`。
- 客户端 UI：Kotlin + Jetpack Compose + Miuix 组件库（`top.yukonga.miuix.kmp`），配合 `libsu` 与 Android 原生 `Typeface`。
- API 策略：直接面向高版本 API（`minSdk = 37` / `targetSdk = 37` / `compileSdk = 37.1`，不做旧版兼容包袱；`compileSdk = 37.1` 用于满足 Compose 1.13.1 AAR 元数据 `minorApiLevel = 1` 要求）。
- M2 客户端边界：字体导入落在普通应用私有目录（SAF + SHA-256 去重），实时预览使用 Android 原生 `Typeface.Builder` / `FontVariationAxis`；客户端通过 `libsu` 仅调用 `hyperfonts-ctl` 白名单只读命令，运行期不写系统分区、模块目录或 `/data/fonts`。
- 编排模型链：主控 Gemini Neon Reasoning `Medium`；执行子代理按 6 档顺序回退（`hy4.1-flash` → `hy4.1-flash-paid` → `glm-5.3-flash` → `deepseek-v4.1-flash` → `gpt-6-luna` → `gemini-helium`），详见 `AGENTS.md` 第 0 节。
- 调度规则：执行子代理默认严格串行（同一时间仅 1 个），避免频控与文件冲突；主控不编写业务代码、不执行 Gradle 测试/打包。
- 隐私边界：`local/`、`probe/out/` 与字体二进制全部忽略，公开仓库仅存脱敏结论。
- M1 发布与覆盖策略：运行期只写 `pending`、开机 `post-fs-data`（先于元模块 `metamount.sh`）校验并安全切换载荷，CLI 运行期不改动 `$MOD_DIR/system`；同名覆盖单个实体文件 `/product/fonts/MiSansVF.ttf` 可行，主用 `Hybrid Mount 6.3.0` VFS 规则（`[rules.hyperfonts] default_mode = "vfs"`）规避 `kernel_umount`；生效判据以非 Root 校验值、`/proc/<pid>/maps` 与界面目视为准，不使用 `dumpsys font`。
- HyperOS 4 字重链路：真机实证 `/product/etc/misans_variable_fonts.xml` 通过 `operation="prepend"` 与 `supportedAxes="wght"` 声明动态可变字体，并由 `key_miui_font_weight_scale` 动态选轴；仅改写 `hyper_fonts.xml` / `hyper_font_fallback.xml` 的 `stylevalue` 无法改变 `MiSansVF.ttf` 实际渲染粗细。该渲染链路与粗细滑块联动移交 M4 专项评估。
- M4 指纹判定：`record-baseline` 复用 `effective_config_fingerprint`，避免活跃 XML 覆盖被误认为系统基线；OTA 指纹变化时拒绝暂存并隔离过期 release。
- M4 元模块兼容：无 VFS 支持时可用 `overlay + disable_umount = true` 绕过 `kernel_umount`，但全局关闭 umount 隐藏会降低其他模块的 Root 隐蔽性；优先使用 `[rules.hyperfonts] default_mode = "vfs"`。
- M4 字重与覆盖优先级：保留滑块联动用可变 TTF 单文件覆盖，锁定字重用离线 `instantiate` 静态化后单文件覆盖；主题管理器字体覆盖高于 VFS，需由 `preflight` 阻断发布。
- v0.2.0 客户端交付：仅升级客户端至 `v0.2.0`（`versionCode=2`），模块仍为 `v0.1.0`（`versionCode=4`）；全量离线验收 139 项单测与 Debug/Release 构建全部通过，绝不自动重启。
- v0.3.0 设备端静态化：固定 NDK r28c（`28.2.13676358`）、CMake `3.22.1` 与 SHA-256 校验的 HarfBuzz `15.2.0` `hb-subset`（仅 `arm64-v8a`、16KB 对齐），在普通应用私有目录离线静态化并强校验后去重导入，无需 Root；开发机 `tools/font_inspector.py instantiate` 保留为高级折叠项；模块仍为 `v0.1.0`（`versionCode=4`），绝不自动重启。
- v0.3.0 验收边界：155 项全量离线单测与 Debug/Release 构建（含 `.so` 16KB 对齐与 JNI/R8 复核）全部通过；已在小米 17 Pro Max 完成端到端真机实测（SAF 导入 `20,093,424 B` 出厂可变字体 → `wght=250` 无 Root 静态化生成 `8,977,968 B` 单字面静态字体 → 强校验导入、去重提示、一键跳转与 `fvar` 移除/细字重渲染复核通过）。
- UI 改版与 ZIP 导入交互决策：启动后台静默一次性环境检查并缓存，后续应用字体直接复用缓存；详情保存方案成功后自动收起抽屉并弹出重启二次确认弹窗，绝不自动重启；ZIP 导入仅做安全单选提取，不自动部署。
- 垂直基线校准决策（`3f19fdb`，真机驱动升级 `f3013f5`）：仅做单字面 TTF 的 `hhea`/`OS/2` 垂直度量可选修补（±15% em），其余表逐字节复制且源文件只读；校准产物在普通应用私有目录强校验后去重导入，不触碰系统分区与 Root；真机像素实测证实控件居中取决于 `hhea 行框中心 − 字体自身 glyf 轮廓中心`，据此升级 `SfntParser` 按 `glyf` 10 字节头采样常用汉字与数字几何中心自动推荐校准量，取代硬编码 `+4.3%` 预设；实测 `-2.0%` 校准后状态栏电池数字与蓝色胶囊均 `0px` 绝对居中，已完成真机端到端验收。
- 多目标联动覆盖决策（`69d35c1`，真机驱动补齐 `b2fa772`）：复用 `v0.1.0` 模块 `stage-bundle` 白名单目标，不触碰 `.ttc`、不创建新系统字体文件；真机实证 `<family lang="ko">` 的 `MiSansKoreanVF.ttf` 排在 `zh-Hant` 之前截胡中韩共用汉字，故纳入白名单并将预设调整为「仅主字体 / 简繁日韩联动（推荐，4 目标） / 全联动含拉丁（5 目标）」，按设备只读存在性解析、缺失目标自动跳过并告警，绝不自动重启；实测 `verify = VERIFIED` 且 Google Play / Instagram 汉字粗细 100% 统一，已完成真机端到端验收。

## 待办清单

### M0（已完成）

- [x] 按 `docs/device-validation.md` 第一阶段执行只读探测，记录系统构建版本、SukiSU Ultra 与元模块信息。
- [x] 核验 `/system/etc/fonts.xml`、`fonts_customization.xml` 与各字体目录的引用关系，区分「文件存在 / 配置引用 / 运行时验证」。
- [x] 实现 `probe/run_probe.py` 与离线字体解析器，补齐 `python -m unittest discover -s probe -v` 单测。
- [x] 将本地未脱敏原始报告、系统字体与用户字体放入 `local/`，向 `docs/` 输出脱敏结论（[docs/m0-probe-report.md](./docs/m0-probe-report.md)）；覆盖策略留待 M1 实测确定。

### M1（已完成）

- [x] 用户决策：切回系统默认字体态后补采只读基线，确认 App 外禁用模块与恢复方式。
- [x] 建立 `module/` 普通模块骨架与受限管理 CLI，验证三条候选路径挂载支持性及运行中文件更新对已挂载视图的影响（双重隔离实证）。
- [x] 按 `docs/device-validation.md` 第二、三阶段完成撤销、重启生效、挂载来源与显示验收，以及 App 外禁用恢复；定位 `kernel_umount` 并落地 VFS 对策。
- [x] 确定同名覆盖 `/product/fonts/MiSansVF.ttf` 策略，解开 `dumpsys font` 与 XML 配置差异对应的运行时生效路径；输出脱敏结论 [docs/m1-validation-report.md](./docs/m1-validation-report.md)。

### M2（已完成）

- [x] 建立 `app/` Android 工程（Kotlin + Compose + Miuix + `libsu`），实现 SAF 字体导入、SFNT/OTF/TTC 元数据解析与实时预览。
- [x] 设计客户端与 `hyperfonts-ctl` 的暂存/发布/撤销交互边界，衔接 M1 已验证的 VFS 后端；完成 JVM 单测、`:app:assembleDebug` 构建安装及真机亮屏交互、Root 授权只读核对验收，并修复实测发现的 4 项问题。

### 后续阶段

- [x] M3 代码与工具实现、全量离线验收与打包（`module/` 原子暂存与开机快照、`com.hyper.fonts.scheme` 方案与 XML 副本引擎、`FontSchemePublisher` 与受限网关、Miuix 界面闭环、`tools/font_inspector.py`，122 项离线单测与 Debug/Release/M3 模块包通过）。
- [x] M3 真机刷入 `hyperfonts-m3.zip` 与重启闭环实测：记录基线与 XML 快照、发布方案、重启前撤销、重启后非 Root 核验、恢复系统默认与回退上一份已验证方案；报告见 [docs/m3-validation-report.md](./docs/m3-validation-report.md)。
- [x] M4 可变字体专项验证：手动拖动 HyperOS 粗细滑块并验证可变字体轴联动；评估 `misans_variable_fonts.xml` 覆盖与字体轴默认值改写方案。
- [x] M4 覆盖优先级验证：主题管理器覆盖开启时，验证其与 Systemless VFS 模块的优先级及暂存阻断。
- [x] M4 稳定性验证：配置指纹变化复扫（OTA 模拟）、暂存异常注入，以及非 VFS 元模块绕过 `kernel_umount` 的兼容性。
- [x] M4 发布准备：同步 `module.prop` 版本号与 `README.md` 项目状态，并完成最终发布检查。
- [x] v0.2.0 客户端迭代与全量离线验收：客户端升级 `v0.2.0`（`versionCode=2`），兼容通道/只读状态识别、字重策略 UI 对齐 M4 实证、字体库生效高亮与二次确认手动重启入口；139 项离线单测（`probe/` 28 + `tools/` 8 + `module/` 26 + `:app:testDebugUnitTest` 77）及 Debug/Release 构建全部通过。
- [x] v0.3.0 客户端迭代与全量离线验收：客户端升级 `v0.3.0`（`versionCode=3`），设备端 HarfBuzz `hb-subset` 静态化引擎、强校验与去重导入闭环、预览页一键静态化与部署跳转 UI；155 项离线单测（`probe/` 28 + `tools/` 8 + `module/` 26 + `:app:testDebugUnitTest` 93）及 Debug/Release 构建（含 `.so` 16KB 对齐与 JNI/R8 复核）全部通过。
- [x] UI 改版与 ZIP 多字体导入增量与全量离线验收：客户端源码仍为 v0.3.0、模块仍为 v0.1.0（`versionCode=4`），Miuix `0.9.4` 界面重构、字体库体验优化、模块状态通俗化与 ZIP 安全单选提取导入；170 项离线单测（`probe/` 28 + `tools/` 8 + `module/` 26 + `:app:testDebugUnitTest` 108）及 Debug/Release 构建（含 `.so` 16KB 对齐与 JNI/R8 复核）全部通过。
- [x] v0.3.0 真机端到端静态化实测：在小米 17 Pro Max 上验证设备端静态化生成（出厂可变字体 `20,093,424 B` → `wght=250` 静态字体 `8,977,968 B`）、强校验导入、去重提示、一键跳转部署与 `fvar` 移除/细字重渲染复核全部通过。
- [x] 字体垂直基线/度量校准（`3f19fdb` + `f3013f5`，已完成真机端到端实测）：针对第三方字体垂直居中偏差实现纯 Kotlin 可选垂直度量校准器、强校验去重导入闭环、详情页「基线校准」Tab 与 `glyf` 轮廓自动诊断；实测 `-2.0%` 校准后电池数字与蓝色胶囊 `0px` 绝对居中，并确认 SystemUI 左侧时钟不响应垂直度量修补。
- [x] 多目标字体联动覆盖（`69d35c1` + `b2fa772`，已完成真机端到端实测）：针对 Google Play / Instagram 等应用 CJK 回退截胡问题，在安全白名单与复用 `stage-bundle` 前提下补齐 `MiSansKoreanVF.ttf` 并实现「仅主字体 / 简繁日韩联动（推荐） / 全联动含拉丁」3 档策略；重启后 `verify = VERIFIED`、4 目标 SHA-256 命中、跨应用汉字粗细 100% 统一。
- [x] 客户端交互与视觉优化与全量离线验收（`ea46f93` / `444c3dd` / `ec44346` / `b3a94a6`，客户端源码仍为 v0.3.0、模块仍为 v0.1.0）：自适应启动图标与单色主题图标、调整后原字体删除询问、模块状态页副文本淡化、待生效方案字体名称展示；221 项离线单测（220 项通过，1 项已知 Windows `core.autocrlf` 行尾失败）及 Debug/Release 构建全部通过。
