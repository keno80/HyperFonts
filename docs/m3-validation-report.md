# M3 方案发布与恢复真机验证结论（脱敏）

> 阶段：M3 方案发布与恢复闭环实测。
> 目标环境：小米 17 Pro Max，HyperOS 4 / Android 17 / API 37，SukiSU Ultra + `Hybrid Mount 6.3.0`。
> 本报告按「文件存在 / 配置引用 / 运行时验证」区分证据；未完成验证的事项明确保留为「未知」。原始报告、完整日志及字体二进制不纳入公开文档。

## 1. 证据口径

| 证据类型 | 本报告中的含义 |
| :--- | :--- |
| **文件存在** | 文件路径、大小、摘要、目录内容等文件系统可见信息。 |
| **配置引用** | XML、元模块配置、属性或脚本中声明的引用与规则。 |
| **运行时验证** | 设备重启后的日志、非 Root 读取校验、CLI 状态、进程映射及截图比对等实测结果。 |

文件存在或配置引用本身不代表运行时已加载。报告只对明确取得的证据下结论。

## 2. 环境与基线前提

- **配置引用 + 运行时验证**：设备运行 HyperOS 4 / Android 17 / API 37，使用 SukiSU Ultra 与 `Hybrid Mount 6.3.0`。元模块配置为 `[rules.hyperfonts] default_mode = "vfs"`。
- **运行时验证**：测试开始前，用户已将系统字体切回默认字体态；当时观测值为 `theme_override=0`、`theme_fonts_dir=0`、`theme_webview_target=/system/fonts/MiSansVF.ttf`。这些值作为本次基线采集前提，不外推到其他主题状态。

## 3. `mksh` 缺陷修复与开机自愈

- **运行时验证（缺陷定位）**：首次检查已刷入的 M3 模块时，`baseline_xml_ready=0`。`boot_trace.log` 显示 Android `/system/bin/sh`（`mksh`）将 `hyperfonts-ctl` 的 `snapshot_system_xml()` 中 `${hf_pair%%|*}` 与 `${hf_pair##*|}` 的未转义竖线按扩展通配符 alternation 解析，令路径与文件名都被截为空串，随后触发 `rm: .../baseline_xml/: Is a directory`。由于 `fingerprint.env` 已提前写入，后续启动无法自动重试快照。
- **运行时验证（修复与恢复）**：commit `5b651e9` 将逻辑改为直接遍历文件名，并在早退判断中要求目标 XML 文件非空且存在；补充回归单测及禁止未转义 `|` 参数截断的静态扫描。重新打包的 `hyperfonts-m3.zip` 为 11,140 B，经 `ksud module install` 安装、启用并重启后，`post-fs-data` 自动补齐基线 XML：`hyper_fonts.xml` 117,288 B（SHA-256 `f42e7ea4...`），`hyper_font_fallback.xml` 64,517 B（SHA-256 `241deec9...`）。两者摘要均与系统原文件完全一致；`baseline_xml_ready=1`，`boot_trace.log` 零报错。

## 4. 基线记录与双 XML 配置副本

- **运行时验证**：`hyperfonts-ctl record-baseline --mode default` 返回 `BASELINE_RECORDED kind=factory_baseline`。随后 `preflight` 输出 `config_fingerprint=c93580d4...`、`baseline_config_fingerprint=c93580d4...`、`config_fingerprint_status=match`、`baseline_xml_ready=1`。
- **文件存在 + 运行时验证**：从设备采集的原始 `hyper_fonts.xml` 含 651 个 `<font>`、182 个 `<family>`、36 个 `<alias>`；`hyper_font_fallback.xml` 含 438 个 `<font>`、182 个 `<family>`、36 个 `<alias>`。依据 `WeightMappingEngine` / `HyperFontXmlGenerator` 规则生成 `+200 wght` 副本，两份 XML 各精准改写 22 个目标 `<font>` 节点的 `wght` `stylevalue`。例如 `weight="400"` 的值从 `330` 改为 `530`。其余字节与结构保留，DOM 解析复核一致。

## 5. 暂存隔离、撤销与发布

- **运行时验证（原子暂存与撤销）**：执行 `stage-bundle --id m3-cancel-bundle-1 --config-fingerprint c93580d4...`，暂存 3 项：`system/product/fonts/MiSansVF.ttf`、`system/system_ext/etc/hyper_fonts.xml`、`system/system_ext/etc/hyper_font_fallback.xml`；随后 `commit`。`status` 显示 `pending=apply:m3-cancel-bundle-1`、`payload_present=0`。执行 `cancel` 返回 `CANCELLED`，状态变为 `pending=none:none`。
- **运行时验证（运行态隔离）**：重新暂存并 `commit` 正式方案 `m3-wght-plus200` 后，在重启前由非 Root `shell` 读取三个目标路径，SHA-256 仍为原版 `0ddef906...`、`f42e7ea4...`、`241deec9...`，说明提交待生效方案没有改变当前可见运行态。

## 6. 重启生效、非 Root 核验与 XML 指纹

- **运行时验证（启动与挂载）**：重启后 `boot_trace.log` 记录 `promote-pending rc=0 output=PROMOTED_APPLY id=m3-wght-plus200`。`ksud` 日志显示 `post-fs-data.sh` 先于 `HybridMount` 执行；`HybridMount` 命中 `[rules.hyperfonts] default_mode = "vfs"`。
- **运行时验证（非 Root 文件校验）**：非 Root `shell` 读取 `/product/fonts/MiSansVF.ttf`（SHA-256 `0ddef906...`）、`/system_ext/etc/hyper_fonts.xml`（`04aee138...`，权限 `0644`）、`/system_ext/etc/hyper_font_fallback.xml`（`3f34a208...`，权限 `0644`），以及软链 `/system/etc/fonts.xml`、`/system/etc/font_fallback.xml`，均精确命中新方案 SHA-256。
- **运行时验证（CLI 状态）**：`hyperfonts-ctl verify` 返回 `VERIFIED`；状态为 `active=m3-wght-plus200`、`last_verified=m3-wght-plus200`、`payload_present=1`、`last_error=none`。
- **运行时验证（指纹防误判）**：活动 XML 覆盖态下，`preflight` 仍输出 `config_fingerprint=c93580d4...` 与 `config_fingerprint_status=match`。它复用了开机前采集的真实分区指纹 `boot_config_fingerprint.env`，没有把模块自身 XML 覆盖误判为 OTA 配置变化。

## 7. HyperOS 4 可变字体渲染观察

- **配置引用 + 运行时验证**：运行时 `/system/etc/font_fallback.xml` 已解析为 `+200 wght` 副本（`weight="400"` 对应 `stylevalue="530"`）；`com.android.systemui` 与 `com.hyper.fonts` 的 `/proc/<pid>/maps` 均映射 `/product/fonts/MiSansVF.ttf`。但对重启前后同一页面截图正文区域（11,560,808 字节）逐像素比对，差异为 **0 字节**。
- **配置引用 + 运行时验证**：检查 `/product/etc/misans_variable_fonts.xml` 与系统设置后，确认 HyperOS 4 通过 `<family customizationType="new-locale-family" operation="prepend" lang="zh-Hans"><font supportedAxes="wght" postScriptName="MiSansVF">MiSansVF.ttf</font></family>` 抢先声明动态可变字体，该声明不含固定 `stylevalue`；系统粗细滑块通过 `key_miui_font_weight_scale=50` 动态选轴。因此，仅覆盖 `hyper_fonts.xml` / `hyper_font_fallback.xml` 的 `stylevalue` 没有改变本次观测到的 `MiSansVF.ttf` 实际渲染字重。
- **未知**：同时覆盖或调整 `/product/etc/misans_variable_fonts.xml`，或使用 FontTools 静态实例化 / 修改默认轴值，是否能改变系统可变字重渲染，尚未验证。
- **未知**：手动拖动 HyperOS 粗细滑块与自定义可变字体方案的实际联动表现，尚未验证。

## 8. 恢复默认与回退上一份已验证方案

- **运行时验证（恢复默认）**：执行 `rollback --to-empty` 后、重启前，非 Root 读取仍见覆盖态 XML 摘要 `04aee138...`、`3f34a208...`。重启后 `boot_trace.log` 记录 `PROMOTED_CLEAR`；非 Root 三个目标文件均恢复出厂摘要 `0ddef906...`、`f42e7ea4...`、`241deec9...`。`verify` 返回 `VERIFIED_CLEAR`，状态为 `active=none`、`payload_present=0`，`$MOD_DIR/system` 与分区软链均已清空，同时保留 `last_verified=m3-wght-plus200`。
- **运行时验证（回退上一份已验证方案）**：执行 `rollback --to-last-verified` 写入 `PENDING_APPLY id=m3-wght-plus200`。重启后 `boot_trace.log` 记录 `PROMOTED_APPLY id=m3-wght-plus200`；非 Root 三个目标文件均恢复至 `m3-wght-plus200` 对应 SHA-256。`verify` 返回 `VERIFIED`，状态为 `active=m3-wght-plus200`、`payload_present=1`。

## 9. 移交 M4 的未知项

以下项目本次未完成验证，均保持「未知」：

1. **App UI 端到端发布点击流程**：HyperOS ADB 安全输入拦截了本次手动点击；M3 模块发布与恢复闭环通过 CLI 完成。App 侧已验证冷启动与字体库展示。
2. **可变字体字重控制**：HyperOS 粗细滑块与自定义可变字体方案的联动，以及 `misans_variable_fonts.xml` / 轴默认值修改方案。
3. **主题覆盖优先级**：主题管理器覆盖开启时与 Systemless VFS 模块的优先级。
4. **异常与兼容性**：暂存异常注入、配置指纹变化复扫（OTA 模拟），以及非 VFS 元模块绕过 `kernel_umount` 的兼容性。

