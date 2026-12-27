# HyperFonts

HyperFonts 是面向小米 17 Pro Max 的系统字体管理工具。用户可在 Android App 中导入字体、调整字重并预览，保存方案后重启手机，由 SukiSU Ultra 配合元模块加载自定义字体。

**M0–M4 均已完成。** 已在小米 17 Pro Max / HyperOS 4 / Android 17 上完成真机闭环验证，当前客户端版本为 `v0.3.0`（`versionCode=3`），模块版本为 `v0.1.0`（`versionCode=4`）。

## 首版范围

| 项目 | 目标 |
| --- | --- |
| 设备 | 小米 17 Pro Max |
| 系统 | HyperOS 4 / Android 17 |
| Root 环境 | SukiSU Ultra + `Hybrid Mount 6.3.0` |
| 生效范围 | 使用系统字体的界面和应用。应用自带字体可能保持原样 |
| 生效时间 | 下次重启，允许稍后重启或撤销待生效方案 |
| 恢复方式 | 取消 HyperFonts 的覆盖并重启，保留原始系统分区文件 |

首版不做热更新、单独指定应用字体或跨 ROM 适配，也不依赖 Zygisk、LSPosed 或常驻 Root 服务。

主用元模块配置为 `[rules.hyperfonts] default_mode = "vfs"`，以规避 `kernel_umount` 对覆盖挂载的影响。无 VFS 支持时可选 `overlay` 配合 `disable_umount = true` 作为兼容回退，客户端会识别该通道并提示其全局关闭 umount 隐藏、降低其他模块 Root 隐蔽性的风险；模块状态页同时展示只读模块版本与系统字体状态（`key_miui_font_weight_scale`、`is_default_font`）。

## HyperOS 4 字重调节

HyperOS 4 粗细滑块通过 `key_miui_font_weight_scale` 控制可变字体的 `wght` 轴。需要保留系统滑块联动时，使用含 `wght` 轴的可变 TTF 单文件覆盖；需要固定目标字重时，可直接在预览页通过应用内置 HarfBuzz `hb-subset` 执行设备端静态化：无需 Root，在普通应用私有目录离线生成单字面静态字体，自动完成可变表与 `fvar` 残留、字符覆盖及可部署性强校验后去重导入字体库，并提供「打开该静态字体去部署」一键跳转。原 `tools/font_inspector.py instantiate` 开发机命令行保留为高级折叠项，另行复制命令手动静态化。实验性 XML 映射默认折叠（HyperOS 4 实测仅改写 `stylevalue` 不改变实际渲染粗细）。主题管理器字体覆盖优先于 HyperFonts VFS，发布前需切回系统默认字体。

字体库以零 Root 非阻塞 SHA-256 高亮当前生效字体，区分「当前生效方案 / 系统当前字体 / 当前设备字体」；待生效态提供「稍后重启 / 立即重启（二次确认）」手动入口，绝不自动重启。

## 预期使用流程

1. 授予 Root 权限，检查元模块并扫描当前系统字体配置。
2. 导入字体，查看字符覆盖范围、字重和可变轴，预览中英文、数字与标点。
3. 保存字体方案。校验通过后，App 分别显示当前方案与待生效方案。
4. 选择「立即重启」或「稍后重启」。再次启动后检查实际挂载和显示效果。
5. 如需恢复，选择「恢复系统字体」并重启。无法打开 App 时，可尝试在 SukiSU Ultra 中禁用 HyperFonts 并重启。

## 开发文档

- `app/`：Android 客户端与 UI。
- `module/`：Systemless 模块、`hyperfonts-ctl` 与开机发布逻辑。
- `probe/`：M0 真机只读探测与离线解析器。
- `tools/`：字体检查、静态实例化与 XML 验证工具。
- `docs/`：设计、设备验证与阶段验收报告。

## 快速构建与打包

```powershell
python -m unittest discover -s probe -v
python -m unittest discover -s module -v
python -m unittest discover -s tools -v
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
python module/pack_module.py
```

## 文档索引

- [架构与字体处理方案](docs/design.md)
- [真机探测与验收清单](docs/device-validation.md)
- [M0 探测报告](docs/m0-probe-report.md)
- [M1 验收报告](docs/m1-validation-report.md)
- [M3 验收报告](docs/m3-validation-report.md)
- [M4 验收报告](docs/m4-validation-report.md)
- [里程碑进度](PROGRESS.md)
