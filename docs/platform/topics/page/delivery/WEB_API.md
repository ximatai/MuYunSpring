# 页面交付 Web API

本文按当前动态页面、静态模块运行时与页面偏好 controller 能确认的 URL 梳理页面交付接口。

## 页面初始化

| 方法  | URL                             | 功能                                                    |
| ----- | ------------------------------- | ------------------------------------------------------- |
| `GET` | `/platform.menu/{menuId}/entry` | 按菜单节点读取页面 bootstrap；`clientType` 默认 `WEB`。 |

bootstrap 返回模块入口、客户端类型、主实体别名、权限裁剪后的 resolved 页面配置，以及 `/{moduleAlias}/openapi` 文档入口。它面向静态和动态模块共用的标准运行器；模块运行态 descriptor 由 `/platform.module/{moduleAlias}/context` 提供。resolved 页面字段包含 `fieldForm`，前端可据此识别物理字段和虚拟展示字段。

页面配置本身由配置专题维护：菜单方案、菜单树、字段 UI 类型配置、UI 配置集、UI 配置、UI 字段配置、查询模板和查询项的配置 URL 见 `configuration/WEB_API.md`。页面交付只消费已发布配置和当前用户可见菜单。

### 不经菜单的引用浏览

`GET /platform.module/{moduleAlias}/view-context` 以目标模块 `VIEW` 权限读取现有运行态描述符；它不依赖要求 `MENU` 的 `context`，也不使用候选选择接口代替详情读取。目标记录仍通过 `GET /{moduleAlias}/view/{id}` 标准入口读取，执行目标浏览权限、租户和记录数据范围校验，并返回标准读投影。静态与动态目标的记录不存在或不可见时均返回 404。取得来源读投影或专用候选查询资格不授予目标浏览权。候选选择使用独立的 `REFERENCE` 权限。按来源字段查询、翻译选中值或展开树时，来源与目标模块都要通过引用授权。

`view-context` 返回的动作声明继续使用目标模块的授权结果。取得浏览上下文不授予修改权限；引用打开的标准单据通过原有更新、删除及动作入口执行操作，每个入口独立校验动作权限、记录范围和版本，不要求先取得菜单上下文。动态写入超出记录数据范围返回 403 权限拒绝，版本冲突返回 409。

引用浏览请求保留认证与业务租户，不携带来源页面的菜单、导航选择或页面范围。前端只读展示消费返回的标题，既不通过候选页补查标题，也不为目标字典标题调用要求菜单权限的选项入口。

## 列表查询与汇总

| 方法   | URL                            | 功能                                                                 |
| ------ | ------------------------------ | -------------------------------------------------------------------- |
| `POST` | `/{moduleAlias}/query`         | 按动态查询请求分页查询主元数据记录；可结合 `uiConfigId` 做列表投影。 |

查询响应可携带 `summaries`：它由列表 UI 的 `querySummaries` 声明驱动，并和当前查询条件（忽略分页）严格对齐。查询请求可使用 `uiConfigId`、`queryTemplateId`、`externalQueryValues`、`queryForm`、`criteria`、兼容 `conditions`、`quickSearch`、分页和排序。`queryForm` 只接受已发布 LIST UI 的可见主表字段；`quickSearch` 只在可见主表非虚拟文本字段内执行；排序字段必须是动态 SQL mapper 可识别的标准字段、能力字段或物理业务字段。`date_range` / `date_time_range` 字段可提交 `[start, end]`，或提交 `{ "start": "...", "end": "...", "timeZone": "Asia/Shanghai" }`。

| 方法  | URL                                                                      | 功能 |
| ----- | ------------------------------------------------------------------------ | ---- |
| `GET` | `/platform.module/{moduleAlias}/page-query-summary-catalog`             | 返回编排器可选择的合法 `SUM` 字段、受控分组字段和已注册 contributor，格式为 `{moduleAlias,fields:[{fieldName,title}],groupFields:[{fieldName,title,kind:"OPTION"|"REFERENCE"}],contributors:[{contributorKey,title}]}`。 |

## 表单保存

| 方法   | URL                          | 功能                                                   |
| ------ | ---------------------------- | ------------------------------------------------------ |
| `GET`  | `/{moduleAlias}/view/{id}`   | 查看记录详情。                                         |
| `POST` | `/{moduleAlias}/insert`      | 新增记录；请求体直接为业务记录。                       |
| `POST` | `/{moduleAlias}/update/{id}` | 更新记录；请求体直接为业务记录，`version` 参与乐观锁。 |
| `POST` | `/{moduleAlias}/delete/{id}` | 删除记录，动态侧按平台软删语义执行。                   |

页面保存仍走动态记录保存链路，不直接写配置表，也不绕过动作权限、数据权限、字段保护和动态事件。

标准保存入口拒绝请求显式写入虚拟字段。虚拟字段可随页面配置展示，但不作为表单输入值保存；读取记录时已经由引用标题、引用投影等平台读链路注入的虚拟值会随列表、详情和 LIST UI 投影输出。页面需要展示当前表单公式派生结果时，使用 `/{moduleAlias}/formula/preview` 获取后端计算值。

## 字段选项

| 方法  | URL                                                         | 功能                           |
| ----- | ----------------------------------------------------------- | ------------------------------ |
| `GET` | `/platform.module/{moduleAlias}/fields/{fieldName}/options` | 按 resolved 模块字段读取选项。 |

该入口供静态和动态模块共用的表单运行器使用：后端从字段 option binding 解析来源，并在当前租户上下文读取。请求需要模块 `MENU` 权限；`enabledOnly` 默认为 `true`，设为 `false` 时会连同停用项返回，以便已有历史值可回显但前端不可重新选择；`parentCode` 可用于读取树形选项的直接子项。响应项包含稳定 `code`、展示 `title`、`enabled`、`sortOrder` 与可选 `parentCode`。前端保存 code，详情优先消费读投影返回的 title 字段。

## 列表排序

| 方法   | URL                        | 功能                                                          |
| ------ | -------------------------- | ------------------------------------------------------------- |
| `POST` | `/{moduleAlias}/sort/{id}` | 调整当前记录列表排序；TREE 能力启用时同一路径也承载树内移动。 |

该入口来自 `DynamicRecordWebController` 的动态排序实现，只有主元数据具备 SORT 或 TREE 能力时可用。

## 附件关系

| 方法   | URL                                                                   | 功能                                 |
| ------ | --------------------------------------------------------------------- | ------------------------------------ |
| `POST` | `/{moduleAlias}/view/{id}/attachments/query`                          | 查询记录附件关系。                   |
| `POST` | `/{moduleAlias}/view/{id}/attachments/add`                            | 新增业务附件关系。                   |
| `POST` | `/{moduleAlias}/view/{id}/attachments/update/{attachmentId}`          | 更新附件关系的排序、备注等关系属性。 |
| `POST` | `/{moduleAlias}/view/{id}/attachments/delete/{attachmentId}`          | 删除业务附件关系。                   |
| `POST` | `/{moduleAlias}/view/{id}/attachments/upload-ticket`                  | 获取上传 access envelope。           |
| `POST` | `/{moduleAlias}/view/{id}/attachments/{attachmentId}/preview-ticket`  | 获取预览 access envelope。           |
| `POST` | `/{moduleAlias}/view/{id}/attachments/{attachmentId}/download-ticket` | 获取下载 access envelope。           |

preview/download 会先校验记录权限和附件归属。文件二进制、文件事实和物理删除策略不属于这些接口。

## 查重与引用

| 方法   | URL                                             | 功能                                                       |
| ------ | ----------------------------------------------- | ---------------------------------------------------------- |
| `POST` | `/{moduleAlias}/{actionCode}/duplicate/check`   | 按动态 action 槽位执行查重预检，返回匹配记录摘要。         |
| `POST` | `/{moduleAlias}/references/{fieldName}/resolve` | 解析引用候选、标题和投影；可结合来源和目标 UI/查询上下文。 |

查重不替代数据库唯一约束。引用生成和草稿确认归属业务自动化的记录联动专题。

## 导航与偏好

| 方法     | URL                                                | 功能                                                                                 |
| -------- | -------------------------------------------------- | ------------------------------------------------------------------------------------ |
| `GET`    | `/{moduleAlias}/navigation/{sessionId}/{recordId}` | 按列表导航会话返回上一条、当前和下一条记录。                                         |
| `GET`    | `/platform.user-preference/{preferenceKey}`        | 读取当前用户的前端体验偏好；支持 `clientType`。                                      |
| `POST`   | `/platform.user-preference/{preferenceKey}`        | 覆盖保存当前用户的前端体验偏好；请求提供非空且不超过 64 KiB（UTF-8）的 `valueJson`。 |
| `DELETE` | `/platform.user-preference/{preferenceKey}`        | 删除当前用户的前端体验偏好。                                                         |

用户体验偏好只影响当前用户体验，不改变平台配置和发布快照。`valueJson` 是前端拥有的 JSON，后端只校验 JSON 合法性、用户/租户作用域和偏好 key，不解释其字段结构；后端业务需要使用的设置必须以所属领域的强类型模型交付。

## 文档入口

| 方法  | URL                       | 功能                                |
| ----- | ------------------------- | ----------------------------------- |
| `GET` | `/{moduleAlias}/describe` | 返回动态模块 descriptor。           |
| `GET` | `/{moduleAlias}/openapi`  | 返回动态模块 OpenAPI 基础文档模型。 |

## 非页面交付归属

| URL                                                                                      | 归属       |
| ---------------------------------------------------------------------------------------- | ---------- |
| `/{moduleAlias}/references/{fieldName}/generate`                                         | 记录联动。 |
| `/{moduleAlias}/generation/confirm`                                                      | 记录联动。 |
| `/{moduleAlias}/code/preview`                                                            | 编码规则。 |
| `/{moduleAlias}/exchange/template`、`/{moduleAlias}/import/*`、`/{moduleAlias}/export/*` | 数据交换。 |

## 业务请求租户上下文

模块 context 的 `tenantRequired` 表示普通业务执行需要明确租户，普通菜单页面和治理中的业务预览消费同一契约。动态记录模块需要租户；静态模块由交付扫描器根据 CRUD 服务、`SystemScope` 和 `GlobalScopedAbility` 推导，手工构建的静态定义可通过 `tenantRequired` 声明。用户、角色等确需系统工作区的治理模块通过 `@StaticModuleTenantScopePolicy(requireActiveTenant = false)` 显式保留跨范围入口；该声明不切换环境租户，也不免除原有权限和归属校验。

`X-MuYun-Tenant-Id` 为单次 HTTP 业务请求选择租户，不改变登录身份、会话或配置草稿。系统身份必须通过 `iam.tenant` 的 `REFERENCE` 授权并选择活跃租户；租户身份只能使用登录租户。IAM 在每次请求进入业务入口前重新校验，拒绝未知、停用或无权访问的租户。没有可用校验器时，显式租户头按拒绝处理。业务端点仍执行原有动作权限、数据权限和租户能力校验，系统配置端点仍保留原有 `SystemScope`。

标准页面宿主在业务导航左侧复用租户列表，不要求业务 UI 声明租户导航。职员页面的机构树和考试页面的业务数据使用相同的租户执行机制；治理中的业务预览仅保留发布状态与重新加载等预览职责。查询、主子表保存、引用和动作继续使用原有接口；切换租户仅替换当前页面的业务会话，旧响应不能进入新租户页面。页面布局与租户候选列表保持挂载，搜索、折叠和滚动状态不因租户切换丢失；新范围的数据在对应业务区域内加载，不重新进入整页启动状态。编辑或执行动作期间禁止切换。租户身份自动使用登录租户并隐藏选择入口；该固定作用域不在下游业务导航副标题中重复展示，其他上游业务范围提示不受影响。系统身份保留租户列表及租户范围提示，唯一候选自动选中。未选租户或没有可访问租户时，不发起要求租户的业务请求。

模块别名、菜单入口或记录详情目标改变时，宿主重建页面控制会话，不能沿用原模块的业务上下文。同一模块重新加载已发布页面时保留已选租户，并以新的业务会话读取最新描述符。切换或重载失败时，租户选择区保持可操作，业务区域显示错误并支持重试；已退出会话的数据不能重新显示。

要求租户的模块业务动作在服务端统一校验有效租户，系统用户省略租户头也不能退回无约束业务查询。模块发现与页面描述符读取不要求先选择业务租户。

动态标准动作目录包含 `reference`，刷新后保持引用选择可调用；具体字段声明、来源租户与目标模块引用权限仍由原有引用能力校验。

创建记录时，公共实体生命周期拒绝与当前租户不一致的显式 `tenantId`；静态和动态实体共享此约束，客户端不能通过实体字段改写请求归属。
