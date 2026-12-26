# 发布流程

MuYunSpring 将平台基础能力、Web 交付和 Spring Boot 自动装配发布为 Maven artifact。业务应用通过
`muyun-spring-bom` 统一版本，并依赖 `muyun-spring-boot-starter` 启动平台；`muyun-demo*` 与
`muyun-boot` 不属于公共运行时发布面。

公共发布范围以 `build.gradle.kts` 的 `publicArtifactProjectNames` 为准，模块职责见[命名与边界](architecture/NAMING_AND_BOUNDARIES.md)。

发布模块中的 Java `public` 类型不全是业务扩展点。推荐接入入口、协议类型、内部协作者及源码/Javadoc 的保留规则见 [Java 接入 API 与 Javadoc 边界](architecture/JAVA_API_BOUNDARY.md)。
BOM 不包含 Java 类，但承担版本约束；Starter 承担运行时依赖与自动装配。是否公开发布应依据消费契约，不按源码数量裁剪。

正式发布保持统一版本与完整依赖闭包。日常联调优先使用本地消费者仓库，积累稳定改动后再发布正式版本，
避免仅为文档或中间状态发版；紧急修复可独立发布。不为配额合并领域模块、删除必需构件或引入模块独立版本。

## 发布用量与统一 bundle

Maven Central 按组织统计发布次数、文件数和体积。根发布任务将所有公开模块的本次版本目录汇集到
`build/maven-central/repository`，通过一次部署上传；模块坐标、依赖、源码、Javadoc、Gradle 元数据、签名和校验和保持不变。
仓库级 `maven-metadata.xml` 及其校验文件、历史版本不进入 bundle。
合并部署主要减少发布次数，不能消除文件数和体积配额；具体阈值及组织余量仍以 Sonatype Usage Center 为准。

无凭据的本地盘点：

```bash
./gradlew reportMavenPublication
```

该任务复用本地 Maven 发布，检查当前版本各模块的产物与校验和，输出模块级文件数、字节数以及
`build/maven-publication-report.json`。顶层与各模块的 `categories` 固定包含 `mainJar`、`sources`、`javadoc`、
`pom`、`gradleMetadata`、`signatures` 和 `checksums`，每类记录 `fileCount` 与 `bytes`，空类保留零值。
签名与校验和独立计数，不重复计入对应构件类别。`bytes` 是待上传文件的实际字节合计（含签名与校验和），
不是 JAR 解压后的大小，也不是 bundle ZIP 的大小。顶层 `files` 保留文件路径数组，模块 `files` 保留文件数量。
无签名盘点不代表正式发布用量，
正式报告由签名后的 bundle 生成，写入 `build/maven-central/report.json`，并由 Release CI 留存。
报告不硬编码组织配额，不代替在线 Usage Center，也不阻断必要的紧急发布。

打正式标签前，从候选提交的 GitHub CI 下载 `maven-publication-size-attempt-<n>`，或运行上面的本地命令，
查看候选版本的文件数与体积。用最近一次正式发布报告确认签名及其校验文件的差额，再到 Sonatype Usage Center
查看组织实际剩余额度。安排常规发布时，应为一次完整的紧急修复保留体积余量，并把同组织其他命名空间的计划发布纳入预算。
日常业务联调使用本地消费者构件，将相近的小修复合入同一次正式发布。

## 本地消费者验证

在框架仓库执行：

```bash
./gradlew verifyAll verifyPublishedConsumer
```

全部公共 artifact 会写入根目录 `build/consumer-repo`。`verifyPublishedConsumer` 随后构建并启动
`samples/published-consumer`；该工程只以 Maven 坐标解析 BOM 与 Starter，并使用独立 PostgreSQL。
这验证 POM 的传递依赖和 Spring Boot 自动装配，而不依赖 Gradle project dependency。该仓库只服务本地消费，
不会加载或要求 Maven Central 的 PGP 签名材料；`publishToMavenLocal` 采用相同边界。

首次正式发布或发布链路发生调整后，可人工运行 `verifyMavenCentralConsumer`。它会等待 BOM 出现在 Maven
Central，再以远端仓库运行同一个消费者，用于确认公开仓库解析与运行。该检查不进入 Release workflow，避免
Maven Central 索引延迟放大为发布流水线风险。

发布完成后 `main` 通常已进入下一个 `-SNAPSHOT` 版本，人工验证时应显式传入刚发布的版本：

```bash
MUYUN_RELEASE_VERSION=<released-version> ./gradlew verifyMavenCentralConsumer
```

## 正式发布

`gradle.properties`、`muyun-web/package.json` 和 `muyun-web/package-lock.json` 共同表示下一开发版本，必须完全一致并
保持 `X.Y.Z-SNAPSHOT`。其中 `Y` 是上海时区当前年份的后两位，`Z` 是该年的发布流水号并从 1 开始。发布使用与其去掉
`-SNAPSHOT` 后一致的 `v<version>` tag 触发 `.github/workflows/release.yml`；workflow 从 tag 推导正式构件版本，
依次完成发布校验、Maven Central 发布和 npm 发布。npm 发布 job 使用消费者验证通过的同一份 tarball。

需要配置以下 GitHub Actions secrets：

- `SONATYPE_TOKEN`、`SONATYPE_PASSWORD`
- `SIGNING_KEY_ID`
- `SIGNING_SECRET_KEY` 或 `SIGNING_SECRET_KEY_BASE64`
- `SIGNING_PASSWORD`

npm 使用 [Trusted Publishing](https://docs.npmjs.com/trusted-publishers/)。在 `@ximatai/muyun-web-app` 的 npm 包设置
中添加 GitHub Actions 发布者，填写组织 `ximatai`、仓库 `MuYunSpring` 和工作流文件名 `release.yml`，
环境名称留空，允许 `npm publish`。在首次使用 OIDC 发布前配置，确保两天内完成首次成功发布。
发布 job 在 GitHub 托管 runner 上用 Node.js 24 附带的 npm 获取短期 OIDC 凭据。
首发成功后可移除仓库中旧的 `NPM_TOKEN` secret。

本地预检：

```bash
node scripts/version.mjs check
node scripts/version.mjs verify-release v<version>
./gradlew verifyReleaseTagVersion verifyReleaseCredentials -Prelease.tag=v<version>
```

每次正式发布按以下顺序进行：

1. 在 `main` 更新 [变更记录](CHANGELOG.md)，并确认 `node scripts/version.mjs check` 通过。
2. 推送匹配开发版本的 tag，例如三处版本均为 `0.26.2-SNAPSHOT` 时执行
   `git tag v0.26.2 && git push origin v0.26.2`。
3. Maven Central 与 npm 都发布成功后，Release workflow 自动将三处版本推进到 `0.26.3-SNAPSHOT`，提交并非强制地
   推送到 `main`。如果发布时已经跨年，则推进到新年份的 `0.<新年份>.1-SNAPSHOT`。

tag 必须与当前 `muyunVersion` 去掉 `-SNAPSHOT` 后完全一致。Release workflow 按以下顺序执行：

1. 后端和 npm 并行验证。后端 job 校验版本、tag 和发布说明，并始终以正式版本坐标运行本地 Maven 消费者验证。
   同一提交的 `main` push CI 整体通过，且该次尝试的后端 `verifyAll` 步骤成功时，可复用全量测试结果。
   CI 尚未完成、后端步骤被跳过或 GitHub API 无法确认时，tag job 自行执行 `verifyAll`。
   npm job 校验版本和 tag，执行 npm 消费者验证及 npm publish dry-run，留存通过验证的 tarball。
2. 两个验证 job 通过后，Maven job 校验发布凭据，通过 `./gradlew publishReleaseToSonatype -Pmuyun.mavenCentralRelease=true`
   上传单个 bundle，并等待部署状态到达 `PUBLISHED`。
3. npm job 下载已验证的 tarball，通过 OIDC 发布同一 tag 对应的 npm 包。
4. 两个 registry 都成功后，在独立的最小写权限 job 中推进下一开发版本并推送 `main`。
5. 双仓库发布成功后，独立的 `Publish GitHub Release` job 从该 tag 的变更记录创建或同步 GitHub Release，
   与开发版本推进互不阻塞。该 job 仅使用 `contents: write`，不接触 Maven/npm 发布凭据。

Git tag 不会自动成为 GitHub Release。Release 标题为 `MuYunSpring X.Y.Z`，正文只取
`docs/CHANGELOG.md` 的对应正式版本；缺失或空说明直接失败，不回退到提交流水。已有页面就地同步，
保留原有附件；Latest 沿用 GitHub CLI 基于日期与版本的默认判定，不强制将旧版本标为最新。
若 registry 已成功而 GitHub 页面同步失败，仅重试该 job，不重新上传 Maven/npm 构件。
补建既有版本页面时，同样从其 tag 读取变更记录；补旧版可显式使用 `gh release create --latest=false`。

Maven Central 与 npm 都发布成功才代表构件发布完成；GitHub Release 同步同一 tag 的版本说明，不替代 registry 发布状态。
Maven Central 的索引可见性检查保留为发布后的轻量人工验证，
不阻塞 Release workflow。

插件只负责单次打包上传；平台脚本统一承接上传后的校验、发布和最终状态等待，合计最多 15 分钟。
`publishToSonatype` 保留为标准平台发布任务的兼容入口，不再执行插件自身的轮询。
部署状态 `PUBLISHING` 只表示正在分发，到达 `PUBLISHED` 才视为 Maven 发布完成。状态请求及响应体读取的临时故障
只重试已有 deployment；身份不符、权限错误、非法响应和失败终态直接中止。若超时或 npm 阶段失败，
应先查 Portal 和 registry，不得直接重跑整条发布。Release CI 会留存 deployment ID；可用同一凭据只读等待原部署：

```bash
node scripts/wait-maven-central.mjs <deployment-id-file>
```

该命令读取 `SONATYPE_TOKEN` 与 `SONATYPE_PASSWORD`，默认只读。若原部署停在 `VALIDATED`，会提示恢复操作，
此时可在 Portal 发布原部署，或显式启用发布模式：

```bash
node scripts/wait-maven-central.mjs <deployment-id-file> --publish
```

正式 Gradle 发布任务使用此模式：确认 `VALIDATED` 后，只对同一 deployment 提交一次发布。
发布回执丢失或暂时失败时，继续查询原部署状态，不盲目重试发布请求；若仍无法确认，超时后由人工核实并恢复。
恢复命令不上传、不创建或删除 deployment；已处于 `PUBLISHING` 或 `PUBLISHED` 时不会再次提交发布。

Maven 发布任务失败且 npm 尚未执行时，可在 `Release platform artifacts` 工作流选择 `Run workflow`，
提供原失败发布的 run ID。恢复入口核对同仓库的原 tag、提交、验证结果及该次尝试保留的构件，
只读取原 Maven deployment，等待 `PUBLISHED` 后继续发布原先验证的 npm tarball；不重新打包或上传 Maven。
若 npm 同版本已存在，仅在内容哈希与原 tarball 一致时接受该回执，否则中止。
后续沿用同一 tag 同步 GitHub Release 并推进开发版本。构件已过期、原验证未通过或 npm 曾执行失败时，
该入口拒绝自动恢复，需先核实原发布状态；持续处于 `PUBLISHING` 的部署只会继续等待或超时，不触发新上传。

`muyun.mavenCentralRelease` 是正式发布意图，只允许在 Maven Central staging 和上传步骤启用。签名 staging 会强制
校验 release tag 和完整 PGP 签名材料，并将构件写入各公共模块的 `build/repo`；远程上传还会额外校验 Sonatype
凭据。需要离线验证签名产物并生成预览 ZIP、不执行上传时，使用：

```bash
./gradlew bundleMavenCentralRelease \
  -Pmuyun.mavenCentralRelease=true \
  -Prelease.tag=v<version>
```

该任务检查附件完整性、校验和与未知文件，生成 `build/maven-central/MuYunSpring-<version>.zip`。
正式上传由既有插件直接从同一已验证目录打包，不依赖预览 ZIP。
`stageMavenCentralRelease` 只生成签名 staging，`publishReleaseToLocalRepository` 保留为其兼容别名。`build/repo` 属于正式发布 staging，
不是普通开发消费仓库；本地依赖供应应使用 Maven Local 或 `build/consumer-repo`。Release workflow 只在凭据预检和
对应 registry 的最终发布步骤注入秘密，常规测试与消费者验证不得接触发布私钥或 token。

日常开发中的前端版本同样保留 `-SNAPSHOT`，本地 npm 消费者包因此也是快照版本。Release workflow 将 tag 对应的
`MUYUN_RELEASE_VERSION` 注入 staging 构建，只有待发布 npm 包去掉 `-SNAPSHOT`；`pack:consumer` 会同时校验三处开发
版本和正式版本映射。这样开发态与生产态都能在前后端之间精确对齐。

## 年份与开发版本维护

版本只通过 `scripts/version.mjs` 修改，避免 Gradle、npm manifest 和 lockfile 分别维护：

```bash
node scripts/version.mjs check
node scripts/version.mjs advance 0.26.14
node scripts/version.mjs ensure-current-year
```

同一年内，发布 `0.26.14` 后得到 `0.26.15-SNAPSHOT`；进入 2027 年后则得到 `0.27.1-SNAPSHOT`。按上海时区每日运行的
`version-rollover.yml` 会幂等检查跨年状态；旧年份版本不能触发正式发布。workflow 使用 `GITHUB_TOKEN` 推送的版本提交
不会递归触发普通 CI，因此推进 job 在写入前后运行版本校验，并且只允许三份版本文件发生变化。若仓库以后启用禁止
Actions 直接推送的分支保护，应将该 job 改为 GitHub App 或自动 PR，而不要放宽发布校验。

## 单通道发布补偿

若 Maven Central 已发布而 npm 失败，先查 npm registry。确认同版本 npm 包尚未发布并解决故障后，在原 Actions
运行中仅重试 `Publish to npm` job。它使用原运行留存的已验证 tarball。Maven Central 同版本构件不可重复上传。

对于 npm 和 Maven 尚在同一 job 的旧 tag，或已验证 tarball 过期的运行，必须使用原 tag 对应的干净源码重新生成并校验 tarball。
如需新建分支、worktree 或独立 checkout 工作区，先按根 [Agent Guide](../AGENTS.md#git-workspace) 取得用户同意；不得直接覆盖主工作区中的改动。
随后用已启用 2FA 且有发布权限的 npm 账号交互式补发：

```bash
release_version=0.26.31 # 替换为待补发的正式版本
npm ci --prefix muyun-web
MUYUN_RELEASE_VERSION="$release_version" npm run verify:consumer --prefix muyun-web
cd build/consumer-npm
npm publish "./ximatai-muyun-web-app-${release_version}.tgz" --dry-run --access public --registry=https://registry.npmjs.org/
npm publish "./ximatai-muyun-web-app-${release_version}.tgz" --access public --registry=https://registry.npmjs.org/
```

补偿只允许发布 registry 中尚不存在的同版本包，并应在发布后回读该版本与 `latest` tag。该路径是异常恢复，不替代
GitHub Actions 的常规发布；恢复完成后应修正对应的 CI 或凭据配置，避免下一次 tag 重复进入补偿流程。补偿使两个
registry 都完整后，从原 tag 补建 GitHub Release，并手动运行 `Development Version Rollover` workflow，填写
`released_version=X.Y.Z`，以同一套 CAS 校验推进开发版本。

## 0.26.48 权限升级

保留旧授权数据的部署须在切换应用前完成[存量权限盘点与校准](platform/topics/identity-permission/PERMISSION_CALIBRATION.md)。使用 0.26.47 库副本检查旧枚举、角色组、分配来源和账号管理范围。新版本不会自动推断旧的组合授权。发布平台构件和转换项目数据分开验收。

## pre-FieldSpec schema 升级

`FieldCatalogLegacySchemaBridge` 已移除，不再由 `local` profile 自动修改数据库。升级保留该阶段数据库的环境，应先停止应用并备份，再执行：

```bash
psql "$DATABASE_URL" -v ON_ERROR_STOP=1 \
  -f scripts/migrations/field-catalog-pre-fieldspec-postgresql.sql
```

脚本只支持 PostgreSQL 的 `public` schema，包含旧字段目录表/列重命名、必填字段回填和旧
`platform_metadata_field.field_type_alias` 的数据合并。执行成功后再部署当前版本；不要在应用运行期间执行。

## npm 宿主部署配置

消费者包保留 `VITE_MUYUN_API_BASE_URL`、`VITE_MUYUN_AUTH_TOKEN` 和 `VITE_MUYUN_CREDENTIALS` 的环境变量引用，由业务宿主构建时解析。平台打包时不能把这些值提前固化为默认值、空值或打包机器的配置；平台内置角色、组织等页面与业务页面必须使用宿主指定的 API 地址。鉴权令牌仍优先使用平台当前登录会话，环境令牌仅沿用既有开发配置语义，不应在生产前端构建中填入长期凭据。

`verify:consumer` 安装当前 tarball，用独立消费者的 Vite 再次构建公开 API，并通过 Vitest 执行产物，验证宿主地址、认证恢复、当前会话、匿名请求、credentials、语言、流式请求及提交结果分发。宿主请求装配契约见[前端本地消费者验证](frontend/LOCAL_CONSUMER.md)。
