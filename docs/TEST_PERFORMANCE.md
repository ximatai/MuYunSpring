# 测试反馈与性能

## 选择范围

| 场景 | 命令 | 覆盖 |
| --- | --- | --- |
| 后端单个方法 | `./gradlew :muyun-boot:integrationTest --tests '*DirectoryImportIT.organizationImport*'` | 真实 HTTP、事务和 PostgreSQL |
| 后端单测 | `./gradlew quick` | 全部单测和模块边界 |
| 后端指定模块 | `./gradlew module -Pmodule=muyun-iam` | 该模块单测、集成测试和全局模块边界 |
| 后端变更检查 | `./gradlew affected -Pbase=HEAD` | 含暂存、未暂存和未跟踪文件。只有 test 源集变化时检查所在模块，其他源码变化沿项目依赖传播至消费者。空差异、未知路径或无效基线扩大至全量 |
| 后端全部集成 | `./gradlew integration` | 所有模块的 `*IT` |
| 后端验收 | `./gradlew verifyAll` | 全部单测、集成和边界检查 |
| 前端变更提示 | `npm run test:affected` | 在 muyun-web 运行 Vitest 原生 changed 选择。动态加载、跨项目资源和配置变更需主动扩大范围 |
| 前端定向 | `npm run test:local -- <路径>`、`npm run test:browser -- <路径>` | 前者为 Node 单测和 jsdom 组件，后者为真实 Chromium |
| 前端验收 | `npm run check`、`npm run verify:consumer` | 完整应用检查和真实消费包安装验证 |

Gradle 入口共用原有 Test 任务和增量记录。跨提交比较请指定实际起点，例如 `-Pbase=origin/main`。
同一工作区不可同时运行多个会写同一任务产物的 Gradle 命令。CI 和发布保留全量验收。
单测优先验证纯逻辑，持久化契约用小型 Spring 测试应用，只有验证宿主装配、真实接口或多能力协同时启动完整应用。

## 隔离和并发

- 默认在 Gradle 测试 JVM 首次用库时启动 PostgreSQL 16 容器，退出时关闭。已接入的测试类通过 `@Container static final TestDatabase postgres = new TestDatabase();` 使用独立的随机数据库。引入 `testFixtures(project(":muyun-platform"))` 和 Testcontainers PostgreSQL 测试依赖。平台内部可继承 `PlatformPostgresIntegrationTest`。保留 `@Testcontainers` 和现有 Docker 可用性约束。
- 每次从 `template0` 建空库，真实建表、迁移、引导和初始数据均执行。类结束关闭 Spring 上下文及连接池，再移除数据库。模板无业务状态，随进程销毁，避免把旧版本 schema、租户或权限留给下一次运行。不要复制活跃连接池所在的数据库。
- Docker Desktop 转发开销大时，安装了 PostgreSQL 的非 root 用户可选择 `MUYUN_TEST_PG_BIN="$(pg_config --bindir)" ./gradlew verifyAll`。目录需包含可信的 `initdb` 和 `pg_ctl`。每个 JVM 在临时目录初始化全新集群，只监听 IPv4 回环随机端口，使用随机密码和 SCRAM。不读取现有连接串。临时集群禁用 fsync，不能用于持久性测试。仍需 Docker 供测试条件判断和独立的动态建表测试使用。记录本地 PostgreSQL 版本，兼容性以默认容器验收为准。正常退出时关闭并清理。强制杀死 JVM 可能遗留临时集群，按本次进程的临时目录核对后处理。
- 类内串行复用 Spring 上下文，类间隔离进程级 Ability、数据库和业务缓存。不要把可变授权上下文或运行中的后台作业带到其他类。Boot 的 `TenantFixtures.active` 只准备真实租户行和 IAM 应用。依赖菜单、预置角色、翻译或初始化钩子时用 `provision` 或业务服务。真实授权和登录仍走对应业务路径。
- 默认每 3 个可用逻辑核分配 1 个集成测试进程，至少 1 个，Boot 上限 4，Platform 上限 2。可指定 `-PitForks=1` 串行排查，`--max-workers` 控制 Gradle 总并发。Vitest 保留文件隔离和分组顺序，至少 12 个可用逻辑核且内存至少 24 GiB 时 Node/jsdom 上限 8、浏览器上限 4，否则分别为 4 和 2，并按可用核数和每 2 GiB 内存一个 worker 继续下调，可用 `MUYUN_TEST_WORKERS`、`MUYUN_BROWSER_WORKERS` 覆盖。共享机器优先下调并发。

## 可重复的测量

使用同一数据规模、机器资源和工具版本，分开跑前后端。区分首次编译、强制执行和未变化复用。记录墙钟时间、通过/失败/跳过数量和真实执行任务数。不要把并发方法时间相加当作墙钟时间。全量重测可用 `./gradlew verifyAll --rerun-tasks --no-build-cache --configuration-cache`，重复普通命令测增量。前端 `npm ci` 后测冷运行，保留 node_modules 再测暖运行。类型检查的增量信息在 node_modules/.cache，Vitest 每次仍执行所选用例。

```bash
mkdir -p build
python3 scripts/performance/report.py --save build/baseline.json
# 下次同范围执行完成后
python3 scripts/performance/report.py --compare build/baseline.json --save build/current.json
# 只传本轮生成的报告，RUN_DIR 取控制台输出中的 run-* 目录名，支持多份
python3 scripts/performance/report.py "muyun-web/test-results/verification/$RUN_DIR/vitest.json"
```

默认读取当前各模块的 JUnit XML，定向测试后应显式传入本轮 XML，避免混入历史结果。前端 JSON 仅记录文件执行窗口，导入、环境、构建及完整耗时看原生控制台。CI 每次成功验证上传精简耗时报告，按相同运行环境对比。默认提示同时增加至少 2 秒且超过 30% 的条目。先检查覆盖和机器负载，再用同范围测量确认。稳定专用环境可用 `--fail` 将回退或结果清单变化作为失败。失败不自动重试。

报告按 JUnit 类和 Vitest 的 `tests/` 相对文件路径分组，保存排序后的用例名与状态列表的 SHA-256 摘要。重名次数计入比较，执行顺序和耗时不影响摘要。发现变化时列出前五个相关组，逐项排查需保留原始 XML 或 JSON。缺少摘要的旧基线仍可比较耗时，但无法核对用例，`--fail` 会失败。可用原始报告重新执行 `--save` 生成基线。

Boot XML 中的 `[phase]` 标记仅统计已标记的数据库启动、数据准备、作业执行、断言和同步等待。阶段为包含时间，作业内也有 SQL。Spring 启动行不包含全部引导任务。需要区分数据库往返时，在专用测试 JVM 运行期间使用 JDK 21：

```bash
jps -l
jfr configure --input profile.jfc jdk.SocketRead#threshold=0ms jdk.SocketRead#stackTrace=true --output build/sql.jfc
jcmd "$TEST_PID" JFR.start settings="$PWD/build/sql.jfc" duration=45s filename="$PWD/build/sample.jfr"
# 录制结束后
java scripts/performance/JdbcProfile.java build/sample.jfr
```

只选择本次 Gradle Test Executor 的 PID。报告将 JDBC 套接字读取归到调用栈，跨线程累计，帧之间重叠。一次 SQL 可以多次读取，结果不代表 SQL 条数或服务端执行时间。采样会增加开销，正式计时关闭采样。原始录制和测试日志仅在本地保留。

## 组织导入的后续评估

后续提速可独立从 `DirectoryImportIT.organizationImportWritesOnlyReviewedNodesAndReusesTheirMappings` 开始。它覆盖组织选择、映射复用、同步预览、确认和外部身份写入。先区分准备数据、执行作业、数据库往返和等待时间，再决定优化测试装配还是业务路径。单个测试的总时长不能直接归因于其中一步。

对照时保持数据库环境和数据规模一致。保留真实 HTTP、越权拒绝、过期预览冲突和二次导入复用的校验。首次预览预计创建 44 个账号，首次确认后有 44 条外部身份。追加导入中断后，按原范围同步时不能错误收回已写入的任职授权。重试追加导入后，原任职仍应保留。

先比较单场景，再比较 `verifyAll` 强制执行的总耗时与用例清单。定向提速和增量复用分别报告。
