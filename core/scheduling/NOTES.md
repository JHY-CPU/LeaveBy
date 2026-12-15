# core:scheduling 实现说明

## 交付内容

- `SchedulingEngine.kt`：`object SchedulingEngineCore`，提供与契约同签名的 `planTask` / `replan` / `applySelection`；`SchedulingContract.kt` 的 `SchedulingEngine` 仅做薄委托（由 lead 修改）。
- `src/test/kotlin/.../SchedulingFixtures.kt` + `PlanTaskTest.kt` / `ReplanTest.kt` / `ApplySelectionTest.kt`：固定时钟 **2026-12-10（Asia/Shanghai 本地时间）** 的 JUnit4 单测，共 **74** 个（37 + 12 + 25），不读取系统时钟、不访问网络。
- 未改契约、`core/model`、Gradle 文件或 app 代码。

## 测试命令与结果

```powershell
.\gradlew.bat :core:scheduling:test --console=plain
# BUILD SUCCESSFUL
# PlanTaskTest 37 / ReplanTest 12 / ApplySelectionTest 25，0 failed / 0 skipped
```

> **中文路径的 Gradle 环境坑（非代码问题）**：本机项目路径含中文。Gradle 8.13 在 Windows 上把测试 worker 的 classpath 写成 UTF-8 argfile，而 JVM 以 GBK 读取该 argfile，结果三个测试类全部 `initializationError: ClassNotFoundException`（编译与手动 `java -cp` 都正常，属于 Gradle 已知问题）。本项目根执行会撞到，未改根配置。可行规避：用 ASCII 路径访问工程，例如本次验证使用的 junction
> `%TEMP%\aidaily-project-link` → 仓库根目录（`scripts/run-tests.ps1` 会自动建立这个 junction），
> 在该目录执行 `.\gradlew.bat :core:scheduling:test --console=plain` 即全绿。若出现 Kotlin 增量缓存奇怪的 unresolved reference，加 `--rerun-tasks` 全量重编即可。
> 另：`:core:scheduling:test` 的测试类均为普通 JUnit4（`useJUnit()`）；纯 Java 手动复跑同样通过。

## 关键语义与假设

### 时间与关闭边界

- 区间一律左闭右开 `[start, end)`：任务恰在关闭时刻办完有效（margin=0 并提示现场排队可能超时）；块在 `end` 结束，下一段可从 `end` 开始。
- `planTask` 忽略 `date` 之外的所有块；忽略 `kind==TASK && taskId==task.id` 的本人块；其余所有同 date 块（固定的 COURSE/MEETING/REST、其他 TASK，含未锁定）都占用。
- 关闭来源：`windowEnd` 与「明确截止」（`deadline != null && deadlinePrecision != NONE`）中较早者。只取落在 `date` 当天或更早的来源；**更晚日期**的来源不约束当天；**更早日期**的来源仍参与取较早者，于是得到过去的 `effectiveClose`，自然判定为已关闭（INFEASIBLE）。
- `deadlinePrecision == DATE`：内部边界为 `deadline 当日 23:59`（即使字段带了 18:00 等时间也忽略）；所有 reasons 只说“当天截止/当天内”，绝不出现 `23:59`。
- 资料齐全且当天没有任何关闭来源（例如只有明天的 deadline、没有窗口）：内部用当天 `23:59` 作为搜索边界，`closeSource = NONE`，`effectiveClose = 当天 23:59`；原因句写“当天内”。这样 `latestDeparture` 始终可算。
- 截止与窗口结束同一时刻：`closeSource = DEADLINE`。
- `windowStart`：开始日早于规划日视为已开放（不加下限）；当天或更晚则作为开门下限 `max(arrive, windowStart)`。`planTask` 的起点公式保证不会为等待而提前出发；`applySelection` 允许候选块早于 `windowStart - walk` 出发（早到按公式等待，块尾需覆盖实际办完时刻）。
- 资料不齐（NEEDS_INFO）时：`effectiveClose` 若显式可算则给出（无则 null），`requiredMinutes` 能算则给，`latestDeparture` 一律 null（“资料齐全”才计算），不建议时段/最早办完。
- 无截止且无窗口结束（包括只有 windowStart）：missingInfo 记“截止时间或办理窗口”。

### planTask

- 候选空档 = 当天 `[00:00, 次日 00:00)` 扣掉占用；每个空档独立判断，绝不拼接。
- 每个空档：`start = max(gap.start, now, windowStart - walk)`，`arrive = start + walk`，`serviceStart = max(arrive, windowStart)`，`finish = serviceStart + queue + handling`；要求 `start < gap.end` 且 `finish <= gap.end`，`finish > close` 的段不能 READY。取第一个（最早的）可行段。
- `latestDeparture = effectiveClose - (walk + queue + handling)`，READY/INFEASIBLE 都计算（资料齐全即算，与当前是否有空档无关）。
- `earliestFinishIfInfeasible`：忽略关闭、但遵守 now / 占用 / 开门 / 当天结束的最早办完；找不到满足“完整行程落在某连续空档内”的段就为 null（同时 `overrunMinutes = null`）。`overrunMinutes = max(0, earliestFinish - effectiveClose)` 的分钟差。
- 原因句模板（首句给 UI）：
  - READY 窗口：`16:00–16:25 可办理，办完距 17:00 关门还有 35 分钟。`
  - READY 截止：`…办完距 16:50 截止还有 25 分钟。`；仅日期：`…办完仍在当天内，距当天截止还有 N 分钟。`
  - margin=0：`…恰在关门前办完，余量为 0，现场排队可能超时（17:00 关门）。`（截止/仅日期用“截止”措辞）
  - INFEASIBLE 有 earliest：`最早 17:10 办完，比 17:00 关门晚 10 分钟。`；截止用“比 HH:mm 截止晚…”；仅日期用“已超过当天截止 N 分钟”（不提 23:59）。
  - INFEASIBLE 无 earliest：`今天已没有足够的连续时间（需 25 分钟）。`（规划日≠now 日时用“当天”）
  - 第二句固定为用时拆分（路程 + 排队 + 办理 = 共 N 分钟），便于复算。
- `blockedBy` 本版未填充（保持 null，留给未来“被哪个固定块推后”的语义）。

### replan

- 只在 `request.date` 当天的块上找直接冲突：`kind == TASK && !locked && taskId 对应 status == TODO 的任务`，且与任意非 TASK 固定块（不要求 locked）相交。`WAITING`、锁定 TASK、找不到任务的块、仅与其他 TASK 相交的块都不算直接冲突，也不会被主方案移动。
- 主方案：移除全部直接冲突块，按旧开始时间（再按旧结束、id）排序，逐个用与 planTask 相同的评估求新时段；已放入的新块与同一任务其他冻结块显式作为额外占用，防止互相重叠。成功生成 `ScheduleChange(id = "replan-${taskId}-${oldBlockId}")`。
- change.reason = `原时段 16:00–16:25 与 16:00–16:30 有会（临时会议）冲突；改到 16:30 出发，16:55 办完，距 17:00 关门还有 5 分钟。`（课程→有课、锁定休息→有锁定的休息；多个 blocker 用“、”；margin=0 用“恰在关门前办完，余量为 0，现场排队可能超时”）。
- 主方案无解（含部分无解）→ `unresolvedTaskIds` 记录（按首次失败顺序去重），`notes` 带“主方案无法排入「…」：<原因首句>”。
- 备选 `broaderAlternative`：仅当主方案有 unresolved 时尝试；候选 = 当天未锁定、非直接冲突、非直接冲突任务、TODO、资料齐全的 TASK 块。先排全部主冲突（旧开始序），再排额外任务；只有全部排入且主冲突全部解决才采用。在可行候选中取「总偏移分钟数最小 → 额外任务新开始更早 → 块 id」的一个。额外项 `isBroaderScope = true`，`title = 若也移动「打印实验报告」`；所有非主/额外块保持原位。`rhythm` 本轮不参与排序/缓冲（`RhythmPreferences.bufferMinutesFor` 未用，当前默认 NORMAL 缓冲为 0；留给后续节奏规则）。
- 无直接冲突：`changes=[]`、`unresolvedTaskIds=[]`、`notes=["当前安排没有冲突"]`。

### applySelection

- 顺序：版本 → 空选择 → 选中 id 是否存在 → 结构/任务 → 旧块状态（STALE）→ 新时段时间/窗口/关闭/时长（NEW_CONFLICT）→ 与保留块/其他新块重叠（NEW_CONFLICT）。
- 只校验并移动/移除勾选的 changes；未勾选的块原样保留（即使仍与固定块冲突也允许）。初始工作块 = `currentBlocks` 去掉被勾选移动/移除的旧块。
- 旧块不存在、或 `start/end` 与 `change.oldStart/oldEnd` 不一致 → `STALE_BLOCK`；勾选的旧块必须是未锁定的 TASK 块。
- 新时段：`start >= now`、`end > start`、同一天且不跨次日、`finish <= end`、`finish <= effectiveClose`、`end <= effectiveClose`。允许块尾略晚于 finish（少量缓冲，仍受关闭与占用约束），也允许早到等待（end 需覆盖等待后的 finish）。任何额外重叠 → NEW_CONFLICT；结构/类型/跨日/零长度 → INVALID_CHANGE。
- 成功：保留旧 block id；更新 `start/end/title/updatedAt=now/version+1/origin=REPLAN`；`locked/isDemo/kind/note/createdAt/date/taskId` 不变；未选块逐字段原样；返回完整 blocks（其他日期块也在）；顺序保持 currentBlocks，新建的追加在末尾。
- 版本冲突 message 固定为 `安排刚有变化，重新看一下`（无句号，与要求一致）。其他失败 message 带具体中文原因。失败时 `blocks` 为空（未改任何状态），success message 为 `已采用 N 项调整。`。
- 兼容 `ScheduleChange` 的 create / remove：create 的块 id 用 `change.id`（若被占用加 `-2`…后缀；契约无 newBlockId）；remove 仅校验旧块存在且未变、未锁定、kind TASK 后移除。本版 replan 只产生 move。

## 契约缺口 / 可改进建议

1. `ScheduleChange` 没有 `newBlockId`/目标块 id：create 语义无法表达稳定 id（本实现用 `change.id` 兜底）。若正式支持新建，建议加 `newBlockId: String?`。
2. `ReplanProposal` 只有 `unresolvedTaskIds`，单项诊断只能塞 `notes` 字符串；建议加 `unresolvedReasons: Map<String, List<String>>` 或让 unresolved 带 `TaskScheduleProposal`。
3. `blockedBy` 在现有契约无明确生成规则，本实现留空；建议明确“取导致新时段被推后的固定块标题”等规则，或移除。
4. `rhythm` 传入 replan 但本版规则没有定义缓冲/负担偏好如何影响候选；建议明确 `bufferMinutesFor` 应加在何处（例如空档后/前、是否影响 latestDeparture），否则保持不影响排程。
5. `CloseSource.NONE` 在“资料齐全但没有当天关闭来源（只有未来日期截止）”时被用作“按当天 23:59 内部边界”；若希望此类任务不可排/需提醒改天，需要契约或调用方明确。
6. `ApplySelectionResult` 失败时没有回传现行 blocks/差异；当前失败返回空 blocks。
7. `deadlinePrecision == DATE` 的内部边界取 `23:59`（分钟精度）；如未来需要支持秒级或跨夜窗口，需要说明。
