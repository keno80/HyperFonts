# M0 真机只读探测结论报告（脱敏）

> 阶段：M0 收尾 · 只读探测，未写入、未挂载、未切主题、未重启。
> 目标设备：小米 17 Pro Max（`2509FPN0BC` / `popsicle`），Android 17 / API 37 / HyperOS `OS4.0`。
> 构建显示版本与指纹已脱敏；原始未脱敏报告、完整挂载日志与字体二进制仅保存在本地 `local/`，不进入公开仓库。

## 1. 证据分级与探测口径

本报告每条结论均标注证据类型，未知项一律保留「未知」，不由推测补全：

| 证据类型 | 含义 | 可证明 / 不可证明 |
| :--- | :--- | :--- |
| **文件存在** | 路径存在性、文件类型、大小、符号链接指向、目录内容 | 可证明对象在文件系统中可见；不可证明是否被系统实际加载 |
| **配置引用** | XML 字体配置、属性键、脚本与配置文件中的声明与引用 | 可声明「配置期望」；不可证明运行时加载结果 |
| **运行时验证** | Root 环境命令、`dumpsys font`、`settings`、`getprop` 等运行时输出 | 可证明当下运行态；不可证明重启后或切换主题后的行为 |

离线 SFNT 解析与本地 SHA-256 校验作为「文件存在」的补充证据，用于确认文件本身的内容属性。

## 2. 设备、Root 与元模块环境

### 2.1 设备与系统（运行时验证 / 脱敏）

- 机型与代号：`2509FPN0BC` / `popsicle`（小米 17 Pro Max）。
- 系统版本：Android 17 / API 37 / HyperOS `OS4.0`；构建显示版本与指纹脱敏，不记录。

### 2.2 Root 环境（运行时验证）

- SukiSU Ultra / KernelSU：`su -v = 4.2.1-2-gdfae9237:KernelSU`，`su -V = 40994`。
- `ksud 4.2.1-2-gdfae9237 (uapi: 5)`，二进制位于 `/data/adb/ksud`。

### 2.3 元模块（文件存在 + 配置引用）

- 活跃元模块路径：`/data/adb/metamodule` → `/data/adb/modules/hybrid_mount`（`id = hybrid_mount`，`enabled = true`）。
- 元模块脚本：`metainstall.sh`、`metamount.sh`、`metauninstall.sh`、`service.sh`。
- 配置文件 `/data/adb/modules/hybrid_mount/config.toml`：
  - `default_mode = "overlay"`
  - `overlay_mode = "ext4"`
  - `moduledir = "/data/adb/modules"`
  - `mountsource = "KSU"`
- `metamount.sh` 启动行为（配置引用）：执行 `hybrid-mount` 二进制，退出码为 `0` 后调用 `/data/adb/ksud kernel notify-module-mounted`。
- 元模块名称与版本号：**未知**。实测其 `module.prop` 为 297 字节全零填充，`ksud module list` 亦无法读取 `name`/`version`。
- 其他字体覆盖模块：已扫描全部已安装 Root 模块，**未发现其他包含字体或字体配置覆盖路径的 Root 模块**（不记录模块名称与数量清单）。

## 3. 当前主题覆盖与基线判定（关键结论）

| 证据类型 | 观测事实 |
| :--- | :--- |
| 文件存在 | `/data/system/theme/fonts/` 存在并包含主题字体文件：主文件 `Roboto-Regular.ttf`（17.5 MB），另有 16 个 `Roboto-*.ttf` / `Miui-*.ttf` / `MiuiEx-*.ttf` 均软链指向该文件。 |
| 文件存在 | `/data/system/fonts/theme_webview/` 存在，提供 3 条桥接符号链接：`Roboto-Regular.ttf` → `/data/system/theme/fonts/Roboto-Regular.ttf`；`fonts.xml` → `/system_ext/etc/hyper_fonts.xml`；`font_fallback.xml` → `/system_ext/etc/hyper_font_fallback.xml`。 |
| 文件存在 | `/system/fonts/MiSansVF_Overlay.ttf` 为符号链接，指向 `/data/system/fonts/theme_webview/Roboto-Regular.ttf`，最终指向 `/data/system/theme/fonts/Roboto-Regular.ttf`。 |
| 文件存在（离线解析） | 当前可见的 `/system/fonts/MiSansVF_Overlay.ttf` 经本地 SHA-256 校验一致后解析为第三方静态主题字体：非可变字体、无 `fvar` 轴、`usWeightClass = 400`，混排样张覆盖 45/46。 |
| 运行时验证 | `ro.miui.ui.font.theme_apply = true`。 |

**判定**：当前设备处于**主题管理器字体覆盖态**。本次扫描结果只能记为**当前可见配置**，**不得认定为出厂基线**。在启用主题字体时，主题管理器覆盖与 Systemless 模块挂载的实际优先级关系仍为**未知**，须在 M1 实测。

## 4. 候选路径存在性与 XML 配置引用链

### 4.1 候选路径存在性（文件存在）

| 状态 | 路径 |
| :--- | :--- |
| 存在 | `/system/etc/fonts.xml`、`/system/etc/font_fallback.xml`、`/system_ext/etc/hyper_fonts.xml`、`/system_ext/etc/hyper_font_fallback.xml`、`/system_ext/etc/miui_fonts.xml`、`/system_ext/etc/miui_font_fallback.xml`、`/product/etc/mi_fonts_customization.xml`、`/product/etc/misans_variable_fonts.xml` |
| 存在 | `/system/fonts`、`/product/fonts`、`/data/fonts`、`/data/fonts/files`（目录为空）、`/data/system/theme/fonts`、`/data/system/fonts/theme_webview` |
| 未发现 | `/product/etc/fonts_customization.xml`、`/system_ext/fonts`、`/vendor/fonts`、`/mi_ext/fonts`、`/mi_ext/product/fonts` |

- 字体文件总数：310 个（含 `/system/fonts` 中大量指向 `/product/fonts` 的符号链接）。
- `/data/fonts/files` 为空目录，未观测到系统字体更新写入的可见字体。

### 4.2 XML 符号链接桥接链（文件存在 + 配置引用）

- `/system/etc/fonts.xml` → `/data/system/fonts/theme_webview/fonts.xml` → `/system_ext/etc/hyper_fonts.xml`（143 家族 / 651 字体引用）。
- `/system/etc/font_fallback.xml` → `/data/system/fonts/theme_webview/font_fallback.xml` → `/system_ext/etc/hyper_font_fallback.xml`（144 家族 / 438 字体引用）。
- `/product/etc/mi_fonts_customization.xml`：由 `ro.miui.ui.font.mi_fonts_customization_xml` 指定（85 家族 / 319 引用）。
- `/product/etc/misans_variable_fonts.xml`：`<fonts-modification version="1">`，20 个语言家族通过 `operation="prepend"` 与 `supportedAxes="wght"` 注册各语言 `MiSans*VF.ttf`。
- `/system_ext/etc/miui_fonts.xml` 与 `/system_ext/etc/miui_font_fallback.xml` 存在，但**是否在某些场景下被切换引用：未知**。

## 5. 核心候选字体与可变轴

### 5.1 系统实际配置引用 MiSans（文件存在 + 配置引用）

- 所有 `/system/fonts/MiSans*.ttf`（除 `MiSansVF_Overlay.ttf` 外）均软链至 `/product/fonts/MiSans*.ttf`。
- 主 `sans-serif`（`hyper_fonts.xml` 与 `hyper_font_fallback.xml`）：引用 `MiSansVF_Overlay.ttf`，11 档字重 `100/200/300/350/400/500/600/700/800/900/950` 映射到 `<axis tag="wght" stylevalue="150/200/250/305/330/380/450/450/520/630/700"/>`。
- 默认无名拉丁家族：引用 `MiSansLatinVF.ttf`，使用同上 11 档 `wght` 映射；TTF，`wght: 150.0~700.0`，默认 `330.0`。
- 中文简体（`zh-Hans`）：首选 `MiSansVF.ttf`，使用同上 11 档 `wght` 映射；TTF，20.09 MB，`wght: 150.0~700.0`，默认 `330.0`，混排样例覆盖 44/46；回退 `NotoSansCJK-Regular.ttc`（index=2）与 `NotoSerifCJK-Regular.ttc`（index=2）。
- 中文生僻字扩展（`lang="zh"`）：`MiSansL3.otf`，OTF，14.73 MB，静态无 `fvar`；`dumpsys font` 中作为 `Fallback Family [1]: lang="zh"`。
- 中文繁体（`zh-Hant,zh-Bopo`）：首选 `MiSansTCVF.ttf`，TTF，9.92 MB，`wght: 150.0~700.0`，默认 `330.0`，覆盖 43/46；回退 `NotoSansCJK-Regular.ttc`（index=3）。
- 数字：**未见独立数字家族配置**，随 `sans-serif` / `MiSansLatinVF` / `MiSansVF` 渲染。
- 等宽（`monospace` / `serif-monospace`）：`DroidSansMono.ttf`、`CutiveMono.ttf`。
- 符号：`NotoSansSymbols-Regular-Subsetted.ttf`、`NotoSansSymbols-Regular-Subsetted2.ttf`。
- Emoji：`NotoColorEmoji.ttf`、`NotoColorEmojiFlags.ttf`、`NotoColorEmojiLegacy.ttf`。
- HyperOS 别名：`miui-thin/light/bold`、`mipro-thin/extralight/light/normal/medium/demibold/semibold/bold/heavy` 均指向 `sans-serif`（weight 100~950）。

### 5.2 字重映射核对表（配置引用 + 离线 SFNT 解析）

| 系统请求 weight | 100 | 200 | 300 | 350 | 400 | 500 | 600 | 700 | 800 | 900 | 950 |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| `wght` stylevalue | 150 | 200 | 250 | 305 | 330 | 380 | 450 | 450 | 520 | 630 | 700 |

> 注意：当前 `MiSansVF_Overlay.ttf` 被主题字体覆盖，为静态 `usWeightClass = 400` 字体；上述 11 档 `wght` 映射仅存在于 XML 配置层，不表示当前可见文件能响应轴变化。

## 6. 运行时验证证据与明确未知项

### 6.1 运行时验证

- `dumpsys font`（420 行）：`FontManagerService` 报告 `Named Family (sans-serif)` 为 `Roboto-Regular.ttf`，`Fallback Family [1]: lang="zh"` 为 `/system/fonts/MiSansL3.otf`。该结果与 `/system/etc/font_fallback.xml` 中的 `MiSansVF_Overlay.ttf` 存在差异，说明 HyperOS 框架层存在独立/定制字体加载逻辑，需在 M1 实测运行时生效路径。
- `settings list system/secure`：`font_scale = 1.0`、`device_font_scale = 1.0`、`key_miui_font_weight_scale = 50`（HyperOS 字体粗细滑块设置键）、`key_barrage_font_size_scale_level = 2`、`accessibility_captioning_font_scale = 1`。
- `getprop`：`ro.miui.ui.font.mi_font_path = /system/fonts/MiSansVF.ttf`、`ro.miui.ui.font.mi_fonts_customization_xml = /product/etc/mi_fonts_customization.xml`、`ro.miui.ui.font.theme_apply = true`、`ro.miui.ui.font.version = 3`、`ro.miui.ui.fonttype = mipro`。

### 6.2 保持「未知」的事项（M1/M2 真机验证，严禁推测）

1. `hybrid_mount` 元模块对 `/system/fonts`（特别是覆盖软链 `MiSansVF_Overlay.ttf`）、`/product/fonts`（覆盖实体文件 `MiSansVF.ttf`）及 `/system_ext/etc`（挂载配置副本）的实际挂载行为与是否支持。
2. 修改 `/data/adb/modules/hyperfonts/` 下文件后，在 `hybrid_mount`（`overlay` + `ext4`）下是否会立即影响当前已挂载视图（决定重启生效的暂存/发布切换机制）。
3. 主题字体开启状态下，模块挂载覆盖与主题管理器覆盖的实际优先级关系。
4. `key_miui_font_weight_scale` 粗细滑块与自定义可变轴映射的实际渲染联动效果。
5. `hybrid_mount` 元模块的准确名称与版本号（因 `module.prop` 零填充）。

## 7. 与 `docs/device-validation.md` 第一阶段逐项对照

| 第一阶段清单项 | 本报告对应结论 | 证据类型 | 状态 / 剩余未知 |
| :--- | :--- | :--- | :--- |
| 记录系统构建版本、SukiSU Ultra 版本和元模块名称、版本、启用状态 | Android 17 / API 37 / HyperOS `OS4.0`（指纹脱敏）；`su -v = 4.2.1-2-gdfae9237:KernelSU`、`su -V = 40994`、`ksud 4.2.1-2-gdfae9237 (uapi: 5)`；`hybrid_mount` 已启用；元模块名称与版本未知（`module.prop` 297 字节全零） | 运行时验证 + 文件存在 + 配置引用 | 已完成记录；元模块名称/版本保持未知（未知项 5） |
| 检查当前主题字体、其他字体模块及挂载记录，区分原始文件与当前可见文件 | 主题字体覆盖态：`/data/system/theme/fonts/Roboto-Regular.ttf`（17.5 MB，16 条软链）、`theme_webview` 3 条桥接链、`MiSansVF_Overlay.ttf` 指向主题字体；未发现其他含字体覆盖路径的 Root 模块；结果标为「当前可见配置」，非出厂基线 | 文件存在 + 离线解析 + 运行时验证 | 已完成区分；出厂基线未知；挂载记录仅见元模块配置，完整日志留本地 |
| `/system/etc/fonts.xml`、`/system/etc/font_fallback.xml`：字体家族、别名、语言和回退顺序 | 两条路径经 `theme_webview` 桥接至 `hyper_fonts.xml`（143 家族 / 651 引用）与 `hyper_font_fallback.xml`（144 家族 / 438 引用）；主 `sans-serif`、语言家族、HyperOS 别名与回退链已登记 | 文件存在 + 配置引用 | 已完成；`miui_fonts.xml` / `miui_font_fallback.xml` 的切换引用场景未知 |
| `/product/etc/fonts_customization.xml`：厂商增补与覆盖 | 未发现该文件；实际存在 `/product/etc/mi_fonts_customization.xml`（85 家族 / 319 引用）与 `/product/etc/misans_variable_fonts.xml`（20 语言家族 prepend `wght`） | 文件存在 + 配置引用 | 已完成路径核实 |
| `/system/fonts`、`/product/fonts`、`/system_ext/fonts`、`/vendor/fonts`：配置引用的实际字体、文件格式和集合索引 | `/system/fonts`、`/product/fonts` 存在（310 个字体文件，含大量软链至 `/product/fonts`）；`/system_ext/fonts`、`/vendor/fonts` 未发现；核心字体格式、可变轴、TTC 索引与覆盖样例已记录 | 文件存在 + 离线 SFNT 解析 + 配置引用 | 已完成；`dumpsys font` 与 XML 的差异待 M1 实测生效路径 |
| `/data/fonts`：系统字体更新是否影响可见字体 | `/data/fonts` 存在，`/data/fonts/files` 为空目录 | 文件存在 | 已完成存在性核查；更新机制影响待 M1/M2 验证 |
| 识别中文、西文、数字、等宽、符号与 Emoji 候选字体，核实是否实际使用 MiSans | 已核实 XML 配置引用 `MiSansVF.ttf` / `MiSansLatinVF.ttf` / `MiSansTCVF.ttf` / `MiSansL3.otf`；数字未见独立家族；等宽、符号、Emoji 候选已登记；但当前可见 `MiSansVF_Overlay.ttf` 为第三方静态主题字体 | 文件存在 + 配置引用 + 离线解析 + 运行时验证 | 已完成候选识别；运行时实际生效路径与主题优先级未知（未知项 1、3） |
| 读取字体字重、可变轴范围和字符覆盖，确认系统粗细设置与字体轴的关系 | `MiSansVF.ttf` / `MiSansLatinVF.ttf` / `MiSansTCVF.ttf`：`wght 150.0~700.0`、默认 `330.0`；11 档 `weight → wght` 映射已记录；`MiSansL3.otf` 静态无 `fvar`；`key_miui_font_weight_scale = 50` | 配置引用 + 离线解析 + 运行时验证 | 已完成静态核对；滑块与自定义映射的渲染联动未知（未知项 4） |
| 输出本地报告，区分文件存在、配置引用与运行时验证三种证据，未知项保留为未知 | 本地报告留存 `local/`；本脱敏结论按三类证据分节并列出 5 项未知 | 全部 | 已完成 |

## 8. 面向 M1 的架构与策略建议

### 8.1 最小实验前置决策

先在 M1 进行最小只读/单文件挂载实验。**实验前先由用户决定**：保持当前默认主题字体，还是验证主题覆盖开启状态下的挂载行为。再依次验证：

1. `hybrid_mount` 对 `/product/fonts`、`/system/fonts`、`/system_ext/etc` 的挂载支持性，以及「运行中更新模块文件是否影响当前已挂载视图」。
2. 依据实测结果确定重启生效的暂存/发布切换机制，以及模块覆盖与主题管理器的优先级。

### 8.2 同名覆盖 vs 配置副本挂载决策

- **同名覆盖优先条件**：若仅替换与 `MiSansVF` 同构的可变字体（支持 `wght` 轴且在 `150~700` 区间工作合理），可先验证同名覆盖。
- **配置副本大概率必要**：HyperOS 在 `hyper_fonts.xml` / `hyper_font_fallback.xml` 中硬编码了 `weight → wght` 轴映射（`150~700`），而通用开源可变字体通常为 `100~900`，专业模式还需自定义字重映射。因此后续大概率需要支持安全挂载配置副本（覆盖 `/system_ext/etc/hyper_fonts.xml` 与 `/system_ext/etc/hyper_font_fallback.xml`），并完整保留全部符号链接、别名、回退、生僻字 `MiSansL3.otf` 与 Emoji。
- 具体采用哪种策略，**待 M1 实测确认**；无法确认元模块路径支持或文件来源时停止部署并向用户说明原因。
