# HyperFonts · M1 模块骨架

面向小米 17 Pro Max / HyperOS 4 / SukiSU Ultra（`hybrid_mount` 元模块）的普通 KernelSU 模块与受限管理 CLI。M1 仅验证最小 Systemless 挂载、撤销与重启生效，**不写入系统分区、厂商主题目录或 `/data/fonts`**。

## 目录结构

```text
module/
├── README.md
├── pack_module.py               # 打包脚本（Python 3 标准库）
├── test_module.py               # 离线单元测试
└── template/                    # 打包为 KernelSU 模块 zip 的内容
    ├── module.prop              # id=hyperfonts, version=v0.1.0-m1
    ├── customize.sh             # 安装期 chmod 0755 并初始化状态目录
    ├── post-fs-data.sh          # 启动早期晋升 pending + 过滤挂载追踪日志
    ├── service.sh               # 开机后追加过滤挂载追踪日志
    ├── uninstall.sh             # 卸载时清理状态目录
    └── bin/
        └── hyperfonts-ctl       # 纯 POSIX sh 受限管理 CLI
```

## CLI 子命令

`bin/hyperfonts-ctl <command> [args]`，仅接受以下白名单命令，未知命令返回非 0：

| 命令 | 说明 |
| :--- | :--- |
| `init` | 初始化 `$STATE_DIR/{staging,releases,state,runtime}`，仅在 `active.env` 不存在时写入 `RELEASE_ID=none`。 |
| `record-baseline [--mode default\|theme_override\|unknown]` | 记录当前可见配置指纹到 `state/baseline.env`（含 `CONFIG_FINGERPRINT`）；主题覆盖存在时标记 `current_visible`，绝不标为 `factory_baseline`；无活动 XML 覆盖时同步缓存原始系统 XML 到 `baseline_xml/`。 |
| `preflight` | 严格只读前置安全检查，输出 10 个固定 `key=value` 行（主题覆盖、软链目标、配置指纹与基线比对、`baseline_xml_ready`、`module_disabled`），不写任何状态文件、不触碰 `$MOD_DIR`。 |
| `stage-canary [--id <id>] [--token <text>]` | 在 `staging/<id>/` 构造 3 个极小 M1-A 探针文件与清单，不触碰 `$MOD_DIR/system`。 |
| `stage-single --target <rel> --source <file> [--sha256 <hex>] [--id <id>]` | 校验路径白名单、源文件、SFNT 魔数、SHA-256 与可用空间后暂存单文件，不触碰 `$MOD_DIR/system`。 |
| `stage-bundle --id <id> [--config-fingerprint <64hex>] --entry <target> <source> <sha256> [--entry ...]` | 原子暂存 1–16 个文件（字体 + `system/system_ext/etc/*.xml`），逐条校验路径白名单、去重、SHA-256、SFNT 魔数、XML 合法性与总空间；主题覆盖激活或系统配置指纹不匹配时拒绝；写入 `manifest.tsv` 与 `release.env`（`KIND=bundle`、`CONFIG_FINGERPRINT=<hex\|none>`），失败时清理暂存目录。 |
| `commit --id <id>` | 复核暂存清单并移至 `releases/<id>/`，写入 `state/pending.env`（`ACTION=apply`）；绝不修改 `$MOD_DIR/system`。 |
| `cancel` | 删除 `state/pending.env`（幂等）；不触碰 `$MOD_DIR/system` 与 `active.env`。 |
| `rollback [--to-empty \| --to-last-verified]` | 默认/`--to-empty` 写入 `ACTION=clear`；`--to-last-verified` 校验上一份已验证 release 后写入 `ACTION=apply`。均不修改运行中的 `$MOD_DIR/system`。 |
| `promote-pending` | 由 `post-fs-data.sh` 调用：开机挂载前记录真实系统分区指纹 `runtime/boot_config_fingerprint.env` 与原始 XML 快照 `baseline_xml/`，再按 `pending.env` 在 `$MOD_DIR` 内安全交换覆盖树并维护 `product`/`system_ext` 软链，写入 `boot_promoted.env`；若系统配置指纹自暂存以来发生变化或校验失败，则保留原 `$MOD_DIR/system` 并写入 `pending.failed.env` 与 `last_error.txt`。 |
| `verify` | 重启后核对挂载路径与 SHA-256：通过则写入 `active.env` 与 `last_verified.env`，输出 `VERIFIED` / `VERIFIED_CLEAR`。 |
| `status` | 只读输出四类状态、`boot_promoted`、`module_disabled`、`payload_present`、`last_error`。 |

### 环境变量覆写（离线测试用）

- `HYPERFONTS_MOD_DIR`：默认 `/data/adb/modules/hyperfonts`
- `HYPERFONTS_STATE_DIR`：默认 `/data/adb/hyperfonts`
- `HYPERFONTS_SYS_ROOT`：默认空（真实 `/`）；离线测试指向临时假根
- `HYPERFONTS_MOUNTS_FILE`：默认 `/proc/mounts`

### 路径白名单

`--target` 仅允许：

- `system/fonts/<name>`
- `system/product/fonts/<name>`
- `system/system_ext/etc/<name>`

`<name>` 仅允许 `[A-Za-z0-9._-]`，不得为 `.` / `..`、不得含 `/`、空白或 shell 特殊字符。以 `.ttf` / `.otf` / `.ttc` 结尾时校验 SFNT 魔数（`00010000`、`4f54544f`、`74727565`、`74746366`）；以 `.xml` 结尾时仅允许 `system/system_ext/etc/*`，且必须非空、不含 NUL 字节、同时包含 `<familyset` 与 `</familyset>`。

## 前置检查与系统配置指纹

`preflight` 输出键（严格只读，无副作用）：

```text
theme_override=0|1
theme_fonts_dir=0|1
theme_webview_target=<target|absent|not_symlink|unknown>
misans_overlay_target=<target|absent|not_symlink|unknown>
product_misansvf_sha256=<sha256|unknown>
config_fingerprint=<64hex|absent>
baseline_config_fingerprint=<64hex|absent>
config_fingerprint_status=match|changed|no_baseline
baseline_xml_ready=0|1
module_disabled=0|1
```

配置指纹依次读取 `$SYS_ROOT` 下 4 个 HyperOS 字体配置文件（缺失记 `absent`）的 SHA-256，4 个全缺失时输出 `absent`，否则对规范化 4 行 `<path>=<sha256>` 再求 SHA-256：

- `/system_ext/etc/hyper_fonts.xml`
- `/system_ext/etc/hyper_font_fallback.xml`
- `/product/etc/mi_fonts_customization.xml`
- `/product/etc/misans_variable_fonts.xml`

`post-fs-data` 在元模块挂载前通过 `promote-pending` 把真实系统分区指纹原子写入 `runtime/boot_config_fingerprint.env`，并把现存原始 `hyper_fonts.xml` / `hyper_font_fallback.xml` 只读缓存到 `baseline_xml/`（附 `fingerprint.env`）。当 `$MOD_DIR/system/system_ext/etc` 存在（活动 XML 覆盖）时，`preflight` 与 `stage-bundle --config-fingerprint` 优先采用开机记录的真实分区指纹，避免把自身覆盖误判为 OTA 变更。开机晋升 `apply` 时若 release 的 `CONFIG_FINGERPRINT` 与当前真实分区指纹不一致，则拒绝晋升并保留原有覆盖树。

## 四类状态文件

状态目录 `$STATE_DIR` 下：

- `state/baseline.env`：初始基线 / 当前可见配置（`BASELINE_KIND`、`THEME_DIR_EXISTS`、`MISANS_OVERLAY_TARGET`、`PRODUCT_MISANSVF_SHA256`、`CONFIG_FINGERPRINT`）。
- `runtime/boot_config_fingerprint.env`：开机挂载前记录的真实系统分区配置指纹（`CONFIG_FINGERPRINT`、`CAPTURED_AT`）。
- `baseline_xml/`：挂载前原始系统 XML 只读快照（`hyper_fonts.xml`、`hyper_font_fallback.xml`、`fingerprint.env`）。
- `state/active.env`：当前生效方案（`RELEASE_ID`，`none` 表示无覆盖）。
- `state/pending.env`：待生效方案（`ACTION=apply|clear`、`RELEASE_ID`）；晋升时转为 `state/boot_promoted.env`，失败时改名为 `state/pending.failed.env` 并写入 `state/last_error.txt`。
- `state/last_verified.env`：上一份已验证方案，供 `rollback --to-last-verified` 使用。

`staging/<id>/` 与 `releases/<id>/` 各含 `payload/`、`manifest.tsv`（`rel_path<TAB>sha256<TAB>size<TAB>kind`）与 `release.env`。`runtime/boot_trace.log` 记录 `post-fs-data`/`service` 阶段带时间戳的过滤挂载快照（`KSU|hybrid|overlay|hyperfonts`）。

## 安全边界

1. 严禁写入 `/system`、`/product`、`/system_ext`、`/vendor`、`/data/system/theme`、`/data/fonts`；仅写 `$STATE_DIR` 与（仅 `promote-pending`）`$MOD_DIR` 内的覆盖树。
2. 保存方案遵循「独立暂存 + 完整校验 + 重启生效 + 重启前可撤销 + 保留上一份已验证方案」；`commit`/`rollback` 绝不改变当前挂载视图。
3. `$MOD_DIR/disable` 或 `$MOD_DIR/remove` 存在时 `promote-pending` 跳过，`post-fs-data.sh` 始终 `exit 0` 不阻塞开机。
4. 分区软链 `$MOD_DIR/product -> ./system/product`、`$MOD_DIR/system_ext -> ./system/system_ext` 仅在对应子目录存在且 `$SYS_ROOT/$part` 为目录、`$SYS_ROOT/system/$part` 为软链时创建，否则清理陈旧软链。
5. 所有 shell 脚本为 POSIX `sh`（Android `/system/bin/sh` mksh + toybox），禁用 bash 专属语法、不依赖 `jq`/`python`，文件与 zip 内统一 LF 换行。

## 打包与测试

在仓库根目录 `E:\Code\apps\HyperFonts` 执行：

```powershell
python -m unittest discover -s module -v
python module/pack_module.py                      # 输出 local/dist/hyperfonts-m1.zip
python module/pack_module.py --output <path.zip>   # 自定义输出
python -m unittest discover -s probe -v
```

`local/` 已在 `.gitignore` 中，打包产物严禁提交进仓库。安装 zip 到 SukiSU Ultra 后由 `customize.sh` 设置脚本权限并初始化状态目录。
