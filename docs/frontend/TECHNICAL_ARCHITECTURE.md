# 前端技术架构

本文记录 MuYunSpring 前端的阶段性架构方向。它强调设计哲学、团队协作方式和可演进边界，不把尚未进入建设阶段的平台业务细节提前定死。

前端稳定设计共识见 [MuYun 前端设计原则](DESIGN_PRINCIPLES.md)。已确认的剩余缺口和触发条件见[技术债](../TECHNICAL_DEBT.md)。
视觉语义、颜色、字体、边界、阴影和间距基线见 [MuYun Web 视觉基线](design/VISUAL_FOUNDATIONS.md)。
静态管理页组件拆分见 [静态管理页组件边界](STATIC_MANAGEMENT_PAGE_COMPONENTS.md)。
只读投影的来源契约、公共运行器与同模块多入口见[只读业务投影与同源多入口](READONLY_BUSINESS_VIEWS.md)。
菜单、路由和页签治理见 [菜单、路由与页签契约](governance/MENU_ROUTING_AND_TAB_GOVERNANCE.md)。错误抛出和前端展示治理见 [错误抛出与前端展示专项治理](governance/ERROR_HANDLING_GOVERNANCE.md)。动作结果、数据变更和本地 reaction 治理见 [动作结果与数据变更治理](governance/ACTION_RESULT_REACTIONS_GOVERNANCE.md)。

## 技术路线

首期采用：

```text
Vue 3 + TypeScript + Vite
Ant Design Vue 作为首个 UI adapter
Vue Router
Pinia
TanStack Query for Vue
```

选择 Vue 的原因是中后台页面、复杂表单、业务组件组合和 descriptor 驱动页面的代码更贴近业务直觉；Ant Design Vue 只作为首个 adapter，不作为业务项目的直接开发语义。

## 分层骨架

当前正式前端骨架位于：

```text
muyun-web/
```

现阶段先使用单项目内分层，未来根据发布和协作需要拆为私有 npm 包：

```text
muyun-web/src/web-contracts       前端公共契约和平台语义类型
muyun-web/src/web-core            无 UI 平台能力，如 HTTP、错误、消息、上下文、Query 治理
muyun-web/src/vue-ui-antdv        Vue + Ant Design Vue UI adapter
muyun-web/src/dynamic-page-runtime        动态页面运行器
muyun-web/src/platform-components    跨业务可复用的平台业务组件
muyun-web/src/platform-workbench      平台工作台
muyun-web/src/platform-admin-runtime 平台管理页、路由注册和工作区运行时
muyun-web/src/views                 平台自有管理页实现
muyun-web/src/app                   框架仓库自身的启动、登录和开发宿主装配
```

未来包名按前端职责命名，避免复用后端 Gradle 子项目名：

```text
@muyun/web-contracts
@muyun/web-core
@muyun/vue-ui-antdv
@muyun/dynamic-page-runtime
@muyun/platform-components
@muyun/platform-workbench
@muyun/platform-admin-runtime
```

首个对外运行时不会仓促把上述内部目录逐个冻结为 npm 包。当前以 `@ximatai/muyun-web-app` 交付面向管理型 App 的组合包：公开 Workbench、认证/HTTP/menu 基础原语、平台管理运行时和样式入口。完整模块运行器与写入会话经 `PlatformAdminOutlet` 交付；只读业务通过 `RecordReadView` 和 `ReadonlyRecordWorkspace` 接入，定制布局组合受支持的标准展示组件及解析器，不依赖内部模块编排。平台自有管理页随包交付；消费应用自己的业务页面、登录品牌和路由组合不进入包。

组合包按需公开轻量业务页面与标准展示组合所需的基础组件。业务 App 优先使用这些受控组件，避免直接依赖 Ant Design Vue；支持面以消费者入口及真实安装包契约为准，未公开的 adapter 组件仍属内部实现，不将源码目录整体冻结为长期承诺。

`AppWorkbenchShell` 是组合包提供的受控工作台壳层：它集中菜单、页签、锁定页签偏好和工作台内页面导航，但不拥有消费 App 的 Router。业务 App 将 Router 的 `currentRoute.fullPath` 作为 `location` 传入，并在 Shell 发出 `navigate` 请求时以自己的 `router.push` 或 `router.replace` 执行导航。这样标准工作台 URL 恢复与业务页面 host 始终经过同一条消费 App 路由链路，业务 App 不会因为平台组件直接写浏览器 history 而发生 URL 与 `RouterView` 不一致。

`AppWorkbenchShell` 与 `Workbench` 在账号入口左侧提供 `topbar-actions` 作用域插槽，向业务组件传入当前 `currentUser`。平台负责入口排列；业务 App 拥有组件、图标、样式、菜单、显隐和请求生命周期，可通过公开 `UiDropdown`、`UiIcon` 组合交互，通过 `useWorkbenchNavigation` 进入标准页签导航。该扩展属于消费 App 的代码装配，不进入动态页面元数据或平台管理页注册。接入示例见[顶栏业务入口](../../muyun-web/examples/business-web/README.md#工作台顶栏业务入口)。

消费 App 可通过 `loadMenus` 提供带身份上下文的菜单读取；Shell 的 `refreshMenus` 仅更新导航树，保留已打开页签及编辑状态。`openMenu` 与侧栏点击共用打开方式和菜单身份，页面扩展不自行拼装业务 URL。

## 能力分层

### web-contracts

承载前端公共类型和平台语义词汇。这里可以表达 `moduleAlias`、`metadataAlias`、`actionCode`、字段、动作、动态页面描述、保存 envelope 等概念，但具体字段会随着后端平台接口进入建设后再收口。

### web-core

承载无 UI 的平台能力，例如：

```text
HTTP client
请求上下文
异常归一
消息机制
当前用户和租户上下文
权限判断
Query client 默认配置
traceId 和前端异常追踪
```

这层应独立于 Vue UI adapter，避免业务项目重复写 axios 封装、错误提示、token 处理和缓存失效。

### vue-ui-antdv

承载 MuYun UI 组件到 Ant Design Vue 的适配。业务项目使用 `UiInput`、`UiSelect`、`UiForm`、`UiTable` 等平台组件，不直接使用 Ant Design Vue 组件。组件由 `@muyun/vue-ui-antdv` 包名表达 MuYun 归属，导出名表达组件职责。

基础组件可以保持轻量，但不能把 Ant Design Vue 的完整 props 原样暴露成 MuYun 公共 API，也不能通过 Vue attribute fallthrough 隐式透传未知属性。`class`、`style` 是允许的外观挂点；跨业务确有需要的浏览器标准属性和可访问性属性必须显式进入组件契约。

adapter 内部优先使用 Ant Design Vue 的成熟承载能力，而不是重新实现浮层定位、菜单键盘导航、模态焦点管理、遮罩和关闭生命周期。当前 `UiDropdown` 封装 `Dropdown + Menu`，`UiModal` 封装受控 `Modal`，`UiSidePanel` 封装上下文 `Drawer`；业务或平台组件只消费它们的 MuYun 语义，不直接依赖 Ant Design Vue。

### dynamic-page-runtime

承载 descriptor 驱动的标准模块运行器。它负责把后端 descriptor、动作、字段、列表、表单和页面上下文转换成 MuYun 组件组合；静态模块声明和动态元数据模块共用此运行器及“列表 + 抽屉”的标准交互。`dynamic-module-host` 是既有菜单和页签 descriptor 的兼容标识，不代表存在动态专用的页面内核。

dynamic-page-runtime 不直接依赖 Ant Design Vue；它依赖 MuYun 契约、web-core 能力和 MuYun 组件。

### platform-components

承载跨业务复用的平台业务组件。这里不是所有业务组件的收容所，只接纳语义稳定、跨项目复用、依赖平台标准能力的组件，例如引用选择、附件面板、导入导出、审批动作区、查询表格和子表。

项目私有组件仍留在业务项目内。

### platform-workbench

承载平台工作台，包括布局、菜单、登录态入口、租户切换入口、全局错误出口和路由框架。它面向平台应用和业务应用提供统一承载形态。

登录页本身不是唯一的 Workbench 视觉实现。平台应提供认证会话、认证失效、强制改密与错误归一等可复用内核，并可提供默认登录页；业务 App 可以复用默认页，也可以按自身品牌实现登录 UI。自定义页面仍必须消费平台认证 client，不复制登录协议、token/session 存储或认证错误策略。

### platform-admin-runtime

承载平台自有的应用、模块、元数据、IAM 等管理页，以及它们的静态路由注册、工作区视图和上下文契约。它是管理型 App 的默认平台交付，不是业务 App 页面收容层。业务 App 通过显式路由挂接自身页面；平台管理菜单通过后端声明的 `route + moduleAlias` 命中本运行时，仍复用模块权限、上下文和标准模块运行器。

## 交付准备度

当前前端平台交付面已具备管理型 App 的基础承载能力。静态模块与动态模块共享标准页面宿主；动态管理页已有已发布页面编排驱动的主子记录读写闭环，具体交付范围以 configuration/page 专题与契约测试为准：

| 方向                 | 当前状态                                                                                                                                                                            | 后续触发                                                                                            |
| -------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------- |
| Workbench            | 登录、token 保存、session/menu 启动、菜单页签、URL 恢复、mock client、后端模式构建已有测试或构建覆盖。                                                                              | 进入全局通知、租户切换、用户偏好或生产级登录安全时，再补真实 UI 出口和会话治理。                    |
| 页面交付后端契约     | `page/delivery` 后端接口已形成阶段契约，覆盖 bootstrap、查询、保存、附件、查重、引用、导航和偏好；接口细节以 [页面交付 Web API](../platform/topics/page/delivery/WEB_API.md) 为准。 | 已有消费链路通过 `web-contracts` 和 `web-core` 接入；后续按场景补齐尚未交付的页面能力。             |
| UI adapter           | `vue-ui-antdv` 已提供表单、输入、选择、菜单、页签、表格、空态、错误态等基础组件，并通过边界检查限制 Ant Design Vue 直接外泄。                                                       | 出现真实页面字段、表格、动作区或布局需求时，按 MuYun 组件语义扩展，不透传 Ant Design Vue 完整 API。 |
| dynamic-page-runtime | 标准模块宿主承载列表、树、详情与编辑会话；动态管理页消费已发布编排，支持主子记录查询、保存与版本冲突处理。                                                                          | 继续验证来源无关的页面契约与受控扩展，按场景补齐局部错误和其他交付能力。                            |
| platform-components  | 已沉淀查询列表、记录表单与详情、引用选择和工作区等平台组件，标准宿主与平台管理页共同消费。                                                                                          | 引用选择、附件面板、导入导出、审批动作区等至少出现稳定跨项目复用语义后再进入。                      |
| 业务示例             | `examples/business-web` 验证业务项目可通过本地 alias 消费平台包，且不直接依赖 Ant Design Vue。                                                                                      | 平台包正式拆分或业务团队开始独立仓库接入时，补私有 npm 发布和迁移说明。                             |

动态页面编排、字段编辑和保存校验已有阶段交付；其余页面能力按真实业务场景补齐配置、运行态与交互契约，不把底层接口存在等同于完整交付。

`RecordQueryListSurface` 是列表页面的纯展示骨架，统一承载标题、同一行的操作与快速查询、表格和页脚。`RecordQueryListPanel` 保留查询、权限、动作和分页生命周期；页面配置草稿预览只传入已编译 descriptor、示例记录和编辑插槽，不构造模块运行上下文，也不执行业务请求或动作。

## 前端技术债

| 问题                                  | 当前口径                                                                                                                                                                                          | 回收条件                                                                                                                                                                                                   |
| ------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `RecordPicker` 的候选加载仍是阶段实现 | 当前组件用于支撑静态组织父级选择和轻量记录选择；tree 模式优先使用树能力，无树能力时降级 CRUD 列表。但它还不是最终引用候选组件，不承诺完整分页、远程搜索、标题解析、投影回填或页面上下文查询语义。 | 进入动态页面引用字段、跨模块静态引用选择或通用候选选择器建设时，从 `web-core` 沉淀引用候选 client，并复用页面交付的 `/{moduleAlias}/references/{fieldName}/resolve` 语义，避免在组件内固化分页和查询协议。 |

## 业务项目接入示例

当前仓库内提供业务项目接入示例：

```text
muyun-web/examples/business-web
```

它模拟业务团队在独立仓库中消费平台成果。示例和真实管理型 App 当前都只依赖公开组合包 `@ximatai/muyun-web-app`；消费者验证会从刚构建的 tarball 安装该包，不能依赖仓库源码 alias 或 registry 中的同版本缓存。

未来若按职责拆出内部 npm 包，以下目录和包名只是平台内部候选边界，不构成当前业务接入路径。业务项目不要直接依赖它们：

```text
@muyun/web-contracts
@muyun/web-core
@muyun/vue-ui-antdv
@muyun/dynamic-page-runtime
@muyun/platform-components
@muyun/platform-workbench
```

## 协作模式

平台团队负责：

```text
平台契约
无 UI 基础能力
UI adapter
动态页面运行器
跨业务平台组件
平台 workbench
文档、示例、playground 和迁移说明
```

业务团队负责：

```text
业务页面
业务专属组件
业务路由组合
业务项目配置
对平台缺口的反馈和上升申请
```

上升为平台能力的判断标准：

1. 是否跨多个业务项目复用。
2. 是否依赖平台标准能力。
3. 是否能降低业务项目接入成本。
4. 是否有稳定语义和维护责任人。
5. 是否适合通过文档和类型声明给下游使用。

## 前后端语义

前端不复制后端模块边界，但共享平台业务语义。涉及双方共有的概念时，应优先沿用后端已经稳定的命名，例如：

```text
applicationAlias
moduleAlias
metadataAlias
relationAlias
actionCode
fieldName
record
values
children
attachments
originContext
uiConfigId
```

这些语义会在具体平台业务接口建设时进一步固化到 `web-contracts` 和 `web-core` 中。

## 边界约束

当前骨架保留一个最小工程约束：除 `src/vue-ui-antdv` 外，不允许源码直接 import `ant-design-vue`。

```bash
cd muyun-web
npm run check:boundaries
```

后续正式拆包时，该约束应升级为 ESLint/CI 规则。

当前同时提供轻量 ESLint 与 Prettier 配置，用于保障基础代码质量和格式一致。规则保持克制，后续只在确有协作收益时逐步收紧。

`check:boundaries` 除限制 Ant Design Vue 的 import/template 外，也要求所有 `Ui*` adapter 组件关闭 Vue attribute fallthrough。新增基础组件时，必须先声明可支持的 MuYun props、事件与 slots，避免未知 UI 库属性成为事实契约。

## 当前非目标

首期不建设：

1. 完整低代码设计器。
2. 多 UI 库并行 adapter。
3. 任意 BPMN 或自由脚本流程设计器；现有工作流语义图编排与人机共享草稿按工作流专题交付。
4. 完整插件市场。
5. 完整动态页面交付闭环（FORM/DETAIL、查重、附件、导入和工作流动作）。

当前重点是收敛标准模块宿主、页面编排和配置发布的一致性，并验证管理型 App 的接入成本。已交付的主子记录闭环继续复用统一运行器，剩余页面语义按真实业务场景逐步闭合。

## 验证命令

前端统一使用 Vitest。纯 TypeScript 的状态模型、契约、client 和数据转换测试位于 `tests/` 的镜像目录中，使用 `*.test.ts` 并运行在 Node 环境；Vue SFC、DOM 和交互测试使用 `*.component.test.ts`，运行在 jsdom 与 Vue Test Utils 环境；真实布局、鼠标命中和动效使用 `*.browser.test.ts`，运行在 Chromium。项目边界由 Vitest 配置维护，日常可以一次选择多个项目。

```bash
cd muyun-web
npm ci
# 日常：按实际改动路径过滤逻辑与组件测试，按需补类型、lint 和格式检查
npm run test:local -- tests/platform-components/recordPickerModel.test.ts
npm run typecheck
# 布局、命中或动效风险：补对应浏览器测试
npm run test:browser -- tests/platform-components/ReferencePicker.browser.test.ts
# 公共能力：覆盖调用方；完整验收无需先重复跑各项目
npm run check
# 涉及导出、声明、依赖或分发：增加真实安装包消费者验证
npm run verify:consumer
```

`test:unit`、`test:component` 可单独选择项目，追加路径或 `-t` 过滤用例；无匹配测试会失败。
`check` 保留版本检查、lint、格式、全部测试（含浏览器）、类型和构建。
各阶段输出开始、结束与耗时，超过 30 秒输出当前运行阶段。
机器至少有 12 个可用逻辑核和 24 GiB 内存时，版本检查通过后可并行执行 lint、格式检查和 build。
同组全部退出且成功后再运行测试，失败时列出未运行的阶段。可用 `MUYUN_CHECK_PARALLEL=0` 恢复串行。
本地变更选择、并发预算和报告对比见[测试反馈与性能](../TEST_PERFORMANCE.md)。
消费者准备的复用与强制冷验证见[消费者接入](LOCAL_CONSUMER.md#消费者准备复用)。

测试 npm 入口生成原生 JSON 报告至 ignored 的 `test-results/verification/run-*`，浏览器截图位于 `test-results/browser`。
报告目录不可用时降级为默认控制台输出，仍执行测试并保留退出结果。失败时提示定向复验命令，不自动重试；
`check` 同时列出未执行阶段，修复后按风险补验。

JSON 中的文件执行窗口不含模块导入或环境准备，不应拿它替代完整启动耗时。
组件测试优化应按相同 worker 数与路径对照 import/transform 耗时，避免加载已被 mock 的无关协作者；保持交互断言和真实接入契约。

后端仍使用仓库默认验证：

```bash
./gradlew verifyAll
```
