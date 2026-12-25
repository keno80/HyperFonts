# HyperFonts · 进度跟踪

> 里程碑路线：M0 → M4。每次完成里程碑、重要修复或关键决策后同步更新本文件。

## 里程碑路线

| 里程碑 | 目标 | 状态 |
| :--- | :--- | :--- |
| M0 | 仓库骨架、工程规范与真机只读探测（确认字体布局、主题覆盖、元模块行为） | 已完成 |
| M1 | 最小 Systemless 挂载验证：单文件覆盖、撤销、重启生效与显示验收 | 已完成 |
| M2 | Android 客户端基础：字体导入、元数据解析与实时预览 | 下一阶段 · 待开始 |
| M3 | 方案发布与恢复：独立暂存、完整校验、字重映射、重启生效与系统字体恢复 | 待开始 |
| M4 | 稳定性验收：异常处理、配置指纹变化复扫、完整真机验证与发布准备 | 待开始 |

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

## 当前阶段：M2 · Android 客户端基础

- 建立 `app/` Android 工程（Kotlin + Jetpack Compose + Miuix + `libsu`），实现字体导入、元数据解析与实时预览。
- 基于 M1 已验证的 VFS 后端与 `post-fs-data` 发布机制，设计客户端与 `hyperfonts-ctl` 的暂存/发布/撤销交互边界；继续保留 M1 未知项待后续阶段实测。

## 已完成决策

- 包名 / Application ID / Namespace：`com.hyper.fonts`。
- 客户端 UI：Kotlin + Jetpack Compose + Miuix 组件库（`top.yukonga.miuix.kmp`），配合 `libsu` 与 Android 原生 `Typeface`。
- API 策略：直接面向高版本 API（`compileSdk = 37` / `targetSdk = 37`，`minSdk` 直接取高版本 API，不做旧版兼容包袱）。
- 编排模型链：主控 Gemini Neon Reasoning `Medium`；执行子代理按 6 档顺序回退（`hy4.1-flash` → `hy4.1-flash-paid` → `glm-5.3-flash` → `deepseek-v4.1-flash` → `gpt-6-luna` → `gemini-helium`），详见 `AGENTS.md` 第 0 节。
- 调度规则：执行子代理默认严格串行（同一时间仅 1 个），避免频控与文件冲突；主控不编写业务代码、不执行 Gradle 测试/打包。
- 隐私边界：`local/`、`probe/out/` 与字体二进制全部忽略，公开仓库仅存脱敏结论。
- M1 发布与覆盖策略：运行期只写 `pending`、开机 `post-fs-data`（先于元模块 `metamount.sh`）校验并安全切换载荷，CLI 运行期不改动 `$MOD_DIR/system`；同名覆盖单个实体文件 `/product/fonts/MiSansVF.ttf` 可行，主用 `Hybrid Mount 6.3.0` VFS 规则（`[rules.hyperfonts] default_mode = "vfs"`）规避 `kernel_umount`；生效判据以非 Root 校验值、`/proc/<pid>/maps` 与界面目视为准，不使用 `dumpsys font`。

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

### M2（下一步）

- [ ] 建立 `app/` Android 工程与 `tools/` 开发机辅助工具，实现字体导入、元数据解析与实时预览。
- [ ] 设计客户端与 `hyperfonts-ctl` 的暂存/发布/撤销交互边界，衔接 M1 已验证的 VFS 后端。

### 后续阶段

- [ ] M3/M4 实测主题覆盖优先级、粗细滑块与可变字体 `wght` 联动、配置副本挂载与回退、非 VFS 绕过 `kernel_umount` 兼容性，以及暂存异常注入与配置指纹变化复扫。
