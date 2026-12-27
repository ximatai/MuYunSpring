# 前端本地消费者验证

只读聚合、具名业务视图与展示组件支持清单见[只读业务投影与同源多入口](READONLY_BUSINESS_VIEWS.md)。普通投影优先使用公开读取工作区，定制展示再组合标准组件，不依赖内部模块运行器。

MuYunSpring 前端提供两条本机接入路径：日常联调使用链接后的生成包，交付验证安装 tarball。两者都只消费公开包，不为业务 App 配置 `src/` 内部 alias；这样既保留快速反馈，也不让本机开发绕过 `exports`、声明文件、样式或 peer dependencies 契约。

当前首个应用交付包是 `@ximatai/muyun-web-app`。它交付 Workbench 壳、菜单/页签导航、标准模块运行器、平台 HTTP/session/menu client、平台业务组件，以及可直接打开的平台管理页；业务应用仍自行拥有业务页面和路由组合。

该包的 CSS 以显式子路径 `@ximatai/muyun-web-app/style.css` 交付。消费者必须在自己的入口导入它；包的 JavaScript 入口不隐式注入样式。这是未来 npm、SSR、按需构建和多应用共存时可审计的依赖契约。

## 非 UI 记录读取与测试

记录读取会话可通过 `@ximatai/muyun-web-app/record-read` 独立消费。该子路径只提供
`useRecordReadSession`、`resolveRecordReadEntry` 及其类型，不加载 UI、样式或工作台注册；
仍需 Vue peer dependency，不承诺整个 SDK 根入口可在 Node 或 SSR 中加载。

```ts
import { effectScope } from 'vue';
import { useRecordReadSession, type RecordReadView } from '@ximatai/muyun-web-app/record-read';

declare const view: RecordReadView;
const scope = effectScope();
const session = scope.run(() => useRecordReadSession({ view }));
// view 是应用提供的 RecordReadView；测试结束后释放请求和 watcher。
scope.stop();
```

纯逻辑测试使用 Vitest 的 Node 环境和 Vue `effectScope`，组件交互测试使用 jsdom；
身份、租户或授权范围变化时更新 `scopeKey`，后端仍独立鉴权。不得通过截取发布包片段、
执行内部打包代码或导入未公开的 `dist` 文件复用实现。消费者验证会在隔离安装的 tarball 上
以原生 Node 导入该子路径并验证基本读取和作用域释放；身份切换及迟到响应由源码会话测试覆盖。

## 交付验证：tarball

框架仓库内的 `examples/business-web` 是真实消费者：它只依赖 npm 上的公开包与 peer dependencies。执行以下命令会先构建当前源码的 tarball，再临时安装这个 tarball 并构建示例；不会修改示例的 `package.json` 或 lockfile。

```bash
npm ci --prefix muyun-web
npm run verify:consumer --prefix muyun-web
```

消费包包含页面增强与工作区贡献的导入期注册；打包清单须保留这些 JavaScript 副作用，不能仅将 CSS 标记为有副作用。消费者契约会实际挂载角色范围导航和用户在线状态单元格，校验这些默认能力在宿主二次构建后仍可用。

tarball 会生成在仓库的 `build/consumer-npm/`。消费者仓库不得提交本机路径或 tarball 本身。

### 消费者准备复用

`npm run prepare:consumer --prefix muyun-web` 只准备安装包及消费者依赖。
`npm run verify:consumer --prefix muyun-web` 自动准备并执行契约；每次都重新解包真实 tarball，
刷新独立消费者示例、执行类型检查、示例构建、契约包构建和消费者测试，不缓存验证通过的结果。
发布使用的 staging 目录保持为 `build/consumer-npm/staging/web-app`。

准备状态存放于 ignored 的 `build/consumer-verification/`。包缓存按源码、公共资源、构建脚本、
根配置、前端 manifest/lockfile、已安装工具信息、统一版本及相关环境变量的内容摘要失效；
命中时同时校验 staging 与 tarball 的内容摘要。消费者依赖按示例 manifest/lockfile、npm 配置及
Node/npm/平台信息复用，安装失败不写入完成标记。准备前后检测输入变化，验证结束再次检查源码状态。
平台源码变化会重建包，但无需重装未变的消费者依赖；示例和契约每次从当前文件刷新。

怀疑本地依赖被手工修改或需要冷准备验收时使用 `npm run verify:consumer --prefix muyun-web -- --fresh`，
强制重新打包和 `npm ci`。依赖缓存不承诺检测 `node_modules` 中任意手工篡改，
不要直接编辑缓存依赖；完整安装目录丢失或安装锁摘要改变会自动重装。
同一工作区的准备与验证互斥；不要同时运行 `pack:consumer`。异常中断后先确认锁记录的进程已退出再移除 lock。
这些命令会显示阶段耗时及运行中提示，长阶段仍有进度时无需中断重跑。

## 日常联调：链接生成包

应用与框架在本机同时开发时，先在框架仓库生成一次包，再到业务 App 执行链接：

```bash
npm run pack:consumer --prefix muyun-web
cd <business-app>
npm link <muyun-spring-repository>/build/consumer-npm/staging/web-app
```

之后每次修改平台前端源码，只需再次运行 `npm run pack:consumer --prefix muyun-web`；链接保持不变。生成包目录会被整体替换，因此业务 App 必须用 `vite --force` 重启或重新优化依赖，避免继续使用旧的预构建缓存。联调结束后，在业务 App 执行 `npm unlink @ximatai/muyun-web-app`，再执行 `npm install` 回到 npm 中声明的正式版本。

消费者最小接入顺序：

1. 安装公开包与 `vue`；npm 会按公开包声明解析运行所需的 peer dependencies。业务代码不直接导入 `ant-design-vue` 或 `@ant-design/icons-vue`。
2. 在应用入口导入 `@ximatai/muyun-web-app/style.css`。
3. 配置平台 HTTP/session/menu client、当前用户上下文和 Workbench navigation；平台管理页通过 `PlatformAdminOutlet` 承载，业务 route 由 App 显式处理。
4. 构建 App；发布前以 tarball 重复该步骤，不能只用符号链接验证。

管理型 App 的根组件应在同一处完成上下文装配：`configureModuleContext` /
`provideModuleContextConfig` 提供 HTTP factory，`provideCurrentUserContext` 提供当前用户，
`provideWorkbenchNavigation` 连接 App 自己的页签状态。`PlatformAdminOutlet` 只消费这些
公开契约，不依赖框架仓库的 `src/app` 宿主实现。

正式 npm 发布后，本地 tarball 消费者验证仍保留，并作为发布前检查。

## 标准账号菜单与业务扩展

`AppWorkbenchShell` 注入一次 `accountContext` 后，平台统一提供语言、皮肤、密码、个人资料、个人访问密钥和退出入口，以及对应标准弹窗。当前用户取自 `startup.session.currentUser`；`accountContext` 提供宿主 HTTP 与当前交互会话 token，须随会话变化响应式更新。宿主仍拥有会话撤销、清理和路由跳转，在 `logout` 事件中完成；事件区分 `requested` 与 `passwordChanged`，后者必须执行会话恢复，不受可选菜单隐藏和业务前置检查阻止。

```vue
<AppWorkbenchShell
  v-model:skin-id="skinId"
  :startup="startup"
  :location="route.fullPath"
  :account-context="{ http, token: session?.token }"
  :account-menu="{
    hiddenCommands: ['themeSkin'],
    contributions: [{ key: 'business.help', title: '业务帮助', group: 'account' }],
  }"
  :before-account-command="beforeAccountCommand"
  @logout="endSession"
  @user-command="handleBusinessCommand"
/>
```

使用平台默认认证存储的宿主可通过 `useEffectiveAuthToken()` 获得响应式 token；本页的 `saveAuthToken` / `clearAuthToken`、其他标签页变更以及窗口恢复焦点都会更新读取结果，组件卸载时释放监听。使用业务自有认证存储的宿主继续提供自己的响应式 token。

皮肤值连接宿主 `UiThemeProvider` 使用的 `uiThemeSkinById(skinId).theme`，平台处理选择、持久化及失败回退；宿主沿用既有偏好存储配置。离线或 mock 宿主可在 `accountContext` 设置 `preferencePersistence: 'local'`。`beforeAccountCommand({ key, currentUser })` 返回布尔值或 Promise，可阻止通话期间退出等业务操作；工作台自身先检查未保存页面，异步检查期间身份变化会使原动作失效。

`hiddenCommands` 仅引用稳定命令标识：`languageSettings`、`themeSkin`、`changePassword`、`profile`、`accessTokens`、`logout`。隐藏只收窄界面；Token 入口还受后端能力检查约束，打开时重新核验，不能通过追加项替换内置动作。业务项必须使用命名空间 key（如 `business.help`），可设置 `visible`、`disabled`、`danger`、`iconName` 和 `order`；同组按 order 稳定排序，`preferences` 组位于语言/皮肤之后，默认 `account` 组位于标准账号操作之后、退出之前。重复或无命名空间 key 会拒绝配置。身份信息头部由平台呈现，服务端独立鉴权。

使用浏览器 History 子路径部署时，将路由基址传给 `AppWorkbenchShell.workbenchBase`，例如 `/app/`，默认值为 `/`。标准详情链接生成和解析共用这个基址，`location` 和菜单路径仍为路由内路径。

需要自行编排页签的宿主可使用公开的 `WorkbenchAccountCenter` 包裹低层 `Workbench`，一次连接插槽的 `items` → `managedAccountMenuItems`、`select` → `userCommand`、`refresh` → `accountMenuOpen`，并处理 `logout` 与 `update:skinId`。账号功能与弹窗仍由平台维护，无需为每个新增功能重复接线。未提供 accountContext 的既有 `AppWorkbenchShell` 保留命令转发；低层 `Workbench.accountMenuItems` 仍兼容已有附加入口，推荐新接入采用标准账号宿主。

记录详情浏览器 `ModuleReferenceRecordDetailBrowser` 默认使用 `scope="tab"`。portal 抽屉必须位于提供 `UiSidePanelHost` 的 Vue 组件树中；标准 `Workbench` 默认插槽提供活动页签的宿主，通知和工作台动作共用的浏览器应挂在该插槽内，不能作为 Workbench 外的同级组件。Teleport 到内容区不能替代组件树的宿主关系。没有活动页签时，该插槽不会挂载，业务应先建立承载页签再调用组件门面。确需窗口级交互时显式声明 `scope="viewport"`，缺宿主不会自动扩大展示范围；`inline` 模式使用自身锚点，不要求 portal 宿主。

`await browserRef.openRecord(moduleAlias, recordId)` 与已绑定展示组件的共享 `browser.open()` 返回 `ReferenceRecordOpenResult`：`status: 'loaded'` 仅表示目标数据加载完成，不代表 DOM 可见或动画结束；`status: 'rejected'` 的 `reason` 区分 `missing-host`、`invalid-target`、`access-denied`、`busy`、`leave-blocked`、`superseded`、`not-found` 和 `load-failed`。缺宿主在数据请求前拒绝，异步离开确认及加载完成后再次核验。组件通过 `open-failed` 事件报告宿主诊断，适用于引用字段等不直接等待结果的入口；业务可将该事件接入提示或日志，不应把 Promise 正常完成当成打开成功。已绑定浏览器在展示组件卸载后也拒绝继续加载，重新挂载后可重试。独立调用 `createReferenceRecordDetailBrowser()` 且从未绑定展示组件时仅管理数据，不保证展示。

扩展动作抽屉通过标准 `openDrawer()` 接入，嵌套推移和关闭保护由平台维护。扩展抽屉存活及关闭动画期间固定详情布局，释放后再应用最新断点，避免业务草稿因布局切换重建。

自定义宿主在销毁页签或主动退出前调用 `confirmDiscardWorkspaceViewState(pageKeys, operation, language)`，仅返回 `true` 时继续操作。`operation` 支持 `close`（默认）、`refresh`、`logout`，分别呈现关闭、刷新和退出提示；`hasWorkspaceViewDiscardProtection(pageKeys)` 只同步查询当前保护状态，不能代替异步确认。

守卫只检查已经注册的状态，不会扫描组件或自动发现未保存内容：

- 标准页面经 `WorkbenchOutlet` 承载；已声明的工作视图经 `WorkspaceViewOutlet` 承载。`PlatformAdminOutlet` 与默认 App 的 `StaticRoutePageHost` 内部复用 `WorkbenchOutlet`，平台管理路由、静态页面与普通动态页采用相同注册链路。页面使用 `useWorkspaceViewUnsavedState(source, isDirty, isBusy)` 注册草稿和处理中状态，卸载时自动释放。自定义业务组件可放入 `WorkbenchOutlet` 的默认插槽，复用状态宿主并替换默认页面内容。
- `pageKeys` 必须与承载页面使用的 `tabKeyOf(descriptor)` 一致，保留实例标识；不能使用菜单 ID 或仅用路由代替。主动退出应传入所有仍挂载的页签，包括缓存中的非活动页签。
- 自定义工作台优先复用标准 Outlet。完全自行承载的业务组件若未通过平台宿主注册状态，须由业务宿主另行保护；不要假定调用平台守卫便覆盖了自有状态表。

例如，标准工作视图宿主退出前执行：

```ts
const allowed = await confirmDiscardWorkspaceViewState(
  mountedDescriptors.map(tabKeyOf),
  'logout',
  language,
);
if (allowed) await logout();
```

处理中的操作会阻止退出；草稿确认期间若开始处理操作，守卫会再次检查并阻止退出。确认丢弃不会清空页面状态，实际销毁由宿主执行。强制失效的登录会话仍应按安全恢复流程清理，不能被草稿确认阻止。

## 产品主题目录

从根包导入 `createWorkbenchTheme`，在应用根创建一次主题状态。无参使用平台四套皮肤和默认工程蓝。传入
`{ skins, defaultSkinId }` 时，`skins` 按声明顺序替换整份目录。需要保留的内置皮肤可用 `uiThemeSkinById`
取得并显式加入。每条皮肤提供稳定的 `id`、名称、描述和完整的 `UiTheme`，可选的
`titleKey` / `descriptionKey` 用于语言资源。空目录、空白或重复 ID、目录内缺少默认 ID 会在创建时抛错。

```vue
<UiThemeProvider :theme="workbenchTheme.activeSkin.theme" scope="global">
  <AppWorkbenchShell
    :startup="startup"
    :location="route.fullPath"
    :account-context="accountContext"
    :workbench-theme="workbenchTheme"
  />
</UiThemeProvider>
```

选择皮肤时，工作台更新同一份主题状态，根 Provider 随即更新页面和浮层。直接使用
`WorkbenchAccountCenter` 的宿主也传入 `workbench-theme`，并将 `workbenchTheme.activeSkin.theme.appearance`
传给低层 `Workbench` 的 `theme-appearance`。目录模式通过这份状态读取当前皮肤。现有宿主仍可直接
使用四个内置 ID 的 `v-model:skin-id`。

账户偏好仍以 `workbench.theme-skin` 保存稳定的字符串 ID。未配置租户主题时，沿用产品目录和设备缓存。
选色立即生效，账户保存成功后才确认该选择。保存失败或切换会话时回退尚未确认的选择。

接入租户主题时，在登录后用带认证的 HTTP client 请求 `GET /iam.auth/workbench-theme`，并将结果填入
`startup.session.workbenchThemePolicy`。该字段由 `AppWorkbenchShell` 交给标准账户中心。直接使用账户中心的
宿主可传入 `tenant-theme-policy`，并用 `provideWorkbenchTheme(() => workbenchTheme)` 向租户管理子树提供
基础目录。租户配置所用的产品 ID 由 1–64 个 ASCII 字母、数字、点、连字符或下划线组成，首字符为字母或数字。
其他非空 ID 可在产品目录中使用，租户管理员可预览这些皮肤。租户策略的候选和默认主题均从符合格式的皮肤中选取。

切换会话时，宿主应在认证启动数据就绪后替换 `startup.session` 快照。工作台等待新快照期间回到产品配色。
策略请求临时失败时传入 `startup.session.workbenchThemePolicyUnavailable: true`，标准账户中心暂停选色及主题偏好写入。旧接口的 404 和无配置仍沿用产品主题。
账户切换、同账户换令牌和工作台卸载均结束旧主题会话。宿主即使保留根 `UiThemeProvider`，也会恢复产品配色。
直接装配账户中心时，更新认证上下文后应提供新会话的策略快照，或清空旧策略。

选择顺序为有效的账户偏好、有效的租户默认、可用的产品默认、目录中首个允许主题。下架主题不会覆写已存偏好。
当旧策略引用的主题全部下架时，账户菜单会说明原因并恢复完整产品目录。本地模式使用
`accountContext.preferencePersistence: 'local'`。启用租户主题时，本地选色按认证租户和账户保存；未配置时沿用
原设备偏好。完整配色与装配见 [产品主题消费示例](../../muyun-web/examples/business-web/src/ProductThemeWorkbenchExample.vue)。

## 同一模块的自定义菜单页面

宿主在代码菜单中使用 `@PlatformMenu(route = "/app/todo")`，或在菜单配置 API 中填写同一个 `route`。同模块保留一条空 `route` 的菜单即可独立打开标准管理页。宿主直接消费 `/platform.menu/mine`，通过 `AppWorkbenchShell` 的 `resolveOptions.businessMenuRoutes` 传入精确的路径与模块映射，例如 `{ '/app/todo': 'demo.todo_item' }`。页面注册和渲染使用同一份目录，只有描述符的 `target.route` 和 `target.moduleAlias` 都与目录项匹配时才装载该组件。

宿主自行初始化页签时，给 `findFirstNavigationMenu(menus, resolveOptions)` 与 `createMenuTab(menu, target, resolveOptions)` 传入同一份配置。固定路由覆盖要求精确登记，`businessRoutePrefixes` 仍适用于既有原生路由。

每条自定义菜单使用独立的页签。工作台生成的分享地址携带 `menu`，按当前可见菜单校验路径、模块和入口标识，并从菜单记录读取入口参数。裸路径在恰好一个可见入口匹配时可以直接打开。宿主分配路径时须避开平台保留路径和已有模块标准地址。工作台路由匹配不会替代服务端模块动作和数据权限。

## 自有壳的外部登录与个人绑定

根包公开 `useExternalLoginHost`、`ExternalLoginHostOptions`、`ExternalLoginHost`、
`CurrentUserProfileDialog`、`ExternalIdentityBindings` 和 `ExternalProvisioningConfirmation`。宿主继续使用现有的
`LoginView`、`createExternalLoginClient`、`createLoginContextClient`；无需读取私有路径、
复制 state/browserProof 或操作事务 sessionStorage。standalone App 也使用同一宿主入口。

下面片段假定宿主已有 `router`、匿名 HTTP client `http`、`session`、`authClient`、
`loginContextClient` 与 `acceptLogin`。`acceptLogin` 与密码登录共用，负责保存平台会话并加载工作台。

```vue
<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useExternalLoginHost, createExternalLoginClient, LoginView,
  ExternalIdentityBindings, ExternalProvisioningConfirmation } from '@ximatai/muyun-web-app';
const ready = ref(false), client = createExternalLoginClient(http);
const { completeReturn, error, completing, confirmation, confirming, confirmProvisioning, cancelProvisioning } = useExternalLoginHost({
  client, router, signedIn: () => Boolean(session.value),
  onAuthenticated: acceptLogin,
});
onMounted(async () => {
  if (!(await completeReturn())) await restoreOrdinarySession();
  ready.value = true;
});
</script>
<template>
  <ExternalProvisioningConfirmation v-if="ready && confirmation" :confirmation="confirmation"
    :busy="confirming" :error="error" @confirm="confirmProvisioning" @cancel="cancelProvisioning" />
  <LoginView v-else-if="ready && !session" :auth-client="authClient"
    :login-context-client="loginContextClient" :external-login-client="client"
    :loading="completing" :error="error" @authenticated="acceptLogin" />
  <ExternalIdentityBindings v-if="ready && session" :client="client" :token="session.token" />
</template>
```

应在恢复普通会话前调用 `completeReturn()`，并在完成前暂缓渲染登录表单，让清理后的租户地址
决定表单的租户锁定。返回 `true` 表示已交接登录结果、等待开户确认或已有待展示的未登录失败；返回 `false`
表示继续宿主原有会话恢复流程（包括绑定成功）。`error`、`completing` 是只读响应式状态；
未登录失败交给 `LoginView.error` 展示，已登录失败和绑定成功使用平台反馈。
AUTO 返回的 `confirmation` 是服务端只读资料，宿主使用公开确认组件或自有视图展示，调用
`confirmProvisioning()` 后仍通过 `onAuthenticated` 交接会话；`confirming` 防止重复提交和请求期间取消。
`cancelProvisioning()` 丢弃当前确认凭证，返回登录页；刷新后须重新扫码。REVIEW 待审或拒绝通过
`error` 提示，不交接业务会话。
`callbackPath` 默认 `/`，可指定已注册的宿主回调路由（相对于 Router base），并与后端 redirect URI 对齐。
重复并发调用会合并；事务在请求前消费，地址以 Router replace 清除厂商参数和 hash，保留发起登录
的锁定租户。刷新或旧回调重放不会重试已消费事务；网络失败后需重新发起授权。
凭证只在请求体中提交，不进入 URL，宿主自行负责会话持久化，不应把 token 写入导航参数。

`LoginView` 在锁定租户且登录上下文提供外部方式时显示按钮，传入同一个 client 后自动保存事务、
跳转或展示 WeLink 二维码。个人信息可直接使用 `CurrentUserProfileDialog` 的
`externalLoginClient` / `authToken` 属性；自有个人中心也可单独使用 `ExternalIdentityBindings`
的 `client` / `token` 属性，复用列表、绑定、解绑确认与二维码。二维码展示由这些组件内部管理，
无需额外公开厂商 SDK 协作者。绑定组件应在会话交接后挂载，或在 token 改变时重建。

## 顶栏业务扩展

业务 App 可在 `AppWorkbenchShell` 的 `#topbar-actions="{ currentUser }"` 插槽中放入自己的 Vue 组件，入口位于账号菜单左侧；同一插槽支持多个组件，未接入时不占位。图标、样式、下拉菜单、显隐与业务请求由 App 控制，可复用公开的 `UiButton`、`UiDropdown` 和 `UiIcon`；打开业务页使用 `useWorkbenchNavigation()`，沿用工作台页签导航。

完整接入片段与组件见[顶栏业务入口示例](../../muyun-web/examples/business-web/README.md#工作台顶栏业务入口)。框架宿主中的演示图标仅在开发环境显示，业务 App 通过插槽自行装配；界面显隐不替代服务端授权。

## 自定义业务页的执行租户选择

从 `@ximatai/muyun-web-app` 导入 `useTenantScope`，传入当前身份与未绑定执行租户的宿主 HTTP
客户端。租户必填的自定义页面使用返回的 `session` 发起业务请求，按需用 `TenantScopeExplorer`
显示平台租户选择。完整示例见 [TenantScopedOverviewExample.vue](../../muyun-web/examples/business-web/src/views/TenantScopedOverviewExample.vue)。

```ts
const { explorer, session } = useTenantScope({
  currentUser: () => props.currentUser,
  http: () => props.http,
  preferenceKey: 'business.overview',
});
```

```vue
<TenantScopeExplorer
  v-if="explorer"
  :key="explorer.key"
  v-bind="explorer.props"
  v-on="explorer.on"
/>
```

- 普通租户身份固定使用其 `tenantId`。系统身份通过 IAM 授权引用目录选择。身份缺失、普通身份缺少
  租户或系统身份尚未选定时，`session` 为空，业务请求等待有效作用域。选择器客户端仅用于读取授权目录。
- 首次成功的未筛选结果可恢复同账号、同页面的浏览器标签页偏好，且所选租户必须出现在新候选中。
  未恢复偏好时，仅在完整载入后确认恰好一项才自动选择。搜索和候选加载失败均不触发自动
  选择。系统身份可清空选择；清空后同一目录的刷新不自动重选。可选的 `blocked` 在编辑或提交期间
  禁止交互切换。候选加载失败保留已选范围，业务请求失败由页面呈现并在同一范围重试。
- `session.http` 固定发送该会话的 `X-MuYun-Tenant-Id`。租户、身份、宿主客户端或可选
  `contextKey` 变化以及页面卸载时，旧会话的 `signal` 会取消，旧客户端拒绝新请求。
  已发请求收到取消信号，传输层迟到的结果或错误会以取消结束。已经打开的响应流会终止读取并取消
  上游。业务页面观察 `session` 替换以清理
  已展示数据、更新缓存键或重建业务子视图，提交异步结果前可检查捕获会话的 `signal`。调用方可另传
  请求级取消信号处理同一范围内的刷新或筛选。
- 身份或宿主上下文变化会替换候选目录，旧目录的选择事件失效。身份和上下文的失效优先于编辑门禁。
  使用 `ManagementExplorerColumn` 折叠时，将列放在 `ManagementWorkspace` 内并设置
  `collapsible`，工作区的 `explorerCount` 与实际显示列数一致。

业务接口仍须执行动作授权、有效租户校验和领域范围约束。请求取消不会回滚服务端已经提交的操作。
安装包消费者验证覆盖示例的 Vue 类型、独立构建和组件交互。

## 自定义业务页的搜索与导航面板

根包公开 `UiSearchInput` 和 `RecordExplorerPanel`，复用标准页面内部组件。
`UiSearchInput` 使用 `v-model:value`；按钮或 Enter 触发 `search(value, 'input')`，
清空按钮或 Escape 清空值并触发 `search('', 'clear')`。`searchIconOnly` 只改变搜索按钮呈现。
`RecordExplorerPanel` 接收 `title`、`v-model:searchKeyword`、`refreshDisabled`，通过 `refresh`
交接刷新；搜索默认折叠，有关键字时自动展开，收起搜索会清空关键字。正文与底部分别使用
默认和 `footer` 插槽。业务仍负责筛选与数据请求；无需直接使用 Ant Design Vue API。
两组件样式均通过上述 `style.css` 显式导入。

## 自定义业务表单的图标字段

```vue
<script setup lang="ts">
import { computed, ref } from 'vue';
import { UiIconPicker, businessIconOptions, useLanguageContext, type UiIconName } from '@ximatai/muyun-web-app';

const icon = ref<UiIconName | null>(null);
const language = useLanguageContext();
const options = computed(() => businessIconOptions(language));
</script>

<template>
  <UiIconPicker v-model="icon" label="分类图标" :options="options" />
</template>
```

`null` 表示未设置图标。需要恢复默认值时，传入 `default-option`，例如 `{ name: 'app', label: '继承默认图标' }`。
该选项会写入 `null`，省略其 `name` 时以纯文本呈现。省略整个选项时，表单从空值开始且面板只提供图标选项。
`disabled` 关闭交互并移出键盘焦点顺序，`readonly` 保留可聚焦的当前值展示。业务可传入自己的图标子集，
也可用 `businessIconNames` 读取共享稳定标识。样式沿用根包的 `style.css`。

## 临时业务提醒

使用 `AppWorkbenchShell` 时，将当前身份的 `notifications`、`liveNotifications`、`executeAction` 和 `dismiss` 传入
`businessNotifications`。两个通知集合由 `createBusinessNotificationSession` 的 `onChange` 提供，连接时将同一实例传给
`connectAppRealtime`。换账号、租户或会话时重建通知会话，并更新 `notificationScopeKey`。工作台为实时到达显示卡片，
在顶栏为当前会话保留即时提醒，也允许用户从持久化事项的所属板块找回条目。重连恢复的快照同步到可查找的集合。
工作台优先显示有效的业务发生时间 `occurredAt`，否则使用当前会话首次在线接收时记录的 `receivedAt`。
直接传入通知集合的宿主也可以继续省略时间字段，工作台首次看到条目进入 `liveNotifications` 时会记录接收时间。
只有恢复快照且缺少业务发生时间的条目省略时间。两处时间都使用账号时区，完整时间提示说明来源。

标准列表型小铃铛来源可以由业务后端声明。将当前会话使用的宿主 HTTP 客户端传给
`AppWorkbenchShell.notificationConfigurationHttp`，工作台会从生效配置装配这类板块。
需要自定义 Vue 交互时继续传入 `notificationSections`。同一标识优先使用宿主已安装的板块。
后端声明与权限契约见[后端声明标准列表](../platform/MESSAGE_NOTIFICATION_SYSTEM.md#后端声明标准列表)。

独立使用公开 `BusinessNotificationPanel` 的宿主可以继续传入 `notifications`、`executeAction` 和可选附件槽，
并用 `@dismiss` 同步删除会话条目。动作成功后是否移除由 `dismissOnSuccess` 声明，取消或失败返回 `false`。
需要确认时使用公开 `confirmAction({ title: '确认操作', layer: 'notification' })` 将确认层置于卡片之上。
完整会话契约见[实时业务提醒接入](../platform/BUSINESS_NOTIFICATION_BACKEND_INTEGRATION.md#本次页面内的临时提醒)。

## 宿主请求与认证恢复

标准模块、角色范围导航和用户在线状态共用宿主注入的 HTTP factory。辅助模块 API 通过
`useModuleHttpClient()` 取得所属页面的客户端，不自行创建第二套连接配置；页面会话提供的
`ModuleHttpProvider` 优先于应用默认配置。用户在线状态按该客户端隔离批次与缓存，实时事件仅刷新
该 store 已观察的用户；观察集合在首次请求前建立，随 store 一起释放。页面最后一个观察者释放后
取消订阅，已释放页面的晚返回不进入新页面缓存。

默认 factory 可直接使用公开的 `createBackendHttpClient`，保留当前登录令牌、语言、流式请求和
已提交数据变化分发。其 API 地址、备用开发令牌及 credentials 由宿主构建配置。宿主需要运行时
地址、自定义认证头或传输策略时，可注入自己的 factory，内置辅助能力沿用同一客户端。

消费应用使用默认客户端时，应通过公开的 `configureAuthenticationRecovery(handler)` 配置认证失效
处理；回调收到错误和该请求实际使用的令牌，宿主应据此识别旧会话的晚返回，并决定是否恢复登录。
返回 `true` 表示已全局处理；传入 `undefined` 解除处理器。匿名客户端不触发认证恢复。自定义
`createHttpClient` 的宿主可直接使用其 `onAuthenticationRequired`，模块与辅助 API 共用该策略。
实时连接仍由宿主通过 `connectAppRealtime` 显式传入连接参数并管理生命周期。
