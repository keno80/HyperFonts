# HyperFonts M0 只读探测工具套件

面向小米 17 Pro Max（HyperOS 4 / Android 17）的 M0 阶段只读探测与离线字体分析工具。仅使用 Python 3 标准库与 Android toybox / mksh 基础命令。

**绝对只读**：手机端脚本不写入、不挂载、不改权限、不修改 `settings`、不切换主题、不重启。

## 文件说明

| 文件 | 用途 |
| --- | --- |
| `device_probe.sh` | 手机端只读 POSIX shell 探测脚本，按分段标记输出采集结果 |
| `sfnt_inspector.py` | 离线 TTF / OTF / TTC 解析器（`name` / `OS/2` / `fvar` / `cmap` format 4+12、字符覆盖统计） |
| `run_probe.py` | 本机入口：ADB 采集、分段与 XML 解析、二进制安全拉取字体、三类证据报告生成 |
| `test_sfnt_inspector.py` | 离线单元测试（程序化构造最小 TTF/TTC 与 mock 原始探测输出） |

## 使用方式

在工作目录 `E:\Code\apps\HyperFonts` 下执行：

```powershell
# 1. 只读真机探测（自动选唯一在线设备，默认输出 local/probe/<YYYYMMDD_HHMMSS>）
python probe/run_probe.py

# 指定设备序列号、限制拉取字体数量
python probe/run_probe.py --serial <adb_serial> --max-pull-fonts 25

# 仅采集 XML 与目录，不拉取字体二进制
python probe/run_probe.py --no-pull-fonts

# 离线从已采集的原始文本重新生成报告（不连手机）
python probe/run_probe.py --from-raw local/probe/<时间戳>/raw_probe.txt --output-dir local/probe/replay

# 运行离线单元测试
python -m unittest discover -s probe -v
```

无 root 权限时脚本自动降级为 `adb shell sh`，仅采集可读项；系统字体目录、XML 配置、模块与挂载详情在报告中标注为「未知」。

## 产物与隐私

输出目录默认位于 `local/probe/<YYYYMMDD_HHMMSS>/`，已由 `.gitignore` 忽略，严禁提交：

- `raw_probe.txt` / `raw_stderr.txt` — 原始分段输出与 stderr（含设备序列号、构建指纹、完整挂载日志）
- `fonts_cache/` — 通过 `adb exec-out` + `base64` 二进制安全拉取并与远端 `sha256sum` 比对的候选字体
- `report_full.json` / `report_full.md` — 本地完整版报告
- `report_sanitized.md` — 脱敏版：抹除序列号、完整构建指纹与无关模块清单，仅保留脱敏结论，严格区分「文件存在 / 配置引用 / 运行时验证」三类证据，无法确认项标注「未知」

公开仓库只收录脱敏结论；设备标识、完整挂载日志、原始系统字体与用户字体一律留在 `local/`。拉取字体经 `base64` 文本通道传输并校验 SHA-256，避免 Windows 上 `adb shell` 的 `\n` → `\r\n` 转换破坏二进制。

## 混排样例与覆盖统计

`sfnt_inspector.py` 默认检测 `docs/device-validation.md` 中的混排样例：

```text
今天 09:41，电量 85% · HyperFonts 你好，世界！￥128.00 𠮷 😊
```

同时统计基础拉丁、数字、常用中文标点、全角字符、CJK 统一表意文字（BMP 及 Ext-B）、符号与 Emoji 区块覆盖率；`cmap` format 12 保证 `𠮷`（U+20BB7）与 `😊`（U+1F60A）等补充平面字符被正确识别。
