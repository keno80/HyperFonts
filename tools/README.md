# tools · 开发机字体辅助工具

基于 Python 3 + `fontTools` 的**离线**字体检查与可变字体实例化工具，用于 M3/M4 阶段在开发机核对字体兼容性、校验 HyperOS XML 配置副本，以及对比粗细滑块与自定义映射时生成静态/部分实例。仅操作开发机本地文件，不接触设备系统分区。

依赖安装：`python -m pip install fontTools`

> 隐私红线：真实系统字体与用户字体一律留在 `local/`（已 gitignore），**禁止提交到仓库**。所有示例输出路径统一放在 `local/out/`，单测使用内存/临时目录动态合成的最小字体，不读取 `local/` 中的字体。

## 1. inspect — 字体检查

读取 `.ttf` / `.otf` / `.ttc`（`--face` 选择 TTC 索引），输出容器类型、大小、SHA-256、名称、`OS/2.usWeightClass`、`fvar` 全部轴与命名实例、混排样张去重码点覆盖与缺失码点，并判断是否兼容 HyperOS 默认 `MiSansVF` 的 `[150, 700]` 映射区间。

```powershell
python tools/font_inspector.py inspect local/fonts/candidate.ttf
python tools/font_inspector.py inspect local/fonts/candidate.ttc --face 2 --json
```

若 `wght` 轴未覆盖 `[150, 700]` 或不含 `wght` 轴，会提示需挂载 XML 配置副本（`hyper_fonts.xml` / `hyper_font_fallback.xml`）。

## 2. instantiate — 可变字体实例化

使用 `fontTools.varLib.instancer.instantiateVariableFont` 生成静态或部分实例；输出不得覆盖源文件，自动创建父目录，并校验输出非空且可被 `TTFont` 重新打开，打印源/目标 SHA-256、大小、`OS/2.usWeightClass` 与剩余 `fvar` 轴。

```powershell
# 固定 wght 生成静态实例（fvar 移除）
python tools/font_inspector.py instantiate local/fonts/candidate.ttf --output local/out/candidate_wght450.ttf --wght 450

# 固定多个轴生成部分实例
python tools/font_inspector.py instantiate local/fonts/candidate.ttf --output local/out/candidate_partial.ttf --axis wght=520 --axis wdth=95
```

请求轴必须存在且取值在 `[min, max]` 内，否则返回非 0。

## 3. check-xml — HyperOS XML 配置副本校验

解析 `hyper_fonts.xml` / `hyper_font_fallback.xml`（拒绝 `<!DOCTYPE>`，根节点须为 `familyset`），按 `<family>` 分组收集指向 `MiSansVF_Overlay.ttf` 或 `MiSansVF.ttf` 的 `<font>` 条目，校验按 `weight` 升序排列时 `<axis tag="wght" stylevalue="..."/>` 单调不减；提供 `--font` 时额外核对字体含 `wght` 轴且所有 `stylevalue` 均落在 `[min, max]` 内。

```powershell
python tools/font_inspector.py check-xml local/out/hyper_fonts.xml --font local/fonts/candidate.ttf
python tools/font_inspector.py check-xml local/out/hyper_font_fallback.xml
```

任一校验失败打印明确错误并返回非 0；全部通过打印摘要并返回 0。

## 离线单测

```powershell
python -m unittest discover -s tools -v
```
