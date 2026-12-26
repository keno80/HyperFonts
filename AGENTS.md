# HyperFonts · AGENTS.md

## 0. 会话启用规则（必读）

- **外部 Skill 启用与缺失兜底**：若 `C:/Users/admin/.t3/custom/orchestrator/SKILL.md` 存在，则读取并在当前会话中启用该规则；若该文件不存在，则无需等待或报错，直接使用本文件（`AGENTS.md`）中的主控与子代理协作约束继续工作。**无论该 Skill 是否存在，本文件（`AGENTS.md`）中的模型与子代理配置优先级始终高于任何 Skill（含 `orchestrator/SKILL.md`）或全局默认规则，冲突时一律以本文件为准**。

- **主控推理强度覆写**：主控模型（Gemini Neon）的 Reasoning 仅使用 `Medium` 即可（无需 `High`）。

- **主控与子代理闭环协作约束（最高优先级，覆写 `orchestrator/SKILL.md` 中的默认分工与验收规则）**：
  - **主控（Orchestrator）职责边界**：
    - **该做**：
      - 需求澄清、架构与方案规划、任务拆分与风险评估；
      - 向子代理梳理清晰的目标、修改范围、约束与验收标准，按 6 档模型顺序默认串行派发任务；
      - 子代理完成后，必须审核其任务执行情况，逐项审查代码/文档 `git diff` 与验证结果，发现问题退回子代理修改；
      - 仅执行轻量只读检查（读文件、`git status`/`git diff`/`git log`、快速只读环境核查）以及真机只读状态核查、安装/推包验收与向用户汇报；
      - 验收通过后按功能点执行 `git commit` 与 `git push`（或按需委派）。
    - **严禁做**：
      - 严禁亲自编写或编辑业务代码、脚本、测试、项目文档（含 `AGENTS.md`、`PROGRESS.md`、`docs/` 等）；
      - 严禁亲自安装/配置开发工具链、下载依赖、写入本地配置文件（如 `local.properties`）或执行环境初始化脚本；
      - 严禁亲自执行单元测试、Gradle 编译/打包、模块打包脚本（如 `pack_module.py`）或其他重型构建/验证任务。
  - **执行子代理职责边界**：
    - **该做**：
      - 承担所有代码、脚本、测试、文档的编写与重构；
      - 承担本地开发工具链与依赖的安装配置（优先遵循用户指定的磁盘路径，如 D 盘）及本地配置文件生成；
      - 承担分层单元测试、静态检查、Gradle 编译打包（Debug/Release）与模块 zip 打包；
      - 严格遵守主控界定的修改范围，完成后向主控清晰汇报执行情况、改动文件清单、验证命令与结果及遗留风险。
    - **不做**：
      - 未经主控明确授权不顺带修改无关文件、不擅自执行 `git commit`/`git push`，也不擅自操作真机系统设置或重启手机。

- **执行子代理模型与回退顺序覆写（最高优先级，严格按以下 6 档顺序）**：
  - 仅在当前模型出现明确额度耗尽、限流或不可用时顺次自动回退至下一顺位；本顺序覆写 `orchestrator/SKILL.md` 中的默认执行模型与回退列表。
    1. `acpRegistry_codebuddy_code`（`driverKind: acpRegistry`） / `hy4.1-flash`（`thought_level: high`）
    2. `acpRegistry_codebuddy_code`（`driverKind: acpRegistry`） / `hy4.1-flash-paid`（`thought_level: high`）
    3. `acpRegistry_codebuddy_code`（`driverKind: acpRegistry`） / `glm-5.3-flash`（`thought_level: high`）
    4. `acpRegistry_codebuddy_code`（`driverKind: acpRegistry`） / `deepseek-v4.1-flash`（`thought_level: high`）
    5. `codex_cctq`（若当前环境无 `codex_cctq` 则直接使用 `codex`，`driverKind: codex`） / `gpt-6-luna`（`reasoningEffort: high`）
    6. `antigravity`（`driverKind: antigravity`） / `gemini-helium`（`thought_level: high`，若目标模型不支持该参数则省略直接派发）
  - **能力目录与推理参数兼容规则**：判定某模型是否可用前，若能力目录缓存未包含对应模型，应先通过 `orchestrator_capabilities` 刷新（`refresh: true`）再确认；若目标模型在能力清单中未声明 `thought_level`（或对应推理参数），派发时不强制传递该参数，直接派发由子代理模型自行确认。
  - **默认串行调度规则**：子代理任务默认严格串行执行，同一时间仅运行 1 个执行子代理，避免并发触发模型频控或文件冲突；除非用户明确要求并行，否则不得同时分派多个执行子代理。本规则覆写 `orchestrator/SKILL.md` 中的默认并发上限。

- **功能与进度文档**：查看当前里程碑、已完成决策、待办规划请阅读 [PROGRESS.md](./PROGRESS.md)；每次完成里程碑、重要修复或关键决策后，同步更新该文档。

---

## 1. 会话生命周期与开新线程约束

为避免单条对话上下文过度膨胀及缓存失效导致的高额 token 消耗，模型需在合适时机主动提醒用户开启新线程，并输出精简的交接摘要。

### 1.1 何时主动提醒开新线程
满足以下**任一**条件时，在回复末尾用 1–2 句话明确建议用户开启新线程：
1. **话题切换 / 任务闭环**：当前功能开发、Bug 排查或调研已告一段落（例如已完成验证、提交代码或确认方案），用户开始提出新的独立需求或切到无关模块。
2. **上下文过长**：当前线程已持续超过 15–20 轮交互，或经历过多次长输出、大文件读取、密集命令/日志排查，历史上下文明显冗长。
3. **跨时段续聊**：与上一轮对话间隔较久（如跨小时/隔天），且当前会话本身已较长时（缓存大概率已失效，继续在原线程追问会按全价重传全部历史）。
4. **陷入反复排查**：同一问题在当前线程尝试多轮仍未定位，上下文已堆满无效报错与过时假设，适合带着已排除项开新线程重新切入。

> 提醒原则：不要打断正在进行的原子步骤；如果本轮只是收尾或顺手答疑，先完成当前回复，再在末尾附带提醒与交接块。

### 1.2 开新线程时的交接模板
提醒开新线程（或用户要求总结交接）时，提供可直接复制粘贴到新线程首条消息的精简交接块（控制在 300–500 字以内，只保留事实与决策，不粘贴大段日志或历史对话）：

```text
【任务交接】
- 项目/分支：E:\Code\apps\HyperFonts（main，关键 commit：<hash>）
- 目标：<新线程要解决的唯一核心目标>
- 已完成与现状：<已落地的改动、已验证的结论、当前卡点>
- 关键文件/入口：<最相关的 3–5 个文件路径或关键类/函数名>
- 约束与避坑：<已排除的错误方向、不可触碰的约束、测试/构建命令或设备信息>
- 下一步：<希望新线程直接开始执行的第一步>
```

---

## 2. 项目概览与技术决策

- **项目名称**：HyperFonts（面向小米 17 Pro Max 的系统字体管理工具，重启生效的 Systemless 方案）
- **包名 / Application ID / Namespace**：`com.hyper.fonts`
- **本地路径 / 远程仓库**：`E:\Code\apps\HyperFonts` · `https://github.com/keno80/HyperFonts.git`（`main`）
- **目标设备与环境**：小米 17 Pro Max（型号 `2509FPN0BC` / `popsicle`，HyperOS 4 / Android 17 / API 37，SukiSU Ultra + 元模块）
- **客户端技术栈**：Kotlin + Jetpack Compose + **Miuix 组件库**（`top.yukonga.miuix.kmp`，纯 Android 优先选用 `miuix-android` 或按模块引入 `miuix-ui` / `miuix-preference` / `miuix-icons`）+ `libsu` + Android 原生 `Typeface`（按需引入原生字体工具，如 HarfBuzz、FreeType）
- **API 策略**：**直接面向高版本 API**（`compileSdk = 37` / `targetSdk = 37`，`minSdk` 直接取高版本 API，不做旧版 Android 兼容包袱）
- **规划目录结构**：
  | 目录 | 用途 |
  | :--- | :--- |
  | `docs/` | 设计文档、真机验证清单与脱敏结论（公开仓库可提交） |
  | `probe/` | M0 真机只读探测脚本与离线字体解析器 |
  | `module/` | SukiSU Ultra 普通模块与受限管理 CLI |
  | `app/` | Android 客户端 |
  | `tools/` | 开发机字体处理与验证辅助工具 |
  | `local/` | 本地未脱敏原始报告、系统字体与用户字体，已加入 `.gitignore` 严禁提交 |
- **首版非目标**：不做热更新、不做分应用字体、不做跨 ROM 适配、不依赖 Zygisk / LSPosed / 常驻 Root 服务、不直接写入系统分区或厂商主题目录、不依赖 Android 特权字体更新接口、首版不做人工笔画扩张/收缩。

架构与字体处理细节见 [docs/design.md](./docs/design.md)，真机探测与验收清单见 [docs/device-validation.md](./docs/device-validation.md)，产品说明见 [README.md](./README.md)。

---

## 3. 核心工程约束与安全红线

1. **修改范围克制与 Git 纪律**：
   - 只修改用户明确要求的区域、逻辑或问题，**严禁顺带改动无关文件**。
   - **按功能点提交并推送**：每次完成并验收一个独立功能点后，按功能点拆分 `git commit`（避免将多个不相关的功能改动混入单个大提交，每个 commit 保持单一职责与清晰的提交说明）并推送至远端 `origin main`；提交时本仓库 Git 身份固定为 `keno80 <1211582428@qq.com>`。
2. **Systemless 与安全切换红线**：
   - 不直接改写系统分区、厂商主题目录和 `/data/fonts`；仅通过 SukiSU Ultra 元模块挂载普通模块提供的覆盖文件。
   - 保存方案必须遵循「独立暂存 + 完整校验 + 重启生效 + 重启前可撤销 + 保留上一份已验证方案」，避免截断或原地改写当前挂载文件。
   - 状态必须区分四类：**初始基线 / 当前可见配置**、**当前生效**、**待生效**、**上一份已验证方案**；初次扫描若检测到其他覆盖，应标为当前可见配置，不能直接认定为出厂基线。
   - 探测报告严格区分「文件存在 / 配置引用 / 运行时验证」三类证据，未知项保留为未知，不得推测为结论。
   - 无法确认主题管理器覆盖、文件来源或元模块路径支持时停止部署，并向用户说明原因。
3. **隐私与脱敏红线**：
   - 公开仓库仅存脱敏结论；设备序列号、完整挂载日志、原始系统字体、用户导入字体一律留在 `local/`，禁止提交。
4. **真机调试纪律**：
   - **M0 阶段严禁写入、挂载、切主题或重启**；禁止擅自修改手机系统设置或打开无关 App。
   - 小米真机截屏使用 `adb shell screencap -p /sdcard/...` 后 `adb pull`（**禁止 `adb exec-out screencap -p`**，会混入多屏警告导致 PNG 损坏）。

---

## 4. 常用命令与验证分层

工作目录：`E:\Code\apps\HyperFonts`（PowerShell）。

### 4.1 M0 真机只读探测（当前阶段）
```powershell
# 只读探测，输出写入 local/，不提交
python probe/run_probe.py

# 离线字体解析器与探测脚本单测
python -m unittest discover -s probe -v
```

### 4.2 分层验证原则（避免小改动反复耗时）
- **小功能点 / 局部迭代 / 审计返工（默认）**：**不要运行全量单元测试**，仅做语法/编译快验或运行受影响的单个测试类/测试方法（如 `--tests ...` 或单个 unittest 方法）；需要真机快验时仅编译 `:app:assembleDebug`（跳过 R8 混淆与资源压缩）。
- **本轮全部功能点完成后 / 最终定稿验收 / 跨模块重构 / 发布前**：再统一运行全量单元测试（`module/`、`probe/`、`:app:testDebugUnitTest`）及 `:app:assembleRelease`（含 R8 混淆与资源压缩）。
- 单元测试与 Gradle 编译打包由执行子代理完成，主控仅审计 diff 与执行真机只读/安装验收。

### 4.3 Git 推送禁用交互提示（按功能点提交后推送）
```powershell
$env:GIT_TERMINAL_PROMPT='0'
git push origin main
```
