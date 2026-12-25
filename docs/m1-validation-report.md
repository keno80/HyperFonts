# M1 最小 Systemless 挂载验证结论报告（脱敏）

> 阶段：M1 收尾 · 默认字体态基线补采、模块工程落地、单文件安全挂载与恢复验收。
> 目标设备：小米 17 Pro Max，Android 17 / API 37 / HyperOS 4，SukiSU Ultra + KernelSU。
> 构建显示版本与指纹已脱敏；原始未脱敏报告、完整挂载日志与字体二进制仅保存在本地 `local/`，不进入公开仓库。

## 1. 证据分级与脱敏口径

本报告每条结论均标注证据类型，未知项一律保留「未知」，不由推测补全：

| 证据类型 | 含义 | 可证明 / 不可证明 |
| :--- | :--- | :--- |
| **文件存在** | 路径存在性、文件类型、大小、符号链接指向、目录内容 | 可证明对象在文件系统中可见；不可证明是否被系统实际加载 |
| **配置引用** | XML 字体配置、属性键、模块脚本与元模块配置文件中的声明与引用 | 可声明「配置期望」；不可证明运行时加载结果 |
| **运行时验证** | Root 环境命令、`/proc/<pid>/mountinfo`、`/proc/<pid>/maps`、非 Root 读取校验、真机截图目视与 `dumpsys font` 等运行时输出 | 可证明当下运行态；不可证明其他场景或重启后的行为 |

离线 SFNT 解析与本地 SHA-256 校验作为「文件存在」的补充证据，用于确认文件本身的内容属性。

敏感信息统一脱敏：第三方个人测试字体一律称「第三方静态 TTF 测试字体（17.51 MB）」，界面截图中可见的个人应用统一称「多个第三方应用」，不记录设备标识、完整构建指纹、完整挂载日志、无关模块清单与本地用户名路径。

### 状态分类口径

全程区分四类状态：**初始基线 / 当前可见配置**、**当前生效**、**待生效**、**上一份已验证方案**；探测与验收结论均按此口径归档，不把「当前可见配置」直接等同于出厂基线。

## 2. 默认字体态基线补采（只读）

切回系统默认字体后补采的只读结论：

| 证据类型 | 观测事实 |
| :--- | :--- |
| 文件存在 | `/data/system/theme/fonts` 不再存在；`/data/system/fonts/theme_webview` 常驻存在，其内 `Roboto-Regular.ttf -> /system/fonts/MiSansVF.ttf`。 |
| 文件存在 + 离线 SFNT 解析 | `/system/fonts/MiSansVF_Overlay.ttf -> /data/system/fonts/theme_webview/Roboto-Regular.ttf -> /product/fonts/MiSansVF.ttf`，离线解析确认为小米默认 `MiSans VF`：`wght: 150.0~700.0`、默认 `330.0`，SHA-256 前缀 `0ddef906...`，大小 20.09 MB。 |
| 运行时验证 | `ro.miui.ui.font.theme_apply = true` 在默认字体态仍保持 `true`，确认为只读系统构建属性，**不是当前主题启用状态**。 |

**对 M0 结论的补充修正**：M0 将 `ro.miui.ui.font.theme_apply = true` 与主题管理器覆盖态一并记录；本次补采证明该属性在默认字体态不变，不能单独作为主题覆盖态判据。默认字体态下的 `MiSansVF_Overlay.ttf` 指向原版 `MiSans VF`，作为后续挂载验收的对照基准。

## 3. 模块工程落地与离线验收（文件存在 + 单测）

- 已落地 `module/` 骨架：`module.prop`、`customize.sh`、`post-fs-data.sh`、`service.sh`、`uninstall.sh`、`bin/hyperfonts-ctl`、`pack_module.py`、`test_module.py`、`module/README.md`。
- 离线验收通过：`module/` 16 项单测通过、`probe/` 28 项单测通过；`pack_module.py` 正常打包 `local/dist/hyperfonts-m1.zip`（不入库）。

## 4. 元模块诊断与启动顺序实证（配置引用 + 运行时验证）

- 初次 M1-A 重启时发现原元模块 `module.prop` 全零损坏，导致 `ksud` 跳过 `metainstall.sh` 与 `metamount.sh`；升级至 `Hybrid Mount 6.3.0`（`metamodule=1`，默认 `overlay` + `ext4`，并内置适配 `android16-6.12` 内核的 `hm1` VFS 模块）并迁移 6.3.0 默认 `config.toml` 后恢复正常。由此解开了 M0 中元模块名称与版本未知的问题。
- **关键启动顺序实证（运行时验证）**：`ksud` 日志证实 `/data/adb/modules/hyperfonts/post-fs-data.sh` 先于 `/data/adb/metamodule/metamount.sh` 执行。该顺序验证了「运行期只写 `pending`、开机 `post-fs-data` 阶段校验并安全切换载荷、随后由元模块挂载」的发布机制成立。

## 5. M1-A 零风险探针挂载验证（运行时验证）

在不覆盖任何系统文件的前提下，使用 3 个 `.hyperfonts_m1_canary` 探针文件同时验证 `/system/fonts`、`/product/fonts`、`/system_ext/etc` 三条候选路径，全部通过 `Hybrid Mount 6.3.0`（`overlay` + `ext4`）挂载成功：

- 挂载文件权限为 `-rw-r--r--`（`0644`），SELinux 标签自动赋予 `u:object_r:system_file:s0`，非 Root `shell` 权限正常可读；`hyperfonts-ctl verify` 返回 `VERIFIED`。
- **双重运行态隔离实证**：`Hybrid Mount 6.3.0`（`overlay_mode = "ext4"`）开机时将载荷复制到独立 `ext4` 镜像再挂 overlay，运行中修改模块内探针文件不影响已挂载视图；叠加 CLI 运行期不改动 `$MOD_DIR/system` 的设计，实现与元模块后端解耦的隔离保护。

## 6. M1-B 单文件安全字体挂载与 `kernel_umount` 关键发现

### 6.1 载荷与重启前验证（文件存在 + 离线解析 + 运行时验证）

- 目标覆盖文件：仅 1 个实体文件 `/product/fonts/MiSansVF.ttf`。
- 替换源：「第三方静态 TTF 测试字体（17.51 MB）」，离线 SFNT 校验通过：`weight=400`、`axes=[]`、`cmap=[4, 12]`、0 解析错误。
- 重启前验证：`stage-single` → `commit` → `cancel` 撤销验证通过；正式 `commit` 后重启前，`/product/fonts/MiSansVF.ttf` 与 `/system/fonts/MiSansVF_Overlay.ttf` 的 SHA-256 保持原值 `0ddef906...`，模块载荷树未变更。

### 6.2 OverlayFS 下 `kernel_umount` 导致覆盖不完整（运行时验证）

在默认 OverlayFS + `disable_umount = false` 且 SukiSU Ultra `kernel_umount` 启用时，`/product/fonts` 被加入 `ksud umount list`。运行时 `/proc/<pid>/mountinfo` 与 `/proc/<pid>/maps` 证实：

- UID 1000 系统桌面进程加载了新字体；
- SystemUI 与普通第三方应用在启动时被内核自动卸载了 `/product/fonts` overlay，导致界面仍回退显示原版 `MiSansVF.ttf`。

结论：在 `kernel_umount` 启用环境下，仅依赖 OverlayFS 挂载 `/product/fonts` 无法保证全局字体一致生效。

### 6.3 VFS 规则对策与全局生效实证（配置引用 + 运行时验证）

切换为仅针对 `hyperfonts` 启用 `Hybrid Mount 6.3.0` 的 VFS 规则（`[rules.hyperfonts] default_mode = "vfs"`）并重启后：

- `/proc/mounts` 无 overlay 挂载痕迹、`ksud umount list` 为空；
- 非 Root 读取 `/product/fonts/MiSansVF.ttf`、`/system/fonts/MiSansVF.ttf`、`/system/fonts/MiSansVF_Overlay.ttf` 均命中新字体 SHA-256；
- SystemUI、系统桌面、系统设置及多个第三方应用进程均内存映射了 17.51 MB 新字体（`0x10B3000`）；系统设置界面真机截图目视确认新字体清晰生效、无缺字截断或行距异常；
- VFS 模式下运行 `stage-canary` → `commit` → `cancel` 验证：由于 CLI 不在运行态改写 `$MOD_DIR/system`，正在被内核 VFS 直接映射的字体文件完全不受影响、无崩溃。

### 6.4 解开 M0 `dumpsys font` 差异（运行时验证）

即使新字体已全局渲染生效，`dumpsys font`（AOSP `FontManagerService`）仍报告 `Roboto-Regular.ttf`；结合 `/proc/<pid>/maps` 证实，HyperOS 界面进程运行时实际加载路径为 `/product/fonts/MiSansVF.ttf`。因此 `dumpsys font` 不能作为字体生效判据，应以非 Root 文件校验值、进程内存映射与界面目视为准。

## 7. 恢复验收（运行时验证）

对应 `docs/device-validation.md` 第三阶段：在 App 外执行 `ksud module disable hyperfonts` 并重启后：

- `/product/fonts/MiSansVF.ttf`、`/system/fonts/MiSansVF.ttf`、`/system/fonts/MiSansVF_Overlay.ttf` 全部还原为原版 `MiSansVF.ttf`（SHA-256 `0ddef906...`，20.09 MB）；
- `Hybrid Mount` 报告 `vfs_modules: []`、`active_mounts: []`、`rules: []`；
- SystemUI 内存映射恢复为原版 20.09 MB（`0x132A000`）。

## 8. 已落地决策与保留未知项

### 8.1 M1 落地的架构决策

- **发布机制**：运行期只写 `pending`，开机 `post-fs-data` 阶段（先于元模块 `metamount.sh`）完成校验与安全切换，再由元模块挂载；CLI 运行期不改动 `$MOD_DIR/system`。
- **覆盖策略**：同名覆盖单个实体文件 `/product/fonts/MiSansVF.ttf` 即可全局生效；当前主用 `Hybrid Mount 6.3.0` 的 VFS 规则（`[rules.hyperfonts] default_mode = "vfs"`）规避 `kernel_umount` 的自动卸载。
- **验收判据**：不以 `dumpsys font` 判定生效，以非 Root 读取 SHA-256、`/proc/<pid>/maps` 与界面目视为准；保存与恢复均遵循「独立暂存 + 完整校验 + 重启生效 + 重启前可撤销 + 保留上一份已验证方案」。

### 8.2 保持「未知」的事项（待后续阶段实测，严禁推测）

1. 主题管理器字体覆盖开启状态下，与 Systemless 模块（OverlayFS / VFS）的实际优先级。
2. HyperOS 字体粗细滑块（`key_miui_font_weight_scale`）与自定义**可变字体** `wght` 轴映射的联动表现（本次 M1-B 测试字体为静态字体）。
3. 配置副本挂载（`/system_ext/etc/hyper_fonts.xml` 与 `hyper_font_fallback.xml`）的实机生效与回退验证。
4. 非 VFS 元模块（如纯 OverlayFS）下通过 `post-mount` 或 `disable_umount` 绕过 `kernel_umount` 的真机兼容性验收。

## 9. 与 `docs/device-validation.md` 第二、三阶段逐项对照

| 清单项 | 本报告对应结论 | 证据类型 | 状态 / 剩余未知 |
| :--- | :--- | :--- | :--- |
| 保存方案后，当前界面及新启动应用仍显示旧字体 | 正式 `commit` 后重启前目标文件与 `MiSansVF_Overlay.ttf` SHA-256 保持 `0ddef906...`，模块载荷树未变更 | 文件存在 + 运行时验证 | 已完成 |
| 重启前撤销，确认下一次启动仍使用旧方案 | `stage-single` → `commit` → `cancel` 撤销验证通过；VFS 模式下 `stage-canary` → `commit` → `cancel` 不影响运行态映射 | 运行时验证 | 已完成 |
| 重新应用并重启，核对目标文件的挂载来源和校验值 | VFS 规则下 `/proc/mounts` 无 overlay 痕迹、`ksud umount list` 为空；三条路径非 Root 读取均命中新字体 SHA-256 | 运行时验证 | 已完成 |
| 检查锁屏、桌面、设置、通知栏和使用系统字体的应用 | SystemUI、系统桌面、系统设置及多个第三方应用进程均映射 17.51 MB 新字体，设置界面目视确认生效 | 运行时验证 | 部分完成；锁屏与通知栏未单独记录（未知） |
| 对比普通、粗体、数字、标点、生僻字、符号及 Emoji，检查缺字、截断和行距 | 设置界面目视确认无缺字截断或行距异常 | 运行时验证 | 部分完成；逐项混排样例对比未知 |
| 验证 HyperOS 字体粗细滑块并记录与自定义映射的相互影响 | 本次测试字体为静态字体，未做可变轴联动实测 | — | 未知（未知项 2） |
| 独立验证在 SukiSU Ultra 中禁用 HyperFonts 后重启可以解除覆盖 | App 外 `ksud module disable hyperfonts` 并重启，三条路径全部还原 `0ddef906...`，SystemUI 映射恢复原版 | 运行时验证 | 已完成 |
| 暂存阶段异常注入与系统配置指纹变化模拟 | 本次未执行 | — | 未知（留待 M3/M4） |
