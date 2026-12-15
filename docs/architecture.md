# 架构与实现说明

## 1. 分层与模块

```
app ──┬─ core:ui (Compose 主题/通用组件)
      ├─ core:database (Room entities/DAO/Converters)
      ├─ core:network (DTO/Retrofit 抽取客户端)
      ├─ core:scheduling (纯 Kotlin 排程器)
      └─ core:model (纯 Kotlin 领域模型)
server (Ktor 3, 独立 JVM 服务，仅做抽取适配与校验)
```

- `core:model`：任务、候选、草稿、跟进、日程块、调整记录、提醒意图、节奏偏好与枚举。没有 Android/网络/数据库依赖，可在固定时钟下测试。
- `core:scheduling`：`SchedulingEngine` 是纯函数的门面，委托给 `SchedulingEngineCore`。三个入口：`planTask`、`replan`、`applySelection`。不读系统时钟、不使用 Android、不写库；`now` 与 `baseVersion` 全由调用方传入。74 个 JUnit4 测试覆盖时间边界。
- `core:database`：Room schema（v1，`exportSchema=true`，schema 在 `core/database/schemas`）；9 张表；`Converters` 负责枚举/时间/少量受控 JSON（证据、材料、变更差异等）。不存 UI 状态。
- `core:network`：抽取请求/响应/错误 DTO 与 `ExtractionClient`（OkHttp + Retrofit + Kotlinx Serialization）。`Json { encodeDefaults = true; explicitNulls = false }` 很关键：`schemaVersion` 有默认值 1，必须显式发出；服务端按必填校验。
- `app`：
  - `AppContainer`：手动装配 `DailyDatabase → DailyRepository → PreferencesStore → OcrEngine / NotificationHelper / ReminderScheduler`。没有使用 Hilt；减少编译与测试链风险。
  - `ui/AppViewModel`：唯一应用状态机；把 DataStore 偏好、演示/真实时钟、Room 快照、覆盖层（预览/提示/忙碌）组合成 `AppUiState`；对外只暴露意图方法。
  - `ui/screens`：Today、Plan、Rhythm、Inbox、Draft、TaskDetail、ManualTask、Settings；`ui/sheets`：DemoConsole、ReplanPreview。
  - `reminder`：`ReminderScheduler`（AlarmManager 真实模式 / 演示投递模拟）、`ReminderReceiver`、`BootReceiver`、`NotificationHelper`。
  - `ocr`：`MlKitOcrEngine`（中文模型随包）。
  - `share`：`ShareEntryActivity`（系统 `ACTION_SEND` 文本或单张图片 → 预览 →「先收下」→ 私有草稿/OCR）。
- `server`：`Application.module` + 配置；路由、鉴权、限流、幂等、规则 provider、OpenAI 兼容 provider、输出校验、统一错误信封。详见 `backend.md`。

## 2. 状态流：一个 `AppViewModel` + 一组 Room Flow

```
Room observeX() ─┐
PreferencesStore ─┼─ combine → buildState(data, prefs, ticker, overlay) → AppUiState
ticker (30s) ────┤                         │
overlay (UI) ────┘                         ├─ draftReviews（为待核对候选实时算 planTask）
                                           ├─ taskProposals（忽略该任务自己的 TASK 块后重算）
                                           └─ todayFocus（今日可行动项排序）
```

- **固定时钟**：DataStore 保存 `demoMode` 与 `demoMinute`；`nowFor()` 在演示模式下返回 `2026-12-10 at demoMinute`，真实模式用设备时间。所有计算（排程、今日焦点、提醒投递、演示数据判断）都用这个时钟；Kotlin 单测另外显式传 `now`，不共享此层。
- **可见数据**：真实模式（`demoMode=false`）过滤 `isDemo=true` 的实体，演示数据仍留在库中，切回演示可见；`clearDemoData` 真正删除。用户自己新建的实体 `isDemo=false`，不受演示重置影响。
- **overlay**：`PendingReplan`、`UiMessage`（Snackbar 文案 + 可撤销记录 ID）、`busy`、提取/OCR 状态、AI 健康、通知/精确闹钟能力。UI 只读 `AppUiState`，事件/异步导航通过 `SharedFlow<AppNavigation>`。
- **操作串行化**：`launchOp` 用 `Mutex` 串行化写操作；`launchOp(busy=false)` 用于候选选择、步进等小改动，避免每点一次 + 就全屏禁用。Repository 仍保留幂等（重复确认/采用）与版本检查。

## 3. 关键时间语义

- 存的是 `LocalDateTime` + 时区字符串（默认 `Asia/Shanghai`）；当前比赛版不跨时区换算设备时间，时段都按计划地时区。
- 关闭时刻 = `min(windowEnd, deadline)`；只有日期（DATE）时内部用当日 23:59 作边界，但 UI/原因句只显示“当天/周五前”，绝不把它说成 23:59 截止。
- 任务块表示从出发到办完的连续区间：`去程 walk + 等待开门（如有） + 排队 queue + 办理 handling`。去程可以早于开门；排队与办理必须落在窗口内；`end <= 关闭时刻`（恰在关闭时办完合法，余量 0 时提示现场排队可能超时）。
- 最晚出发 = `关闭时刻 − (walk + queue + handling)`；与当前有没有空档无关。
- 空档搜索：按固定/已确认占用得到左闭右开空闲段；用最早可行出发 `start = max(gap.start, now, windowStart−walk)` 计算结束，落在同一段且不晚于关闭时刻才 READY；两个小空档绝不拼接。
- 无解时 `earliestFinishIfInfeasible` 忽略关闭限制仅遵守占用/now 得到最早可完成时刻，`overrunMinutes` 为超出关闭的分钟数；无完整空档则为空。
- 当天没有关闭来源/未来截止：设计决策见“已知取舍”。`isTodayPlannable(task, today)` 只让当天到期的任务进入今日可排程；未来截止（打印/取件/报销）显示“到当天再安排”。这避免把明天的 15:00 错当成今天 23:59。

## 4. 局部重排

1. `replan(request)` 找出与固定块（非 TASK，包括锁定休息）相交、且未锁定、状态为 TODO 的 TASK 块作为“直接冲突”。
2. 主方案冻结其他所有块；移除全部直接冲突块后按旧开始时间逐个 `planTask`，把已排入的新块加入临时占用。
3. 每个冲突任务产生一个 `ScheduleChange`：旧/新起止、理由、余量，稳定 ID `replan-<taskId>-<oldBlockId>`。`baseVersion` 随 `ReplanProposal` 带回。
4. 若主方案有未解决项，尝试额外移动一个未锁定、非直接冲突的任务作为 `broaderAlternative`（单列“若也移动”）；全部成功才提供，不会静默扩大范围。
5. UI 的 `PendingReplan` 在勾选时更新 `selectedChangeIds`；编辑的是原有 `ScheduleChange` 列表，未选中的保持原样。
6. `applySelection(request)` 的规则：先看 `currentVersion == proposal.baseVersion`；校验每个已选旧块仍在原处；把最终选中的一组变更从当前占用中移除后重新叠加、检查互不重叠、不撞固定/未移动块、不早于 `now`、仍在窗口/关闭内；成功则保留旧 block id、更新时间/版本/origin、返回完整新块列表。任何一步失败都返回空 blocks 与原因，不半写。
7. 仓库层在 Room 事务内调用 `applySelection`，成功后写 blocks、AdjustmentRecord、重建/取消提醒意图、任务事件，并 `schedule_meta.version = old+1`。`applyReplan` UI 收到 `revisionConflict=true` 时重新 `computeReplan` 并更新为“安排刚有变化，重新看一下”。
8. `broaderAlternative` 通过 `proposal.copy(changes = alt.changes)` 交给同一 `applySelection`；不会修改 proposal 或扩大范围而不告知。

## 5. 确认、采用与事务

- `confirmDraft(ConfirmDraftRequest)`：在同一个 Room 事务里读取最新草稿/候选/占用/版本；对每个 `MINE` 候选建 Task（已有 `taskId` 则跳过，重复确认幂等）；若 `adoptCandidateId` 非空，则重算 `planTask`、校验版本、建议起止与页面所见一致、要求 READY，然后建 ScheduleBlock、写 ReminderIntent（按计划出发与最晚出发选项去重/去过期）、写 AdjustmentRecord(PLAN_APPLY) 与 TaskEvent；最后更新候选为 CONFIRMED、按剩余候选重算草稿状态，必要时清理私有图片副本；`schedule_meta` 仅在有日程变化时 +1。
- **提醒意图**：`ReminderIntent(id, taskId, type, triggerAt, title, body, status, operationId, isDemo)`。读屏/通知文案分开；私有材料通知由 NotificationHelper 用 `VISIBILITY_PRIVATE` 与“有一件待办”遮住。
- **完成**：任务置 DONE、completedAt、version+1；删对应 TASK 块；提醒 CANCELLED；active followup → CANCELLED；写 AdjustmentRecord(COMPLETE, beforeStatus/afterStatus, changes 旧块→null) + TaskEvent；meta version+1。
- **取消**：同上，状态 CANCELLED，事件说明是明确结束。
- **等回复**：只把 active FollowUp 置 `active=false, lastResult=STILL_WAITING, lastContactedAt=now`，撤 FOLLOW_UP 提醒，任务仍 WAITING；nextAction 变为等回复；写 FOLLOW_UP 调整记录与事件。不结束主任务。
- **已收到材料**：所有材料 ready；WAITING→TODO；followup inactive/RECEIVED；撤跟进提醒；nextAction=提交报销单；`beforeStatus/afterStatus` 记入 RECEIVE_MATERIALS 记录；原 deadline 不动。补偿：把描述也改为“已收到发票…”。
- **新约定**：把 deadline/窗口更新到新值，删除旧 TASK 块并撤相关计划提醒，写事件/调整；首页重新给出建议；不改写原截止的历史（调整记录里保留旧块）。
- **撤销**：见下。

## 6. 撤销与历史保护

`undoAdjustment(adjustmentId)` 只允许 `PLAN_APPLY / REPLAN_APPLY / COMPLETE / CANCEL`，且原记录未撤销；当前状态必须仍与记录的 after-state 一致（块存在且起止一致，或应移除的块仍不存在），否则拒绝并提示先看最新变更，防止覆盖后来编辑。

- 反转 `PLAN_APPLY`（创建）：删除该块，任务回待安排。
- 反转 `REPLAN_APPLY`（移动）：先移除当前新块；只有当原时段满足 `start >= now`、`end <= 有效关闭`、且不与当前任何块重叠时，才恢复旧块；否则放回待安排，**不覆盖**新会议/新编辑。
- 反转 `COMPLETE/CANCEL`（移除）：任务恢复 beforeStatus、清 completedAt；对每个移除的旧块按同样规则恢复；若旧块已被占或已过去，则放回待安排。WAITING 恢复时尝试重开最近一条 followup。
- 恢复的块按该任务历史提醒类型（PLANNED/LATEST）重建提醒；旧提醒先 CANCELLED；撤销本身也记录为新版本 AdjustmentRecord(UNDO, undoOf=原id)，并把原记录 `undone=true`。
- 撤销后 meta version 再 +1；undo 记录本身不可再撤销。

## 7. 提醒链路

- `ReminderScheduler`：
  - 真实模式：`AlarmManager.setExactAndAllowWhileIdle`（API 31+ 若 `canScheduleExactAlarms` 可用）；否则 `setAndAllowWhileIdle` 近似；`PendingIntent` 携带 reminderId（稳定 requestCode=hash）。只给“仍 live 且 triggerAt > now、任务未结束”的意图排闹钟；切换演示模式时取消已跟踪的闹钟；每次操作后 `reconcile` 是对账入口。
  - 演示模式：不排真实 AlarmManager；`deliverDemoReminders(previousMinute, currentMinute, ...)` 只在时钟**跨过**某提醒时触发一次。触发前检查：提醒仍 live、任务未结束、触发时刻匹配当前块/最晚出发、计划是否仍 READY、lateMinutes 是否在允许范围；重复触发时状态已变，不会重发。到点调用 NotificationHelper.show（无权限也返回 false，但仍用 Snackbar 提示并在 DB 标 DELIVERED，保证首页/应用内可见）。
  - 旧回调失效：`ReminderReceiver` 收到广播先重读 `reminders` 状态；非 live/DELIVERED/CANCELLED 直接丢弃；再查任务是否 terminal、是否已过 3 小时、followup 是否 active、计划是否 READY；最终才 post 并置 DELIVERED。完成/改期/取消/撤销均在事务里把旧意图 CANCELLED，并取消当前跟踪的闹钟。
  - `BootReceiver`：BOOT_COMPLETED / TIMEZONE_CHANGED / TIME_SET 重新读取 live 提醒，按当前系统时间调度未来项；过期不补发。WorkManager 未接。
- 通知渠道：`daily_reminders`（IMPORTANCE_HIGH）；点击打开 MainActivity；私有材料通知 visibility private。
- **演示提醒与真实提醒的区别**已写入首页状态卡/设置/演示控制台，避免误解。

## 8. 截图 → OCR → AI → 人核对

1. 用户选「示例截图」或相册：图片先复制到 `filesDir/drafts/<draftId>.(png|jpg|webp|heic)`；创建 `SourceDraft(sourceKind=SCREENSHOT, attachmentPath=...)`。示例图在 assets 中，是合成聊天截图。
2. `MlKitOcrEngine` 用 bundled 中文 recognizer 取出 `textBlocks → lines`，保留 bounding box；写入 `DraftLine`。随后 `autoSelectOcrLines` 只默认勾选含动作线索的 4 行并取消界面文字；用户可逐行切换/改字/改草稿标题来源日期。
3. `runExtraction`：仅拼接 `draft.selectedLines` 为 `text`；`capturedAt = draft.receivedAt`；`sourceSentAt` 可空；`timezone = draft.timezone`；`requestId=UUID`；`schemaVersion=1` 显式发出。调用失败不会替换已有候选；成功才用 `mapExtractionResponse` 映射并 `replaceCandidatesForDraft`。
4. 映射：`deadlinePrecision` DATE 保留；`evidence` map → `Evidence` + lineIndex；`owner` 非我 → 默认 `LATER`，我/空 → 默认 `MINE`；材料默认 `ready=false`（必须人确认为已备齐）；`walk/handling` 不由 AI 猜，默认空；`needsConfirmation` 映射；窗口若缺失但 evidence 含时间范围，可选地从原文解析。
5. 缺 `sourceSentAt` 时：候选 deadline/window 为空、deadlineText 保留；UI 顶部弹“这条消息是哪天发的？”（选日期 → `setDraftSourceSentAt` 用保守 `RelativeDates` 消解“明天”“周五前”“下周一”等；或选“日期待定” → 可先存待办）。不会拿 capturedAt 当消息日期。
6. 核对页每次重组用当前候选、当前占用与 `now` 实时 `planTask`；底部摘要随字段/手数/材料勾选即时重算。
7. 确认/采用事务见第 5 节；已确认的候选不可再编辑；所有未确认的 LATER 仍留在草稿并显示“还有先放着的”。
8. 已删除的草稿：回包写前 `getDraft` 为空直接 return；不会复活草稿。

## 9. UI / 设计系统

- 主题：`DailyTheme`（浅/深两套 `ColorScheme`）、“纸与松针”色板（暖纸底/墨绿主色/陶土用于冲突/赭石用于提醒）；标题与大数字用 Serif，正文用 Sans；圆角 24–28dp 卡片、1dp 暖灰描边；没有依赖网络字体或外部图片。
- 字体缩放全部使用 `sp` + wrap content；1.3× 系统字号实测可见（S28）。深色模式按 `isSystemInDarkTheme()` 切换（S27）。
- 底部四个 tab：今天 / 计划 / 节奏 / 收件箱；详情/核对/设置/手记是压栈页面，隐藏底栏。统一 tab 导航函数 `navigateToTab` 修复了“从文字入口进计划后底栏回不到今天”的栈问题。
- 无障碍：主要图标按钮有 contentDescription；主卡按钮文字明确；重点不只靠颜色（文字说明冲突/余量/状态）；演示模式/演示数据有文字标签。
- 动效谨慎：只做必要的进度/底部 sheet/少量状态变化；页面内容以静态排版与实时重算为主。

## 10. 已知技术债与下一步

- 单日模型：`isTodayPlannable` 是产品级限制，不是 bug；跨天需要把选中日期加入计划状态与快照，并扩展 `taskProposals`。
- 提醒与演示时钟耦合：`deliverDemoReminders` 以分钟跨度为输入；如果用户向后切时钟再前进，状态已 DELIVERED，不会重复；重置演示会重建。真实模式不经过该路径。
- `ReplanProposal` 没有逐项 unresolved 原因结构，理由目前在 notes/reasons；`ScheduleChange` 缺 `newBlockId`（replan 只产生 move，create 用 change.id 兜底）。
- `rhythm` 只影响采用可选事项的上限，不参与 `planTask` 的缓冲/偏好；需要再设计“哪些可动、缓冲放前后”的明确规则后再接调度器，避免悄悄移动锁定/硬截止。
- Hilt/多 feature 模块可后续拆；目前手动 DI 与单 app 模块更利于比赛复现。
- 严格真机矩阵、迁移/仪器测试、重启/时区与真实 LLM 联调是下一批最高优先级。
