# M4 稳定性验收、可变字体链路与发布准备真机结论（脱敏）

> 阶段：M4 稳定性验收、可变字体链路与发布准备实测。
> 目标环境：小米 17 Pro Max，HyperOS 4 / Android 17 / API 37，SukiSU Ultra + `Hybrid Mount 6.3.0`，模块 `HyperFonts v0.1.0`（`versionCode=4`）。
> 本报告按「文件存在 / 配置引用 / 运行时验证」区分证据；未完成验证的事项明确保留为「未知」。原始报告、完整日志及字体二进制不纳入公开文档。

## 1. 证据口径

| 证据类型 | 本报告中的含义 |
| :--- | :--- |
| **文件存在** | 文件路径、大小、摘要、目录内容等文件系统可见信息。 |
| **配置引用** | XML、元模块配置、属性或脚本中声明的引用与规则。 |
| **运行时验证** | 设备重启后的日志、非 Root 读取校验、CLI 状态、进程映射及截图比对等实测结果。 |

文件存在或配置引用本身不代表运行时已加载。报告只对明确取得的证据下结论。

## 2. 暂存阶段异常注入

- **运行时验证**：在真机 `hyperfonts-ctl` 上依次注入 9 类异常：无效 SFNT 魔数、缺失源文件、0 字节空文件、SHA-256 不匹配、白名单外路径 `system/product/etc/misans_variable_fonts.xml`、路径穿越 `system/fonts/../product/fonts/MiSansVF.ttf`、重复目标路径、非法 XML（缺少 `<familyset>` 或含 NUL 字节），以及写入中断模拟（合法暂存后截断或删除暂存 payload，再执行 `commit`）。
- **运行时验证**：全部场景均返回非零退出码（`rc=1`），`staging/` 无残留；`status` 与非 Root 读取的三个现网覆盖文件 SHA-256 均保持完全不变。

## 3. OTA 配置指纹变化检测、开机拦截与缺陷修复

- **运行时验证（基线变更与暂存阻断）**：临时修改基线配置指纹后，`preflight` 准确输出 `config_fingerprint_status=changed`。携带旧指纹调用 `stage-bundle` 被拒，输出 `ERROR: config fingerprint mismatch`，退出码 `rc=1`。
- **运行时验证（开机拦截过期 release）**：提交合法方案 `m4-ota-stale` 后修改其 `release.env` 中的 `CONFIG_FINGERPRINT`，模拟提交后系统 OTA 指纹变化并重启。重启后 `boot_trace.log` 记录 `promote-pending rc=1 output=ERROR: system config fingerprint changed since staging: m4-ota-stale`；`pending.env` 被隔离为 `pending.failed.env`，`last_error` 记录原因。原生效方案及非 Root 读取的三个目标文件 SHA-256 均完好无损。
- **运行时验证（缺陷定位与修复）**：活跃 XML 覆盖态下测试 `record-baseline`，发现原逻辑调用 `compute_config_fingerprint` 而非 `effective_config_fingerprint`，会把已挂载覆盖 XML 哈希（`51986e2c...`）写入 `baseline.env`，使紧接着的 `preflight` 与开机真实分区指纹（`c93580d4...`）不一致并持续报告 `changed`。commit `12f4da7` 改为复用 `effective_config_fingerprint`，并在 `module/test_module.py` 补充回归单测。修复包 `hyperfonts-v0.1.0.zip`（11,137 B，SHA-256 `cd90a3f8...`）刷入真机后，`mksh` 实测 `config_fingerprint_status=match`。

## 4. 非 VFS 元模块绕过 `kernel_umount` 兼容性

- **配置引用**：测试期间将 Hybrid Mount 临时设置为 `overlay_mode = "ext4"`、`default_mode = "overlay"`、`disable_umount = true`，并设置 `[rules.hyperfonts] default_mode = "overlay"`。
- **运行时验证**：重启后非 Root `shell` 读取目标文件命中覆盖态（SHA-256 `04aee138...`、`3f34a208...`）。`com.android.systemui`、`com.miui.home`、`com.android.settings`、`com.android.providers.media.module` 及普通 `u0_a*` 非 Root 进程的 `/proc/<pid>/mountinfo` 均保留 `/product/fonts` 与 `/system_ext/etc` 的 `overlay KSU` 挂载，未被 `kernel_umount` 卸载。
- **配置引用 + 运行时验证（权衡与恢复）**：`disable_umount = true` 可作为无 VFS 支持时的兼容回退方案，但会全局关闭元模块的 umount 隐藏，降低其他模块的 Root 隐蔽性。因此仍推荐 `[rules.hyperfonts] default_mode = "vfs"` 为首选。测试后已还原 VFS 规则，并复核 `/proc/self/mountinfo` 中无 `overlay KSU`。

## 5. HyperOS 4 可变字体字重链路与粗细滑块联动

- **配置引用 + 运行时验证（系统基准）**：系统基准设置为 `system / global key_miui_font_weight_scale=50`、`global key_miui_font_var_weight=150,200,250,305,340,400,480,540,630,700,`、`global is_default_font=1`。
- **运行时验证（粗细滑块）**：在 `m3-wght-plus200` 覆盖态下，将「字体样式和大小」粗细滑块拖至最粗（`100% 粗`）。观测到 `system / global key_miui_font_weight_scale` 从 `50` 变为 `100`，`key_miui_font_var_weight` 与 `/data/fonts` 无变化；截图显示界面文字明显变粗。实测表明滑块实时生效，且优先于 `hyper_fonts.xml` 的 `stylevalue`。
- **运行时验证（三重对照）**：
  1. M3 仅改 `hyper_fonts.xml` / `hyper_font_fallback.xml` 的 `stylevalue`（+200）时，正文像素差为 0 字节。
  2. M4 B-1 仅改 `MiSansVF.ttf` 的 `fvar.wght` 默认值（`330.0 → 600.0`，保留 `fvar` / `gvar`；文件 20,093,424 B，SHA-256 `ba045e52...`）。单文件挂载重启后，非 Root 校验与 `SystemUI` 映射均命中；但在 `scale=50` 时文字仍为默认细/标准字重，证实框架按 `key_miui_font_weight_scale` 显式传入轴坐标，覆盖 `fvar.defaultValue`。
  3. M4 B-2 使用 `tools/font_inspector.py instantiate` 将 `MiSansVF.ttf` 静态实例化到 `wght=600`（移除 `fvar`；文件 8,990,700 B，SHA-256 `44f6884d...`）。零 XML 覆盖，仅将该文件挂载至 `/product/fonts/MiSansVF.ttf` 并重启。在 `scale=50` 默认设置下，非 Root 校验与 `SystemUI` 映射均命中；截图目视确认顶栏、桌面与系统文字全局呈现清晰的 `wght=600` 粗体，无缺字或截断。
- **结论（配置引用 + 运行时验证）**：无需扩大白名单覆盖 `/product/etc/misans_variable_fonts.xml`。需要保留系统粗细滑块联动时，直接单文件覆盖含 `wght` 轴的可变 TTF；需要锁定精确目标字重时，使用 `tools/font_inspector.py instantiate` 离线静态化后单文件覆盖。

## 6. 主题管理器覆盖优先级与安全阻断

- **配置引用 + 运行时验证**：HyperFonts VFS 挂载激活时，通过系统主题壁纸临时应用第三方主题字体（不记录字体名称）。`global is_default_font` 从 `1` 变为 `2`；`/data/system/theme/fonts/Roboto-Regular.ttf`（SHA-256 `e4ddf8f4...`）生成，`/data/system/fonts/theme_webview/Roboto-Regular.ttf` 与 `/system/fonts/MiSansVF_Overlay.ttf` 均解析至该文件。HyperFonts VFS 的 `/product/fonts/MiSansVF.ttf` 与 XML 仍保持挂载；`com.android.systemui`、`com.android.settings`、`com.miui.home` 的 `/proc/<pid>/maps` 同时映射主题字体与 `MiSansVF.ttf`。截图目视确认界面主体由主题字体渲染，证实主题管理器覆盖优先级高于 HyperFonts VFS 挂载。
- **运行时验证（安全阻断与恢复）**：同期 `hyperfonts-ctl preflight` 输出 `theme_override=1`、`theme_fonts_dir=1`；`stage-bundle` 自动阻断，返回 `ERROR: theme override active; refusing to stage bundle`、`rc=1`。切回默认字体后恢复 `theme_override=0`、`is_default_font=1`。

## 7. 最终 `v0.1.0` 发布验收与干净恢复

- **运行时验证（离线验收）**：全量离线单测通过：`module/` 26 项（含 Git Bash MSYS 环境用例）、`probe/` 28 项、`tools/` 8 项；`app/` 沿用 M3 已验收的 63 项 JVM 单测及 Debug / Release 构建，本轮无 App 代码改动，合计 125 项。
- **文件存在 + 运行时验证（发布产物）**：最终模块包 `local/dist/hyperfonts-v0.1.0.zip` 为 11,137 B，SHA-256 `cd90a3f8...`，`version=v0.1.0` / `versionCode=4`；已通过 `ksud module install` 刷入真机。
- **运行时验证（恢复）**：执行 `rollback --to-empty` 并重启后，`verify` 返回 `VERIFIED_CLEAR`；非 Root 读取三个目标文件均恢复出厂 SHA-256（`0ddef906...`、`f42e7ea4...`、`241deec9...`），`status` 与 `preflight` 均为健康干净态。

## 8. 仍保留为「未知」或首版限制的边界

以下事项没有在本轮完成验证，均保留为「未知」或首版限制：

1. **App UI 端到端自动点击发布**：HyperOS 拦截 ADB 安全输入；发布闭环以 CLI + 真机重启实测为准。
2. **其他机型与 ROM 兼容性**：本报告只覆盖目标设备与系统环境，外推结论未知。
3. **不同第三方主题字体内部结构差异**：本轮只对一类已脱敏主题覆盖行为完成优先级与阻断验证，其他主题字体的结构和行为未知。
