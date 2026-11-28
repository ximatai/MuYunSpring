# 工作流工作台 Web API

工作台读接口由 `iam.workflow_workbench` 统一授权。租户账号须登录并开通 IAM 应用，无需工作流治理角色。系统账号携带有效业务租户头时按该租户分区读取。

新客户端使用 `/iam.workflow_workbench` 根路径。原 `/workflow/runtime/workbench` 下的查询、分页、统计和模块目录路径使用相同的工作台授权。

## 卡片查询

| 方法   | URL                                            | 功能                           |
| ------ | ---------------------------------------------- | ------------------------------ |
| `POST` | `/iam.workflow_workbench/todo/query`       | 查询当前用户待办卡片。         |
| `POST` | `/iam.workflow_workbench/done/query`       | 查询当前用户已办卡片。         |
| `POST` | `/iam.workflow_workbench/notice/query`     | 查询当前用户知会卡片。         |
| `POST` | `/iam.workflow_workbench/tracking/query`   | 查询当前用户发起跟踪卡片。     |
| `POST` | `/iam.workflow_workbench/delegation/query` | 查询当前用户委托责任视角卡片。 |

兼容入口 `POST /iam.workflow_workbench/query` 返回当前用户的首批待办。请求使用当前用户作为操作者。`operatorId` 字段即使出现在请求模型中，当前 controller 也不会用它覆盖当前用户。

## 统计

| 方法   | URL                                         | 功能                          |
| ------ | ------------------------------------------- | ----------------------------- |
| `POST` | `/iam.workflow_workbench/{board}/stats` | 查询指定工作台 board 的统计。 |

当前约定使用的 board 包括 `tracking`、`todo`、`done`、`notice`、`delegation`。

## 查询字段

工作台请求可携带分页、筛选和排序：

| 字段                                        | 说明                                       |
| ------------------------------------------- | ------------------------------------------ |
| `page`                                      | 分页参数。                                 |
| `moduleAlias`                               | 按业务模块筛选。                           |
| `recordId`                                  | 按业务记录筛选。                           |
| `definitionId`                              | 按工作流定义筛选。                         |
| `workflowVersionId` / `definitionVersionId` | 按工作流版本筛选。                         |
| `instanceStatus`                            | 按实例状态筛选。                           |
| `nodeKey`                                   | 按当前节点筛选。                           |
| `taskKind`                                  | 按任务类型筛选。                           |
| `taskStatus`                                | 按任务状态筛选。                           |
| `assignmentKind`                            | 按分派类型筛选。                           |
| `overtimeStatus`                            | 按超期状态筛选。                           |
| `readStatus`                                | 知会列表按全部、未读或已读筛选。           |
| `startedFrom` / `startedTo`                 | 按发起时间范围筛选。                       |
| `receivedFrom` / `receivedTo`               | 按接收时间范围筛选。                       |
| `completedFrom` / `completedTo`             | 按完成时间范围筛选。                       |
| `lastOperatedFrom` / `lastOperatedTo`       | 按最后操作时间范围筛选。                   |
| `dueFrom` / `dueTo`                         | 按到期时间范围筛选。                       |
| `addedByAddSign`                            | 筛选加签产生的任务。                       |
| `addSignSourceNodeKey`                      | 按加签来源节点筛选。                       |
| `submitterUserId`                           | 按发起人筛选。                             |
| `sorts`                                     | 工作台排序列表，具体字段以服务白名单为准。 |

## 发起人候选

`POST /iam.workflow_workbench/{board}/submitters/query` 返回当前用户在该 board 可见事项中的发起人，每项仅包含 `id` 与 `title`。支持 `page`、按展示名称搜索的 `keyword`，以及回显已选项使用的 `selectedIds`。回显请求仍校验当前事项范围。通用 IAM 用户目录使用自身的角色与数据权限。

## 相关操作入口

工作台卡片通常会继续跳转到下列运行入口：

| 方法   | URL                                                              | 功能                         |
| ------ | ---------------------------------------------------------------- | ---------------------------- |
| `GET`  | `/workflow/runtime/instance/{instanceId}/bundle`                 | 查看运行实例详情和画布回显。 |
| `POST` | `/workflow/runtime/task/{taskId}/actions/{actionCode}`           | 处理待办任务。               |
| `POST` | `/workflow/runtime/task/{taskId}/read`                           | 标记知会已读。               |
| `GET`  | `/workflow/runtime/task/{taskId}/module-task/prepare`            | 准备业务任务办理。           |
| `POST` | `/workflow/runtime/task/{taskId}/module-task/check-and-continue` | 完成业务任务检查并继续推进。 |

## 分页展示契约

`POST /iam.workflow_workbench/{board}/page` 接收 `{query, keyword}`，`query` 沿用工作台白名单及 `page`；`keyword` 只匹配通过读取权限与 LIST 字段输出保护的业务标题。返回标准 `WebPageResponse`，包含 `records/total/pages/pageNum/pageSize` 及原始 `navigation.modules` 模块标题映射、`navigation.moduleTitles` 目录展示资源。客户端传入的操作人不作为身份依据。

`GET /iam.workflow_workbench/modules` 返回当前租户可见且配置了已发布流程的业务模块候选，个人委托可在没有当前任务时配置指定模块。

`GET /iam.workflow_workbench/modules` 返回 `ModuleTitleCatalog`，`modules` 以模块 alias 为键；每项含 `moduleAlias/title/titleSource/titleText`，用于模块筛选和委托配置中的名称展示。模块 alias 和业务记录标题保持原值，目录译文发布后按对应原文身份刷新展示资源。
