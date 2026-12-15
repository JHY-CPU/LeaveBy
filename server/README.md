# AI 融入日常 · 云端抽取后端

Kotlin 2.2.21 + Ktor 3.1.3（Netty）+ JDK 21 的独立服务，实现：

- `GET /healthz`
- `POST /api/v1/session`（短期 HMAC 会话令牌）
- `POST /api/v1/ai/extract-task`（规则抽取 / OpenAI 兼容模型抽取）

默认离线规则抽取，无需任何密钥；配置 `LLM_*` 后可切换真实模型。接口契约见
[`docs/openapi.yaml`](../docs/openapi.yaml)，运行、环境变量、真实模型接入、安全边界与测试状态见
[`docs/backend.md`](../docs/backend.md)。

## 快速开始

在仓库根目录（JDK 21）：

```powershell
$env:PORT = '8080'
.\gradlew.bat :server:run --console=plain
```

另开终端：

```powershell
Invoke-RestMethod http://127.0.0.1:8080/healthz
pwsh -NoProfile -File .\server\scripts\smoke.ps1
```

完整环境变量模板见 [`.env.example`](.env.example)（服务不自动读取 `.env`，请通过 shell、IDE、
进程管理器或 Docker `--env-file` 注入）。默认 `HOST=0.0.0.0`、`PORT=8080`、`REQUIRE_AUTH=false`、
`EXTRACTION_PROVIDER=auto`（无 key 时自动用离线规则抽取）。

也可以构建分发版或 Docker：

```powershell
.\gradlew.bat :server:installDist --console=plain
.\server\build\install\server\bin\server.bat

docker build -f server/Dockerfile -t ai-daily-server .
docker run --rm -p 8080:8080 --env-file server/.env -t ai-daily-server
```

## 测试

```powershell
.\gradlew.bat :server:test --console=plain
```

JUnit 4 + `ktor-server-test-host`，共 72 个测试；模型 provider 用 Ktor `MockEngine` 与假 provider，
不发起任何真实网络请求。当前已验证：`BUILD SUCCESSFUL`，72/72 通过（详见 `docs/backend.md` 的“测试状态”）。

> Windows 中文路径提示：本机 JDK 启动器读取 Gradle test worker 的 `@argfile` 时使用本地编码，而 Gradle
> 以 UTF-8 写入，直接在含中文的路径运行测试可能让所有测试类 `ClassNotFoundException`。
> `server/build.gradle.kts` 已加入 **仅测试用** 的 ASCII classpath 镜像（把编译输出复制到
> `%TEMP%\aidaily-server-test-classpath-*`；Windows 且工作区路径含非 ASCII 字符时自动启用，纯 ASCII 路径自动跳过，
> 不影响主代码、打包或运行）。因此在本仓库中文路径下可直接运行
> `.\gradlew.bat :server:test --console=plain`；已验证 72/72 通过。详见 `docs/backend.md` §2.1。

## 目录

```
server/src/main/kotlin/com/aidaily/server/
  Application.kt              main + Application.module(...)（可注入 provider/clock 等）
  config/ServerConfig.kt      环境变量解析与默认值
  auth/SessionTokens.kt       HMAC 令牌签发/校验
  http/                       路由、统一错误、请求校验、正文限长
  extract/                    规则抽取、OpenAI provider、输出校验、幂等/限流编排
  idempotency/ ratelimit/     进程内幂等缓存与固定窗口限流
  model/ApiModels.kt          请求/响应/错误 JSON 模型
server/src/test/kotlin/       72 个 JUnit 4 测试
server/scripts/smoke.ps1      本地 HTTP 冒烟（24 项检查，支持 REQUIRE_AUTH 两种模式）
server/Dockerfile             多阶段构建（builder 只构建 :server，无需 Android SDK）
docs/openapi.yaml             OpenAPI 3.1 契约（已用 JSON Schema 2020-12 校验全部示例）
docs/backend.md               运行、接入、安全与测试状态说明
```

## 已知限制（摘要）

- 幂等缓存、限流计数都只在单进程内存；重启清空，多副本需自行引入共享存储。
- 规则抽取是确定性启发式（覆盖中文校园/办公通知常见表达），不是通用 NLU；不支持的表达宁可漏提，不猜测。
- `action` 当前固定为 `create`；`update`/`cancel` 只预留契约，不在本接口实现。
- 无持久化、无文件/图片上传、无账户体系；只接受用户主动选择的文字。
- 真实模型链路已用 `MockEngine` 做端到端单元测试，但未用真实 API key 联网调用（无付费调用）。
- Docker 镜像的 Dockerfile 已提供；本机 Docker daemon 未运行，未执行 `docker build`，但已在隔离的纯 ASCII
  目录模拟了 builder 阶段（只构建 `:server` 的 `installDist`，不依赖 Android SDK）。

完整说明见 [`docs/backend.md`](../docs/backend.md)。
