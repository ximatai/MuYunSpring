# 身份与权限 Web API

本文按当前 Controller 中已存在的 URL 梳理身份与权限相关 Web 入口，只列功能点，不写完整 OpenAPI。

受保护的静态管理入口通过 Web mixin 或动作端点进入当前用户、租户、动作权限和数据权限上下文。登录、登出和当前用户菜单入口按各自 Controller 语义处理。

## 登录与当前身份

| 方法   | URL                                           | 功能                                                                                                                                                                                                        |
| ------ | --------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `POST` | `/iam.auth/login`                             | 用户登录。请求包含 `tenantId`、`username`、`password`；返回 Bearer token、当前登录 `sessionId`、签发时间和当前用户信息。                                                                                    |
| `GET`  | `/iam.auth/login-context?tenantId={tenantId}` | 匿名读取 URL 锁定租户的公开登录上下文。该端点以平台 `ANONYMOUS_ALLOWED` 动作登记并经统一策略链路执行；返回锁定租户标识、工作台品牌投影，以及该租户提供的外部登录方式 `externalLoginMethods`（未启用外部身份联邦时为空），供标准登录页展示 Logo、主标题和副标题；目标租户必须处于启用状态。 |
| `POST` | `/iam.auth/logout`                            | 当前 Bearer token 登出。token 从 `Authorization: Bearer ...` 读取。                                                                                                                                         |
| `GET`  | `/iam.auth/context`                           | 返回当前请求解析出的用户上下文，用于前端会话恢复和启动态确认。                                                                                                                                              |
| `GET`  | `/iam.auth/tenant-branding`                   | 返回当前租户的工作台品牌投影（`lightLogo`、可选的 `darkLogo`）；Logo 以受限 Base64 图片 data URL 保存。                                                                                                     |
| `GET` | `/iam.auth/workbench-theme` | 返回认证租户的工作台主题配置 `defaultSkinId`、`allowedSkinIds` 及按稳定 ID 索引的 `overrides`。未配置时响应无内容。 |

平台管理员在租户详情通过 `GET /iam.tenant/{id}/workbench-theme` 读取 `version` 和 `policy`，
通过同路径的 `POST` 提交这两个字段。`policy: null` 恢复产品设置。自定义时，允许列表至少有一项且包含默认主题；
覆盖项可提供 `primary` 与 `accent` 的 `#RRGGBB` 值，以及 `surfaceTone` 的 `neutral`、`warm` 或 `cool`。
省略 `surfaceTone` 时沿用该产品皮肤的表面配色。版本冲突返回 HTTP 409，抽屉保留草稿。
账户读取使用认证租户，登录页读取独立的品牌投影。

后续请求通过 `Authorization: Bearer <token>` 解析当前用户。服务端在 `iam_user_session` 中保存 token hash，不保存明文 token；session 使用滑动过期并受绝对过期时间约束；同一用户允许多端登录。解析成功后，Web Filter 会写入 `CurrentUserContext`；租户用户同步写入 `TenantContext`，系统用户进入系统态。登出和修改密码会撤销对应 session。

`/iam.auth/login` 和 `/iam.auth/logout` 以 `@AnonymousEndpoint` 声明匿名访问，`/iam.auth/login-context` 以匿名平台动作声明；`/iam.auth/context`、`/iam.auth/changeOwnPassword` 等其余入口要求登录。连续登录失败达到阈值后账号锁定；密码登录失败仍返回 HTTP 401 / `LOGIN_BAD_CREDENTIALS`，`changeOwnPassword` 的当前密码校验同样受锁定约束；未设置本地密码的账号不能使用密码登录。

密码登录的可选 `details.loginFailure` 只提供公开指引：`serverTime` 为服务端 ISO 时间；`lockedUntil` 为当前锁定截止时间，`lockTriggered` 标明本次是否触发锁定；未锁定且仅剩两次以内时，`remainingAttempts` 提供正整数次数。普通失败不包含该对象；字段缺省或为空不表示账号存在或凭据正确。不存在、停用、未设置本地密码的登录名也按目标租户有效策略累计失败并返回相同格式的指引，不创建用户记录。内部状态以租户与规范化登录名的摘要分区，在数据库中共享并串行更新；锁定内重试不延长截止时间，已锁定的登录名后续创建账号仍遵守原截止时间。非账号状态在最后失败或锁定到期后保留 24 小时，由平台后台作业分批清理。锁定期间不验证密码，不返回正确性、内部原因或账号 ID。客户端以 `lockedUntil - serverTime` 计算本地倒计时，到期恢复输入而不自动登录，下一次请求由服务端重新判定。

## 工具访问密钥

个人访问密钥按 `iam.personal_access_token.create` 动作权限开放创建，超级管理员默认放行。通过 `/iam.auth/access-tokens` 创建、查询，并通过 `/{id}/revoke` 撤销。密钥只绑定用户，调用原有接口；业务目标租户继续由请求显式指定。完整协议、生命周期与错误码见 [个人访问密钥](PERSONAL_ACCESS_TOKENS.md)。

## 外部身份登录与绑定

仅在 `muyun.iam.federation.enabled=true` 时装配，设计见 [外部身份联邦设计](EXTERNAL_IDENTITY_FEDERATION.md)。

| 方法   | URL                                                          | 功能                                                                                                                                         |
| ------ | ------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------- |
| `POST` | `/iam.auth/external/{providerId}/login`                      | 匿名。请求体 `tenantId`；为锁定租户建立登录事务，返回事务标识、`state`、授权地址、仅供本浏览器保存的 `browserProof` 和过期时间。授权地址的回调目标是工作台地址。 |
| `POST` | `/iam.auth/external/{providerId}/bind`                       | 要求登录且当前会话在 5 分钟内建立；为当前账号建立绑定事务，返回同上。                                                                        |
| `POST` | `/iam.auth/external/{providerId}/complete`                   | 匿名。身份源把浏览器送回工作台后，由发起浏览器提交 `state`、`browserProof` 与全部回传参数 `parameters`；核对通过后一次完成，返回 `status`、`failure`，登录成功时附 `login`（与密码登录结果相同），绑定成功时附 `binding`。 |
| `GET`  | `/iam.auth/external/identities`                              | 要求登录。返回当前账号的绑定和仍可绑定的身份源。                                                                                             |
| `POST` | `/iam.auth/external/identities/{identityId}/delete`          | 要求登录且会话在 5 分钟内建立；解除本人绑定，不允许解除无本地密码账号的最后一个登录方式。                                                    |
| `GET`  | `/iam.auth/external/mock/authorize`                          | 匿名，仅开发模式且开启模拟身份源时存在。模拟身份源的授权页，只接受回到配置的工作台地址的 `redirect_uri`。                                    |

管理模块：`/iam.identity_provider`（平台超级管理员维护身份源，标准 CRUD 与启停）、`/iam.tenant_identity_policy`（租户维护外部登录方式，开户策略当前只接受 `disabled`）、`/iam.external_identity`（绑定查询与标准删除；解绑同时撤销本租户账号会话，并阻止来源自动重绑）。

通讯录动作沿用当前租户、模块动作权限与数据范围。预览、正式同步与范围确认的成功响应正文直接返回字符串作业运行 ID。管理页使用 `Accept: text/plain` 获取该 ID，在平台作业运行中查看状态和结果。

| 方法 | URL | 功能 |
| --- | --- | --- |
| `POST` | `/iam.tenant_identity_policy/{id}/preview` | 后台预览；有待确认范围时生成范围变更影响报告，不写 IAM 业务数据。 |
| `POST` | `/iam.tenant_identity_policy/{id}/synchronize` | 按生效范围立即同步，待确认方案不替换生效范围。 |
| `POST` | `/iam.tenant_identity_policy/{id}/scopeImpact` | 查看待确认报告，返回 `scopeId/baseScopeId/runId/counts`；计数含部门、人员、将回收任岗及派生授权。 |
| `POST` | `/iam.tenant_identity_policy/{id}/confirmScope` | 请求 `{scopeId, runId}`，确认所审成功报告并原子切换范围及计划，立即入队正式同步。 |

### 租户首次初始化

以下请求使用 `/iam.tenant_identity_policy/initialization/{tenantId}`，仅平台管理员可操作。

| 方法 | 路径后缀 | 用途 |
| ---- | -------- | ---- |
| `GET` | `/providers` | 读取已启用且支持通讯录的身份源。 |
| `POST` | `/state` | 传入 `providerId`，读取该租户的授权部门根、待审范围与作业编号。 |
| `POST` | `/grant` | 传入 `providerId` 与已核实的 `departmentIds` 数组，显式保存该租户的授权根。 |
| `POST` | `/targets` | 按 `target`、分页和关键词查询当前租户的机构、岗位或普通任职角色。 |
| `POST` | `/stage` | 传入 `providerId`、`departmentId`、`organizationId`、`positionId`、`roleId`，创建待审范围并返回策略 ID。 |
| `POST` | `/cancel` | 以 `policyId`、`scopeId` 丢弃待审方案。若正式作业仍在执行，先在作业管理中取消。 |

待审方案复用策略的 `preview`、`scopeImpact` 和 `confirmScope`。平台管理员从租户详情调用时带上 `X-MuYun-Tenant-Id`，服务端按该租户读取策略。初始化报告的 `statistics` 含预计新增和复用数。`preview` 与 `confirmScope` 返回裸作业编号，客户端可发送 `Accept: text/plain` 并打开 `platform.job_run` 查看结果。

### 外部身份绑定批量回收

以下请求使用 `/iam.external_identity/reclaim` 和当前业务租户。需要显式业务租户的管理请求使用标准 `X-MuYun-Tenant-Id`。

| 方法 | 路径后缀 | 用途 |
| ---- | -------- | ---- |
| `GET` | `/candidates` | 返回当前租户的绑定来源和操作人最近批次。指定 `providerId` 后按 `page` 和 `size` 返回该来源的绑定及版本。 |
| `POST` | `/preview` | 提交 `providerId`、`reason` 和显式 `bindings: [{id, version}]` 创建审查记录。 |
| `GET` | `/{id}` | 原操作人读取审查记录、保护原因、确认作业和逐条结果。 |
| `POST` | `/{id}/confirm` | 确认一般回收项。在有效期内接受一次，原样重放复用作业。 |
| `POST` | `/{id}/confirmWithAbandonment` | 具有额外权限的操作人传入 `abandonBindingIds`，显式确认预览中允许例外的绑定。 |

预览与确认分别使用模块的 `reclaim` 与 `confirmReclaim`，同时校验记录删除权限。例外另需 `confirmReclaimWithAbandonment`。候选和结果操作对应 `reclaimCandidates` 与 `reclaimResult`。确认接口可用 `Accept: text/plain` 接收裸作业编号。

## 通用管理接口

下列模块复用通用 CRUD、启停、排序或树接口：

| 模块     | 根路径                   | 能力                           |
| -------- | ------------------------ | ------------------------------ |
| 租户     | `/iam.tenant`            | CRUD、启停、排序、系统态访问   |
| 组织机构 | `/iam.organization`      | CRUD、启停、树、树内排序       |
| 部门     | `/iam.department`        | CRUD、启停、树、树内排序       |
| 职员     | `/iam.employee`          | CRUD、启停、排序               |
| 岗位分类 | `/iam.position_category` | CRUD、启停、树、树内排序       |
| 岗位     | `/iam.position`          | CRUD、启停、排序，可挂岗位分类 |
| 用户     | `/iam.user`              | CRUD、启停、密码管理           |
| 角色     | `/iam.role`              | CRUD、启停、排序               |
| 密码安全策略 | `/iam.password_security_policy` | 平台默认与租户覆盖；复杂度/锁定继承或自定义 |
| 密码复杂度规则 | `/iam.password_policy_rule` | 平台/租户正则复杂度规则维护 |

当前身份权限专题没有 Controller 继承 `QueryViewWeb`。`QueryViewWeb` 的 `query`、`view` 映射用于其他专题的查询/详情 HTTP 协议，不在本专题 URL 清单内。

通用接口：

| 方法   | URL                           | 功能                                              |
| ------ | ----------------------------- | ------------------------------------------------- |
| `POST` | `/{moduleAlias}/query`        | 分页查询。支持的条件以对应 Web 层和服务能力为准。 |
| `GET`  | `/{moduleAlias}/view/{id}`    | 查看单条记录。                                    |
| `POST` | `/{moduleAlias}/insert`       | 新增记录。                                        |
| `POST` | `/{moduleAlias}/update/{id}`  | 更新记录。                                        |
| `POST` | `/{moduleAlias}/delete/{id}`  | 删除记录。                                        |
| `POST` | `/{moduleAlias}/enable/{id}`  | 启用记录。                                        |
| `POST` | `/{moduleAlias}/disable/{id}` | 停用记录。                                        |
| `POST` | `/{moduleAlias}/sort/{id}`    | 同级排序；树模块也使用该路径做树内移动。          |

通用记录动作 `delete`、`enable`、`disable` 统一提交 `{"version": n}`。版本不匹配时返回 `409 CONFLICT_VERSION`，调用方不得以旧快照重试。

树模块额外接口：

| 方法  | URL                        | 功能                                                  |
| ----- | -------------------------- | ----------------------------------------------------- |
| `GET` | `/{moduleAlias}/tree`      | 读取根节点树；`flat=true` 时返回扁平列表。            |
| `GET` | `/{moduleAlias}/tree/{id}` | 读取指定节点子树；支持 `flat` 和 `includeSelf` 参数。 |

## 租户

根路径：`/iam.tenant`

| 方法   | URL                        | 功能                                     |
| ------ | -------------------------- | ---------------------------------------- |
| `POST` | `/iam.tenant/query`        | 查询租户。                               |
| `GET`  | `/iam.tenant/view/{id}`    | 查看租户。                               |
| `POST` | `/iam.tenant/insert`       | 新增租户；租户 alias 当前等同于记录 ID。 |
| `POST` | `/iam.tenant/update/{id}`  | 更新租户。                               |
| `POST` | `/iam.tenant/delete/{id}`  | 删除租户。                               |
| `POST` | `/iam.tenant/enable/{id}`  | 启用租户。                               |
| `POST` | `/iam.tenant/disable/{id}` | 停用租户。                               |
| `POST` | `/iam.tenant/sort/{id}`    | 调整租户排序。                           |

### 租户已开通应用

根路径：`/iam.tenant/{tenantId}/applications`

| 方法   | URL                                             | 功能                                                                                                       |
| ------ | ----------------------------------------------- | ---------------------------------------------------------------------------------------------------------- |
| `POST` | `/iam.tenant/{tenantId}/applications/query`     | 查询租户已开通应用。                                                                                       |
| `POST` | `/iam.tenant/{tenantId}/applications/configure` | 以 `applicationAliases` 全量配置租户可用应用。应用必须全局启用且允许分配给租户；`iam` 为不可移除基线应用。 |

应用开通是模块动作的前置门禁。移除应用后，普通租户用户访问该应用模块会返回 `APPLICATION_NOT_OPENED`；角色授权、菜单和配置事实保留。

## 组织机构

根路径：`/iam.organization`

| 方法   | URL                              | 功能                       |
| ------ | -------------------------------- | -------------------------- |
| `POST` | `/iam.organization/query`        | 查询机构。                 |
| `GET`  | `/iam.organization/view/{id}`    | 查看机构。                 |
| `POST` | `/iam.organization/insert`       | 新增机构。                 |
| `POST` | `/iam.organization/update/{id}`  | 更新机构。                 |
| `POST` | `/iam.organization/delete/{id}`  | 删除机构。                 |
| `POST` | `/iam.organization/enable/{id}`  | 启用机构。                 |
| `POST` | `/iam.organization/disable/{id}` | 停用机构。                 |
| `GET`  | `/iam.organization/tree`         | 读取机构树。               |
| `GET`  | `/iam.organization/tree/{id}`    | 读取指定机构子树。         |
| `POST` | `/iam.organization/sort/{id}`    | 调整机构树位置或同级顺序。 |

## 部门

根路径：`/iam.department`

| 方法   | URL                            | 功能                               |
| ------ | ------------------------------ | ---------------------------------- |
| `POST` | `/iam.department/query`        | 查询部门。                         |
| `GET`  | `/iam.department/view/{id}`    | 查看部门。                         |
| `POST` | `/iam.department/insert`       | 新增部门；必须指定所属机构。       |
| `POST` | `/iam.department/update/{id}`  | 更新部门。                         |
| `POST` | `/iam.department/delete/{id}`  | 删除部门。                         |
| `POST` | `/iam.department/enable/{id}`  | 启用部门。                         |
| `POST` | `/iam.department/disable/{id}` | 停用部门。                         |
| `GET`  | `/iam.department/tree`         | 读取部门树；查询条件可按机构过滤。 |
| `GET`  | `/iam.department/tree/{id}`    | 读取指定部门子树。                 |
| `POST` | `/iam.department/sort/{id}`    | 调整部门树位置或同级顺序。         |

## 职员

根路径：`/iam.employee`

| 方法   | URL                                                             | 功能                                                                                        |
| ------ | --------------------------------------------------------------- | ------------------------------------------------------------------------------------------- |
| `POST` | `/iam.employee/query`                                           | 查询职员。                                                                                  |
| `GET`  | `/iam.employee/view/{id}`                                       | 查看职员。                                                                                  |
| `POST` | `/iam.employee/insert`                                          | 新增职员；必须指定所属机构和部门。                                                          |
| `POST` | `/iam.employee/update/{id}`                                     | 更新职员和随附的任职。                                                                          |
| `POST` | `/iam.employee/delete/{id}`                                     | 删除职员。                                                                                  |
| `POST` | `/iam.employee/enable/{id}`                                     | 启用职员。                                                                                  |
| `POST` | `/iam.employee/disable/{id}`                                    | 停用职员。                                                                                  |
| `POST` | `/iam.employee/sort/{id}`                                       | 调整职员在部门内的排序。                                                                    |
| `GET`  | `/iam.employee/{employeeId}/account`                            | 查询职员绑定的登录账号；职员与账号当前为可选一对一关系。                                    |
| `POST` | `/iam.employee/{employeeId}/account`                            | 为职员绑定登录账号；一个职员最多绑定一个账号，一个账号最多绑定一个职员。                    |
| `POST` | `/iam.employee/{employeeId}/account/provision`                  | 基于职员档案创建登录账号并自动绑定，适合职员侧“设置账号”流程。                              |
| `POST` | `/iam.employee/{employeeId}/account/delete`                     | 删除职员账号绑定。                                                                          |
| `GET`  | `/iam.employee/{employeeId}/delegations`                        | 查询职员作为委托人的业务代办关系。                                                          |
| `GET`  | `/iam.employee/{employeeId}/delegated-to-me`                    | 查询职员作为受托人的业务代办关系。                                                          |
| `POST` | `/iam.employee/{employeeId}/delegations`                        | 为职员新增业务代办关系；委托人由路径职员确定，可配置有效期、任岗、模块 scope 和动作 scope。 |
| `POST` | `/iam.employee/{employeeId}/delegations/{delegationId}/update`  | 更新职员业务代办关系；普通更新不承担启停语义。                                              |
| `POST` | `/iam.employee/{employeeId}/delegations/{delegationId}/delete`  | 删除职员业务代办关系。                                                                      |
| `POST` | `/iam.employee/{employeeId}/delegations/{delegationId}/enable`  | 启用职员业务代办关系。                                                                      |
| `POST` | `/iam.employee/{employeeId}/delegations/{delegationId}/disable` | 停用职员业务代办关系。                                                                      |

职员详情和编辑按机构定位，请求头 `X-MuYun-Page-Context` 携带 `{"organization":"机构 ID"}`。`GET /iam.employee/view/{id}` 的 `positions` 是职员任职列表。增删或调整任职时，通过职员保存入口提交完整的 `positions`，更新时带上职员和已有任职的 `version`。每条任职用自己的 `id` 标识，`enabled` 控制该任职是否启用。保留其他兼岗，避免把岗位标准项的 `positionId` 当成任职 ID。

停用任职会使该来源失效，恢复后仍保留的分配可以重新生效。要永久收回某项手工授权，需在角色成员或职员的「管理任职角色」中明确移除该分配。账号角色单独核对。

静态 Web 动作入口可通过请求头声明业务代办：

| 请求头                                 | 说明                                                                                                  |
| -------------------------------------- | ----------------------------------------------------------------------------------------------------- |
| `X-MuYun-Acting-Principal-Employee-Id` | 被代办职员 ID。出现该头时，入口会校验当前登录账号是否为有效受托职员，并校验代办关系、有效期和 scope。 |
| `X-MuYun-Acting-Principal-Position-Id` | 可选，被代办任岗关系 ID；用于让被代办业务主体落到具体任岗上下文。                                     |

声明代办并命中当前模块动作后，动作权限和数据权限按被代办业务主体解释；当前登录账号仍作为实际操作者用于租户上下文和审计。

## 岗位分类

根路径：`/iam.position_category`

| 方法   | URL                                   | 功能                           |
| ------ | ------------------------------------- | ------------------------------ |
| `POST` | `/iam.position_category/query`        | 查询岗位分类。                 |
| `GET`  | `/iam.position_category/view/{id}`    | 查看岗位分类。                 |
| `POST` | `/iam.position_category/insert`       | 新增岗位分类。                 |
| `POST` | `/iam.position_category/update/{id}`  | 更新岗位分类。                 |
| `POST` | `/iam.position_category/delete/{id}`  | 删除岗位分类。                 |
| `POST` | `/iam.position_category/enable/{id}`  | 启用岗位分类。                 |
| `POST` | `/iam.position_category/disable/{id}` | 停用岗位分类。                 |
| `GET`  | `/iam.position_category/tree`         | 读取岗位分类树。               |
| `GET`  | `/iam.position_category/tree/{id}`    | 读取指定岗位分类子树。         |
| `POST` | `/iam.position_category/sort/{id}`    | 调整岗位分类树位置或同级顺序。 |

## 岗位

根路径：`/iam.position`

| 方法   | URL                          | 功能                 |
| ------ | ---------------------------- | -------------------- |
| `POST` | `/iam.position/query`        | 查询岗位标准项。     |
| `GET`  | `/iam.position/view/{id}`    | 查看岗位标准项。     |
| `POST` | `/iam.position/insert`       | 新增岗位标准项。     |
| `POST` | `/iam.position/update/{id}`  | 更新岗位标准项。     |
| `POST` | `/iam.position/delete/{id}`  | 删除岗位标准项。     |
| `POST` | `/iam.position/enable/{id}`  | 启用岗位标准项。     |
| `POST` | `/iam.position/disable/{id}` | 停用岗位标准项。     |
| `POST` | `/iam.position/sort/{id}`    | 调整岗位标准项排序。 |

## 用户

根路径：`/iam.user`

| 方法   | URL                                          | 功能                                                                   |
| ------ | -------------------------------------------- | ---------------------------------------------------------------------- |
| `POST` | `/iam.user/query`                            | 查询用户。                                                             |
| `GET`  | `/iam.user/view/{id}`                        | 查看用户。                                                             |
| `POST` | `/iam.user/insert`                           | 新增用户；写入密码后服务端保存密码哈希。                               |
| `POST` | `/iam.user/update/{id}`                      | 更新登录账号基础状态；人员资料不在账号表维护。                         |
| `POST` | `/iam.user/delete/{id}`                      | 删除用户。                                                             |
| `POST` | `/iam.user/enable/{id}`                      | 启用用户。                                                             |
| `POST` | `/iam.user/disable/{id}`                     | 停用用户。                                                             |
| `POST` | `/iam.user/changePassword/{id}`              | 修改用户密码；成功后撤销该用户现有 session。                           |
| `POST` | `/iam.user/resetPassword/{id}`               | 重置用户密码并返回临时密码；成功后撤销该用户现有 session。             |
| `POST` | `/iam.user/forceLogout/{id}`                 | 管理员强制用户全部会话下线；保留为账号级兜底动作。                     |
| `GET`  | `/iam.user/{id}/sessions`                    | 查询用户当前有效登录会话；返回登录时间、最近活跃、IP、User-Agent 等。  |
| `POST` | `/iam.user/{id}/sessions/{sessionId}/revoke` | 下线用户指定登录会话；禁止通过用户管理入口下线当前会话。               |
| `POST` | `/iam.user/{id}/sessions/revoke`             | 批量下线用户指定登录会话；请求体包含 `sessionIds`。                    |
| `POST` | `/iam.user/selector/query`                   | 用户选择器查询；支持按角色、账号关键字和启用状态过滤，返回轻量用户项。 |

`/iam.user/selector/query` 属于用户管理语义，不能作为日志操作人或职员绑定账号的通用候选后门；不同用途分别使用其来源动作下受控的候选接口。

## 密码安全

根路径：`/iam.password_security_policy`

平台默认策略 `tenantId=null`，每个租户最多一条覆盖策略；密码复杂度与登录失败锁定两组独立，租户按组选择继承平台或完整自定义。超级管理员可维护平台默认与任意指定租户，租户管理员仅限本租户；服务端强制归属，禁止跨租户通过 ID 读写。标准 CRUD 继续复用模块动作权限、数据范围、生命周期、版本与审计。

平台默认策略由数据库初始化创建（失败 5 次锁定 900 秒），后续启动不覆盖管理员修改，不再读取配置文件锁定参数。超级管理员在密码安全页面的租户导航中选择「平台默认」查看和维护平台配置，选择具体租户维护覆盖配置；平台默认策略不允许删除。

| 方法   | URL                                                  | 功能                                                                                                     |
| ------ | ---------------------------------------------------- | -------------------------------------------------------------------------------------------------------- |
| `POST` | `/iam.password_security_policy/query`                | 查询策略（受租户作用域约束）。                                                                           |
| `GET`  | `/iam.password_security_policy/view/{id}`            | 查看策略。                                                                                               |
| `POST` | `/iam.password_security_policy/insert`               | 新建策略；平台默认使用固定身份，每作用域至多一条。                                                       |
| `POST` | `/iam.password_security_policy/update/{id}`          | 更新策略；需携带 version，归属创建后不可迁移。                                                           |
| `POST` | `/iam.password_security_policy/delete/{id}`          | 删除租户覆盖策略（等价恢复继承）；平台默认策略禁止删除。                                                   |
| `GET`  | `/iam.password_security_policy/effective?tenantId=`  | 返回指定目标租户的不可变有效策略快照（复杂度规则及来源、锁定参数及来源）；租户管理员只能读取本租户，禁止泄露其他租户规则。 |
| `POST` | `/iam.password_security_policy/workspace-save` | 原子保存策略与同作用域的规则草稿；逐项检查策略及规则的创建、修改、删除、启停和排序权限，并校验原规则集合及版本。 |


复杂度正则规则在「设置→密码安全」页面维护；规则抽屉只修改当前页面草稿，主页面保存时通过 `workspace-save` 在一个事务内调用标准 Service 能力，取消则丢弃草稿。聚合命令由 `PasswordSecurityWorkspaceService` 承担事务与快照校验，Web 层负责动作权限适配与审计字段保护。保存支持标准 `X-Muyun-Save-Request` 请求标识，摘要覆盖策略与完整规则草稿，并使用标准记录保存回执核实响应丢失后的提交结果。有效规则快照保留真实规则 `id`、`tenantId`，供本地试算正确替换当前草稿。独立标准 CRUD 仍保留，遵循相同动作权限、版本冲突和租户隔离；独立菜单入口已回收。规则 `tenantId` 是归属唯一事实来源，`scopeType`/`scopeId`/`scopeKey` 由服务端归一。租户继承时可先准备本地规则，切换自定义前服务端要求至少一条已启用规则；原有自定义空规则集保持最低 6 位兜底。密码试算仅在浏览器本地提供参考，不保存或上传测试密码，最终以服务端校验为准。

## 职员账号绑定候选

根路径：`/iam.employee/{employeeId}`

| 方法   | URL                                                    | 功能 |
| ------ | ------------------------------------------------------ | ---- |
| `POST` | `/iam.employee/{employeeId}/account-candidates/query` | 为当前职员的账号绑定动作分页搜索或按 ID 回显候选；只返回该职员所属租户内启用且未绑定其他职员的用户账号。 |

接口先校验目标职员的记录级账号动作授权，再按职员所属租户与数据范围收窄候选；浏览器不能以它读取任意用户管理数据。绑定提交仍使用现有 `POST /iam.employee/{employeeId}/account`。

用户列表和用户绑定职员详情可返回绑定职员摘要字段；这些摘要属于用户管理入口的读模型，权限口径跟随 `iam.user` 的查询或查看入口，不额外要求调用方具备 `iam.employee` 查看权限。

## 角色、角色绑定与授权

角色管理使用 `/iam.role`，人员侧分配使用对应的人员模块，权限查询使用 `/iam.permission_query`。

角色授权设计见 [角色授权设计](ROLE_AUTHORIZATION_DESIGN.md)。账号授权落到 `AccountRoleGrant`，任职授权落到 `EmploymentRoleGrant`；不开放职员级角色授权和账号级通配数据范围入口。

| 方法   | URL                                                     | 功能                                                                                      |
| ------ | ------------------------------------------------------- | ----------------------------------------------------------------------------------------- |
| `POST` | `/iam.role/query`                                       | 查询角色。                                                                                |
| `GET`  | `/iam.role/view/{id}`                                   | 查看角色。                                                                                |
| `POST` | `/iam.role/insert`                                      | 新增角色。                                                                                |
| `POST` | `/iam.role/update/{id}`                                 | 更新角色。                                                                                |
| `POST` | `/iam.role/delete/{id}`                                 | 删除角色。                                                                                |
| `POST` | `/iam.role/enable/{id}`                                 | 启用角色。                                                                                |
| `POST` | `/iam.role/disable/{id}`                                | 停用角色。                                                                                |
| `POST` | `/iam.role/sort/{id}`                                   | 调整角色排序。                                                                            |
| `POST` | `/iam.role/{roleId}/account-role-candidates/query` | 查询该角色可绑定的启用账号；请求可含 `targetTenantId`、`keyword`、`page`，权限归来源角色记录动作，租户由领域解析。 |
| `GET`  | `/iam.role/{roleId}/account-grants`                     | 查询账号角色授权实例。                                                                    |
| `POST` | `/iam.role/{roleId}/account-grants`                     | 给用户账号授予账号角色，可携带管理作用域。                                                |
| `POST` | `/iam.role/{roleId}/account-grants/{grantId}/delete`    | 按查询参数 `grantVersion` 删除账号角色授权实例。                                                                    |
| `GET`  | `/iam.role/{roleId}/employment-grants`                  | 查询任职角色授权实例。                                                                    |
| `POST` | `/iam.role/{roleId}/employment-grants` | 给具体任职授予标准角色或角色组。支持按职员定位唯一有效任职。 |
| `POST` | `/iam.role/{roleId}/employment-grants/{grantId}/delete` | 按查询参数 `grantVersion` 删除任职角色授权实例。                                                                    |
| `POST` | `/iam.role/{roleId}/employment-selector/query`          | 分页读取可授权任职，返回职员、机构、部门、岗位和主岗信息，供角色侧“绑定任职”选择器使用。  |
| `POST` | `/iam.role/grant/{roleId}`                              | 授予角色某个 `moduleAlias + actionCode`，可携带数据权限策略、租户范围策略和引用依赖参数。 |
| `POST` | `/iam.role/grant/{roleId}/batch`                        | 批量授予角色多个模块动作；每项请求体复用单动作授权字段。                                  |
| `POST` | `/iam.role/revoke/{roleId}`                             | 撤销角色某个模块动作授权。                                                                |
| `POST` | `/iam.role/revoke/{roleId}/batch`                       | 批量撤销角色多个模块动作授权。                                                            |
| `POST` | `/iam.role/permissionMatrix/{roleId}/replace` | 在同一事务中提交动作目标状态和可选的角色默认范围。 |
| `POST` | `/iam.role/permissionMatrix/{roleId}` | 按模块列表返回授权矩阵。每项的 `defaultScopeCategory` 为 `READ`、`UPDATE`、`DELETE` 或 `EXPLICIT`。 |
| `POST` | `/iam.role/permissions/explain` | 诊断当前租户内指定账号的动作资格和可选记录范围。 |
| `GET`  | `/iam.role/dataScopePolicyCatalog/{roleId}`             | 返回当前角色可配置的数据范围策略。`options[].allowedAsDefault` 标记能否用作角色默认值。仅平台管理员在平台范围维护平台角色时，`crossTenantAllowed` 才为真。传入 `moduleAlias` 时同时返回可用的引用依赖候选。 |
| `GET`  | `/iam.role/menuMatrix/{roleId}/{schemeId}`              | 按菜单方案返回菜单树和角色对模块菜单的授权状态。                                          |
| `GET`  | `/iam.role/scope-selection/descriptor`                 | 返回当前身份可用于角色归属范围的直接选择与导航层级。可用 `selectionKey` 恢复指定范围，服务端重新核验归属。                                      |
| `POST` | `/iam.role/scope-selection/candidates`                 | 在描述允许的导航键和层级下分页查询租户或机构候选；服务端重新校验角色查询授权与范围。       |

### 角色管理工作区

角色列表、详情和表单沿用 `roleScope` 页面选择，归属选择键由服务端提供。新建角色以角色查看范围校验归属。受委派的管理员按各动作的范围管理业务角色及其成员，不能转授角色管理权。机构范围的候选、分配、数量和单条兼容接口均按[委派角色管理](ROLE_AUTHORIZATION_DESIGN.md#委派角色管理)过滤。

| 方法 | URL | 功能 |
| --- | --- | --- |
| `GET` | `/iam.role/{roleId}/permissions` | 同一快照返回角色版本、默认范围、模块、动作矩阵和范围目录。角色组返回 `memberPermissions`，不提供可编辑矩阵。 |
| `GET` | `/iam.role/shared?selectionKey=…` | 使用角色导航签发的选择键查询当前机构可使用的公共任职角色。只返回摘要，`targetOrganizationId` 用于创建私有副本。 |
| `GET` | `/iam.role/shared/{organizationId}/{roleId}/overview` | 确认角色仍对目标机构共享后，只读返回该定义的授权摘要。工作区的 `restrictedAt` 按业务模块别名标注目标机构适用的限制位置。 |
| `POST` | `/iam.role/shared/{organizationId}/{roleId}/copy` | 请求传 `title`。同时检查公共角色使用资格、目标机构授权范围与角色新建资格。不复制成员。 |
| `GET` | `/iam.organization/{id}/module-access` | 查看业务模块开放范围、限制来源、可编辑状态、版本和涉及的机构数量。 |
| `POST` | `/iam.organization/{id}/module-access` | 传 `moduleAlias`、`restrict` 和上次查询的 `version`。取消限制传 `false`。继承限制不可在下级覆盖，冲突后重新查询。 |
| `POST` | `/iam.role/{roleId}/copy` | 请求传 `title`。需要原角色的授权管理权限和新建权限。从同一快照复制普通角色的权限定义，在同一归属下创建，返回新角色 ID。三个默认范围必须完整，存在无法解析的授权时整次拒绝。 |
| `GET`、`POST` | `/iam.role/{roleId}/account-members` | 按角色查看或批量调整账号分配。 |
| `GET`、`POST` | `/iam.role/{roleId}/employment-members` | 按角色查看或批量调整任职分配，显示所经角色组和来源。 |
| `GET` | 上述两条成员路径追加 `/count` | 在同一管理范围统计授权分配记录，包括任职角色组来源。 |
| `POST` | `/iam.role/{roleId}/employment-members/candidates` | 按职员分页，支持 `keyword`、`page` 和 `targetTenantId`，每位职员附本次管理范围内的有效任职。 |
| `GET`、`POST` | `/iam.user/{id}/roles` | 读取账号的角色来源与候选，批量调整该账号的直接分配。 |
| `GET`、`POST` | `/iam.employee/{id}/roles` | 读取职员的账号及任职角色来源，批量调整该职员各任职的直接分配，可选角色组。 |

平台共享任职角色在单条授权查询、新增、删除和任职候选查询中均须提交查询参数 `targetTenantId`。角色定义可在平台共享，分配、事由和候选人始终限定到目标租户。

成员写入提交 `changes` 数组，角色侧还要传 `version`。每项以 `roleId` 和 `subjectId` 指定角色及账号或任职。按任职提交时可附 `expectedUserId`，若职员已换绑或原账号已不可用，整批拒绝。服务端核对归属和来源，拒绝重复项、跨对象删除、目录同步或系统托管记录的手动修改。一个请求在同一事务内执行，省略的分配保持原样。平台公开角色在角色侧按 `targetTenantId` 查询和保存，平台私有角色不能分配给租户。

| 操作 | 单条变更的其他字段 |
| --- | --- |
| 新增 | 可选 `expiresAt` 和 `reason`，省略期限即长期有效。单条授权接口接受相同字段。已有分配的期限不会被重复新增覆盖。 |
| 调整或续期 | `updateGrantId` 和 `grantVersion` 取自原分配，传新的 `expiresAt` 或明确指定 `permanent: true`。提交完整事由，省略或留空会清除事由。 |
| 移除 | 传 `removeGrantId` 和 `grantVersion`，不带期限或事由。 |

`expiresAt` 使用带时区偏移的 ISO 8601 时刻，按毫秒向下取整，必须晚于服务端当前时间。`reason` 最多 240 个字符。成员和人员分配返回 `grantId`、`grantVersion`、`expiresAt`、`expired` 和 `reason`。单条授权列表以实体 `id` 和 `version` 提供同一标识和版本。版本过期时整批拒绝，重新读取后再提交。权限概览和诊断按 `grantId` 关联有效来源及其截止时刻。

人员侧要求管理员身份、人员记录的 `manageRoles` 权限及写入目标角色的对应分配权限。角色组继承、其他身份和非手工来源只读。人员侧返回的 `tenantId` 用于在正确租户内打开权限查询。

人员侧的 `roleOrigins` 只包含可选角色和已有分配涉及的角色，以角色 ID 为键。每项给出归属类别 `ownerScopeType`、分配方式 `assignmentType` 及不透明的范围键 `selectionKey`。范围键仅供导航，不能替代角色权限和租户校验。机构角色另附可解析的机构名称 `organizationTitle` 和机构编码 `organizationCode`，用来区分同名角色。角色归属与接受授权的任职是两件事，写入仍按角色 ID 和账号或任职 ID 核对。

角色基础字段

| 字段             | 说明                                                                                                                                                              |
| ---------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `assignmentType` | 授权层级：`account` 表示账号角色，`employment` 表示任职角色。                                                                                                     |
| `roleKind` | `standard` 标准角色或 `group` 任职级角色组。系统托管由 `systemManaged`、`systemPurpose` 表达。 |
| `defaultReadScope`、`defaultUpdateScope`、`defaultDeleteScope` | 标准角色的三类具体范围。新建时省略的字段取 `owner`。角色组无此配置。 |
| `ownerScopeType` | 角色定义归属：`platform`、`tenant`、`organization`。                                                                                                              |
| `ownerScopeId`   | 归属对象 ID。平台归属为空，租户归属为租户 ID，机构归属为机构 ID。                                                                                                 |
| `ownerScopeKey`  | 服务端派生的只读归属键，用于唯一约束和诊断，不由前端写入。                                                                                                        |
| `sharePolicy`    | 共享策略：`private`、`ownerAndChildren`、`tenant`、`platform`。平台角色只允许私有或全局公开；租户角色只允许私有或租户公开；机构角色只允许私有或本机构及下级公开。新建时省略该字段，租户角色默认租户公开，其他角色默认私有。 |

账号授权请求字段

| 字段 | 说明 |
| --- | --- |
| `userId` | 被授权的账号 ID。 |
| `targetTenantId` | 绑定平台公开角色时必传。服务端根据角色归属和目标租户确定管理作用域。 |

任职授权请求字段

| 字段 | 说明 |
| --- | --- |
| `employeePositionId` | 具体任职 ID。未传职员 ID 时必填。 |
| `employeeId` | 可选。仅有一条有效任职时可省略任职 ID，多条时需明确指定。两者同时传入时校验归属。 |

授权请求中常见字段：

| 字段                  | 说明                                                                                                                                                                                                             |
| --------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `moduleAlias`         | 平台模块别名，如 `iam.user`。                                                                                                                                                                                    |
| `actionCode`          | 动作编码。标准动作和配置动作最终都归到权限动作。                                                                                                                                                                 |
| `dataScopePolicy` | 分类数据动作省略时写入 `roleDefault`，也可选具体范围。账号角色可选 `owner`、`assignee`、`member`、`all`。任职角色还可选机构、部门及引用依赖。未开启数据权限的动作省略或传 `none`。 |
| `tenantScopePolicy`   | 租户范围策略，当前 JSON 使用业务 code，如 `currentTenant`、`allTenants`。                                                                                                                                        |
| `scopeCondition`      | 自定义条件保留字段；当前不开放可执行自定义条件授权。                                                                                                                                                             |
| `referenceFieldId`    | 引用依赖数据权限使用的、由数据范围策略目录返回的引用字段标识。                                                                                                                                                   |
| `referenceActionCode` | 引用依赖数据权限使用的目标动作；当前目录仅开放安全的 `view`。                                                                                                                                                    |

### 提交角色授权

提交 `/iam.role/permissionMatrix/{roleId}/replace` 必须回传快照的 `version`，仅修改动作也会进行版本检查。单项和批量 `grant`、`revoke` 与矩阵共用角色版本，其他入口修改权限后，旧草稿必须重新加载。矩阵中 `shortcut` 标记只读或编辑操作可添加的动作，`sensitive` 用于提交前提示。修改默认范围时，随 `actions` 传入 `defaults` 的三个值和角色详情的 `version`。只修改默认值可以传空数组。省略 `defaults` 保留现有默认值，未提交的动作保持原状态。版本过期、角色不可配置或任一动作校验失败时整次回滚。返回实际变更数。

```json
{
  "version": 3,
  "defaults": { "read": "department", "update": "owner", "delete": "owner" },
  "actions": [
    { "moduleAlias": "sales.contract", "actionCode": "view", "granted": true, "dataScopePolicy": "roleDefault" },
    { "moduleAlias": "sales.contract", "actionCode": "export", "granted": true, "dataScopePolicy": "owner" }
  ]
}
```

`dataAuth` 为真且 `defaultScopeCategory` 为 `EXPLICIT` 时需选具体范围。查询、树、批量删除和停用按最终权限动作授权。同一份提交中，每个模块的同一权限动作只接受一次决定，例如同时提交 `query` 和 `view` 会被拒绝。引用选择与导出默认独立授权，导出范围还受查看范围约束。

### 权限解释

`iam.permission_query` 是身份权限下的独立菜单。账号列表和概览需要 `inspectAccount`，诊断使用 `iam.role` 的 `explainPermissions`。三者均要求当前有效租户内的管理员身份，不接受代办或后台任务上下文。平台管理员先选择租户。普通角色不能授予这些管理员能力。

| 方法 | URL | 功能 |
| --- | --- | --- |
| `POST` | `/iam.permission_query/accounts` | 传 `keyword`、`page`，按账号名分页查询当前租户的启用账号。 |
| `GET` | `/iam.permission_query/overview/{userId}` | 返回账号、管理员标记、有效角色来源 `sources`、按任职 ID 索引的组织、部门和职位名称 `positions`、按角色归集的授权 `roles`、仅包含生效角色及其来源组的 `roleOrigins`，以及可供诊断的 `modules` 和 `actions`。 |

概览展示各来源的授权配置。判断具体操作能否执行时，应使用诊断接口核对动作资格和记录条件。

`POST /iam.role/permissions/explain` 接收以下请求。前三项必填，`recordId` 可省略。

```json
{ "userId": "user-1", "moduleAlias": "sales.contract", "actionCode": "query", "recordId": "contract-1" }
```

调用者需具备 `iam.role.explainPermissions` 动作资格，并且是当前有效租户的管理员或已选定该租户的系统账号。只接受同租户启用账号，不支持代办、后台任务或绕过租户过滤的上下文。

| 返回字段 | 含义 |
| --- | --- |
| `actionAllowed`、`decision`、`permissionActionCode` | 动作资格、判断依据和归并后的权限动作码。动作通过仍需检查记录范围。 |
| `roles`、`actionRoleIds` | 生效角色来源及命中动作的角色。任职来源保留任职 ID 和可选角色组 ID。 |
| `scopes` | 每个范围项的动作、来源、配置值 `configured`、生效值 `effective`、是否贡献条件 `contributes` 和可选记录命中 `matched`。导出分别列出查看和导出条件。 |
| `recordResult` | 未请求 `NOT_REQUESTED`、动作被拒绝 `ACTION_DENIED`、匹配 `MATCHED`、范围外或不存在 `OUTSIDE_SCOPE_OR_MISSING`、不支持探测 `UNSUPPORTED`。 |

动作被拒绝时，`decision` 区分动作未发布或已停用 `UNPUBLISHED`、应用未开通 `APPLICATION_NOT_OPENED`、缺少动作权限 `ACTION_DENIED` 和导出缺少查看资格 `VIEW_REQUIRED`。动作通过时保留运行时判断依据，例如角色授予 `ROLE_GRANTED` 或租户管理员隐式授予 `TENANT_ADMIN_GRANTED`。

机构归属模型使用 `GET /platform.module/{moduleAlias}/context/create-organizations` 按新建动作查询可选机构，返回 `id`、`title` 和 `code`。标准新增请求通过 `X-MuYun-Create-Organization` 指定机构，保存时重新验证。该请求头参与保存回执校验，不用于修改归属。

权限诊断返回 `blockedSources`，按 `grantId` 和 `roleId` 关联受限来源，展示来源机构、限制所在机构和设置方。被排除的来源不能提供动作权限或记录范围。核对限制设置及恢复入口见[机构权限自治](ORGANIZATION_AUTHORIZATION.md)。

单条范围无法贡献条件时，可通过 `scopes[].issue` 定位原因。包括未配置范围 `NO_SCOPE`、角色默认值不可用 `ROLE_DEFAULT_UNAVAILABLE`、账号角色范围无效 `INVALID_ACCOUNT_SCOPE`、字段或身份缺失 `FIELD_OR_IDENTITY_UNAVAILABLE`、管理作用域不可用 `MANAGEMENT_SCOPE_UNAVAILABLE`、授权来源缺少有效机构 `ORGANIZATION_UNAVAILABLE` 和引用依赖不可用 `REFERENCE_UNAVAILABLE`。同一动作下其他有效范围仍可命中。

只检查当前租户的有效记录，不探测全局对象和回收站，不返回记录内容、SQL 或过滤条件。记录命中表示满足平台权限范围，业务状态和字段输出限制仍由具体入口执行。

## 记录权限管理

动态模块启用 `DATA_SCOPE` 后提供以下入口。静态标准模块在 Service 接入 `DataScopeAbility`、模型实现 `DataScopeCapable` 且使用标准数据权限字段映射时，由平台端点投影提供相同路径；自定义业务归属映射不开放通用权限变更。路径根为对应模块的标准 Web 根路径。

| 方法 | URL | 用途与响应 |
| --- | --- | --- |
| `GET` | `/{moduleAlias}/permissions/{id}` | 读取权限关系快照：`version`、归属人 `ownerId`、负责人 `assigneeIds`、相关人 `memberIds` 及用户 ID 到标题的 `titles`；不返回完整业务记录。 |
| `GET` | `/{moduleAlias}/permissions/{id}/candidates?keyword={keyword}` | 搜索可选人员，返回 `ReferenceOption` 列表（含 `id`、`title`），最多 50 项；`keyword` 可省略。候选限定为与记录同租户的启用用户，平台级记录选择平台级用户。 |
| `POST` | `/{moduleAlias}/permissions/{id}` | 执行转交、添加、替换或移除，成功返回 `{"changed": true}`；修改后须重新读取快照取得最新版本。 |

三个入口均要求目标模块独立的 `managePermissions` 动作权限，并按该动作的数据范围与租户范围读取目标记录，不继承 `view` 或 `update` 的数据范围，也不能用普通编辑权限代替。页面 scope 约束仍生效。普通保存不得直接修改内部授权字段。

修改请求使用 `RecordPermissionChange`：

| 字段 | 要求 |
| --- | --- |
| `version` | 必填，来自权限关系快照；必须等于当前记录版本，冲突返回 `409 CONFLICT_VERSION`，应重新打开权限管理后再决定操作。 |
| `operation` | 必填，使用大写枚举名：`TRANSFER`、`ADD`、`REPLACE`、`REMOVE`。 |
| `relation` | `ADD`、`REPLACE`、`REMOVE` 必填，`ASSIGNEE` 表示负责人，`MEMBER` 表示相关人；转交不使用该字段。 |
| `userIds` | 必填的非空用户 ID 列表；转交和替换各限一个不同的新人员，添加和移除可多选。转交、添加、替换会重新校验目标人员仍在可选范围，移除要求人员仍在当前名单。 |
| `previousUserId` | 替换时必填，指定当前关系名单中被替换的人员；其余操作不使用。 |
| `retainPreviousOwner` | 转交时必填；为 `true` 时将原归属人加入相关人，为 `false` 时不追加；其余操作不使用。 |

例如，将当前记录转交并保留原归属人为相关人：

```json
{"version": 3, "operation": "TRANSFER", "userIds": ["new-owner-id"], "retainPreviousOwner": true}
```

该协议只变更归属人、负责人和相关人关系，不是通用业务字段更新接口；变更沿标准持久化生命周期执行并形成权限变更审计与数据变化事实。

## 菜单剪枝

菜单维护本身属于平台菜单能力。身份权限相关的当前用户入口为：

| 方法  | URL                   | 功能                                                                             |
| ----- | --------------------- | -------------------------------------------------------------------------------- |
| `GET` | `/platform.menu/mine` | 返回当前用户可见菜单树。后端按当前用户推理菜单方案，并按模块 `menu` 动作做剪枝。 |

该接口不接收前端传入的菜单方案参数；剪枝只影响返回结果，不修改菜单配置。

角色菜单授权视图使用 `/iam.role/menuMatrix/{roleId}/{schemeId}`。它不引入单独的角色-菜单权限模型：模块菜单是否可见仍由角色对目标模块的 `menu` 动作授权决定。保存菜单授权时，可使用 `/iam.role/grant/{roleId}`、`/iam.role/grant/{roleId}/batch`、`/iam.role/revoke/{roleId}` 或 `/iam.role/revoke/{roleId}/batch` 维护 `menu` 动作。

## 动态与静态动作接入线索

身份权限专题的 Web API 不单独定义动态模块 URL。动态模块仍使用动态 Web 入口，静态模块仍使用各自 Controller 入口；二者通过动作上下文和授权服务共享同一套判断：

1. 静态 Web 标准接口通过 `@ActionEndpoint` 标记查询、查看、新增、更新、删除、启停、排序、树等动作。
2. 动态 Web 标准 CRUD、动作执行、动作列表、记录动作可用性、descriptor 和 OpenAPI 复用 `moduleAlias + actionCode` 授权口径。
3. 需要数据权限的入口会把数据范围合入查询条件或校验目标记录范围。

## 留给其他专题的 URL

以下 URL 会复用当前用户、租户、动作权限或数据权限上下文，但不由身份权限专题维护接口清单：

| URL 形态                                                                                                                                                                                                                                                                            | 归属         | 说明                                                                                     |
| ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------ | ---------------------------------------------------------------------------------------- |
| `/{moduleAlias}/query`、`/{moduleAlias}/view/{id}`、`/{moduleAlias}/insert`、`/{moduleAlias}/update/{id}`、`/{moduleAlias}/delete/{id}`、`/{moduleAlias}/enable/{id}`、`/{moduleAlias}/disable/{id}`、`/{moduleAlias}/sort/{id}`、`/{moduleAlias}/tree`、`/{moduleAlias}/tree/{id}` | 动态运行态   | 动态模块标准 Web 入口；权限专题只提供授权和数据范围裁剪。                                |
| `/{moduleAlias}/actions`、`/{moduleAlias}/actions/{recordId}`、`/{moduleAlias}/{actionCode}`、`/{moduleAlias}/{actionCode}/{recordId}`、`/{moduleAlias}/{actionCode}/batch`                                                                                                         | 动态运行态   | 动态动作目录、记录动作可用性和动作执行入口；按 `moduleAlias + actionCode` 进入权限判断。 |
| `/platform.menu/{menuId}/entry`                                                                                                                                                                                                                                                     | 页面交付     | 菜单节点页面 bootstrap；会返回权限裁剪后的 descriptor 和页面配置，但不是菜单剪枝接口。   |
| `/workflow/runtime/**`、`/workflow/runtime/admin/**`                                                                                                                                                                                                                                | 工作流与任务 | 工作流实例、任务、提交审批和管理动作入口；复用当前用户上下文，接口归工作流专题。         |

### 按需开户与加入申请

- `POST /iam.auth/external/{providerId}/complete`：未绑定身份按策略返回 `confirmationRequired`（只读确认资料）、`reviewPending` 或 `reviewRejected`，这些结果不含业务会话。
- `POST /iam.auth/external/{providerId}/confirm`：匿名浏览器凭原 `state`、`browserProof` 确认 AUTO 开户，不接受身份或组织字段；有效期与原登录事务相同。
- `/iam.join_application`：标准租户静态只读列表与详情；`POST /{id}/approve`、`POST /{id}/reject` 可接收 `{note}` 审核说明，也兼容空请求体。两者分别要求 `approve`、`reject` 动作权限，查看权限不包含审批权限；匿名及其他租户审批者不得审核本租户申请，重复审核保持既有终态。批准不向管理员签发申请人会话，申请人须重新扫码。
- 租户策略 `admissionRoots`：JSON 外部部门子树编码数组，空值拒绝按需开户，与同步根分别配置。
