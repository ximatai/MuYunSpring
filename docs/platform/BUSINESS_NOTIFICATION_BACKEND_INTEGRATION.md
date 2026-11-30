# 实时业务提醒后端接入

本文面向业务后端开发者，说明如何通过平台向当前在线用户发送实时业务提醒，以及如何承接提醒按钮触发的业务记录动作。

实时业务提醒向匹配用户的有效在线连接投递短期提示。需要离线收件、来源更新和知悉记录时，业务可改用平台的可留存提醒，见[消息通知体系设计](MESSAGE_NOTIFICATION_SYSTEM.md#监测告警提醒留存由业务选择)。

## 宿主替换投递组件

工作台到达卡片以及租户内的流程结果和知会使用租户定向投递。板块失效及到达在事务确认提交后独立交付。其他提交后回调失败时，原异常仍按回调契约返回。宿主替换 `BusinessNotificationDelivery` 时，保留 `deliver` 处理原有非定向发布，并实现 `deliverInTenant`。实现应先筛选指定租户和收件人，再校验目标会话仍然有效，最终按会话发送。批量入口默认逐条调用定向接口，宿主可以覆盖该入口，在一批卡片内复用目标会话校验结果。

宿主只替换 `BusinessNotificationNotifier` 时，实现 `notifySessions` 并只向传入的 WebSocket 会话投递。STOMP 宿主可以使用 `RealtimeSessionMessagePublisher` 向 `RealtimeDestinations.USER_BUSINESS_NOTIFICATIONS` 发送。未迁移的组件会为需要会话定向的投递记录 WARN，日志包含组件类型、通知编码及应实现的方法。旧的 `notifyUser` 只用于允许用户队列且本节点观察到的该账号全部连接均通过校验的普通在线提醒。宿主也可以移除自定义 Bean，使用平台内置的会话投递。

## 接入边界

临时提醒由业务代码调用 Platform 的 `BusinessNotificationService`。持久化事项由所属领域调用 `NotificationSectionChanges.arrived`，在一次登记中给出受影响的板块用户、新到达接收人和安全展示内容。STOMP、destination 和连接属于传输层。
平台不提供 HTTP 消息发布接口；消息只能由后端业务代码或后台任务发布。

```text
业务 Service
  -> BusinessNotificationService
  -> 平台在事务提交后解析当前在线接收人
  -> /user/queue/platform/business-notifications
  -> Workbench 统一展现
```

`publish` 在无实际 Spring 事务时立即投递。在事务内登记的提醒等到外层提交成功才投递。整事务回滚会取消该事务内的提醒，嵌套保存点回滚会取消保存点之后登记的提醒。业务代码不需要自行注册事务回调。

## 本次页面内的临时提醒

在线到达以卡片显示，多条卡片按到达次序堆叠。收起卡片只影响浮层展示。工作台的顶栏保留找回入口，持久化事项进入自己的业务板块，仍有效的临时提醒显示在「即时提醒」。即时提醒以会话为单位保留，刷新或退出后释放。

- 后端到达可通过可选 `sectionKey` 声明已有的权威板块，工作台按宿主装配、来源配置和可见性展示。角标以该板块的授权查询为准。接收范围保留在服务端。
- `executeAction` 成功后按 `dismissOnSuccess` 移除会话条目。取消、失败或中间动作保持条目可用。到期的提醒从会话列表与卡片集合移除，业务仍负责实际动作的权限和有效性。
- 临时提醒可以注册领域授权的完整待处理快照。重连校准会话列表。卡片仅由实时到达触发，快照结果无需重新弹出。见[通知恢复接入](CONSUMER_INTEGRATION_BOUNDARIES.md#通知恢复)。

## 遮罩层上的持续可见通知与响应期限

普通通知默认在详情抽屉、编辑弹窗等交互层打开时避让，但仍保留本次提醒集合。有响应时限的来电、邀请等事实可显式选择持续可见：

```java
notification.withDisplayPolicy(BusinessNotificationDisplayPolicy.PERSISTENT)
        .withExpiresAt(deadline);
```

- `displayPolicy` 在浏览器协议中取 `standard` 或 `persistent`，省略时按 `standard` 处理。持续可见不表示消息持久化，不增加离线补发或确认回执。
- 持续可见卡片复用标准外观、声明式动作和可选附件区。普通抽屉、弹窗打开时仍可操作持续可见卡片，安全退出遮罩保持更高优先级。
- 可选 `expiresAt` 为绝对时间。到期后从本次有效提醒集合移除，并禁止继续触发动作；提交前以及操作确认后再次检查期限。未提供期限的既有通知行为保持不变。
- 同一通知处理中禁止再次触发或选择竞争动作，其他通知可独立处理；持续可见通知的记录动作成功后，本次卡片不再重复执行记录命令，保留的卡片仍可导航查看详情。新的业务事实应使用新的通知 ID。
- 前端 `executeAction` 回调可返回 `false` 表示取消或失败，以允许重试；正常完成可返回 `true`，既有返回 `void` 的回调继续兼容。

页面与未保存表单在处理通知时保持挂载。动作若声明导航，则仍按平台页签导航处理；通知展示策略不会强制关闭已有抽屉或弹窗。

浏览器期限与重复点击保护只负责交互防护。业务动作服务端仍须按业务记录中的期限、当前状态与权限执行原子校验，防止请求在传输期间过期、跨客户端重复提交或绕过界面执行；平台不为短生命周期通知建立新的业务确认台账。

## 后台任务与无用户上下文

`BusinessNotificationService` 不要求存在 `CurrentUserContext`，因此定时任务、批处理、系统补偿和启动治理任务都可以发布提醒。

后台任务没有“当前用户”也通常没有可自动推断的“本租户”，所以必须显式声明目标范围：

- 向一个或多个租户发送时，填写 `tenantIds`；
- 面向全部在线用户发送时，明确使用 `systemWide=true`；
- 机构、部门、岗位和用户范围也全部使用稳定 ID 显式给出；
- 空范围不会投递，平台不会根据任务线程猜测租户或广播范围。

例如一个系统任务向指定租户发送提醒：

```java
notificationService.publish(new BusinessNotification(
        Ids.newId(), "platform.maintenance-window", "维护提醒", null,
        "系统将在今晚 22:00 维护。", true,
        new BusinessNotificationRecipients(false, List.of(tenantId), List.of(), List.of(), List.of(), List.of()),
        List.of()));
```

发布者没有用户身份时，平台仍以接收者自己的用户和租户上下文解析 IAM 范围。平台默认弹卡在发送时重新校验每条 WebSocket 连接，同账号的合格连接均会收到，失效连接会被排除。订阅地址和载荷沿用现有协议。提醒动作被点击后，业务入口也只以点击者的当前身份执行；它不能信任或继承后台任务的身份。

## 发布提醒

注入 `BusinessNotificationService`，构造 `BusinessNotification` 后发布：

```java
@Service
public class PurchaseApprovalService {
    private final BusinessNotificationService notificationService;

    public PurchaseApprovalService(BusinessNotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Transactional
    public void submitForApproval(String orderId, String approverUserId) {
        // 保存单据、推进审批状态……

        notificationService.publish(new BusinessNotification(
                Ids.newId(),
                "purchase.approval-arrived",
                "有新的采购申请需要审批",
                "采购单 " + orderId,
                "请及时查看并处理。",
                false,
                new BusinessNotificationRecipients(
                        false,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(approverUserId)),
                List.of(
                        new BusinessNotificationNavigateAction(
                                "view", "查看", "purchase.order", orderId, "DETAIL", Map.of(), false),
                        new BusinessNotificationRecordAction(
                                "approve", "同意", "purchase.order", orderId,
                                "approve", Map.of(), false, null, true),
                        new BusinessNotificationRecordAction(
                                "reject", "拒绝", "purchase.order", orderId,
                                "reject", Map.of(), true, "确认拒绝该采购申请？", true))));
    }
}
```

`id` 是本次实时提醒的稳定标识。首期只用于前端队列关联；它不是已读、处理或补发记录的主键。

## 标准展示信息

`BusinessNotification` 可在原有构造参数之后提供可选的 `tone` 和 `occurredAt`，让 Workbench 使用统一的卡片强调色、状态点和标题右侧时间。`SUCCESS` 沿用平台主色，`DANGER` 使用告警色；它们只描述展示，不改变投递范围、动作权限或处理语义；不传时保持普通提醒的默认外观。通知卡片还提供由前端消费者选择性启用的右侧附属区，用于地图、缩略预览等受控展示内容，不向后端通知协议传递任意组件或脚本。

```java
notificationService.publish(new BusinessNotification(
        Ids.newId(),
        "helmet.presence.online",
        "安全帽已上线",
        "设备：HELMET-LOCAL-001",
        "已连接到设备接入服务。",
        true,
        new BusinessNotificationRecipients(false, List.of(), List.of(), List.of(), List.of(), List.of(userId)),
        List.of(new BusinessNotificationNavigateAction(
                "view", "查看设备", "mr.device", deviceId, "DETAIL", Map.of(), false)),
        BusinessNotificationTone.SUCCESS,
        Instant.now()));
```

可用色调为 `DEFAULT`、`SUCCESS` 和 `DANGER`；浏览器协议对应 `default`、`success`、`danger`。`occurredAt` 使用 `Instant`，由 Workbench 按当前用户时区显示。既有八参数构造方式继续有效，普通业务不需要为此改造。

## 接收范围

`BusinessNotificationRecipients` 的所有维度按并集处理，并按 `userId` 去重：

| 字段              | 含义                                                           |
| ----------------- | -------------------------------------------------------------- |
| `systemWide`      | 跨全部租户、向所有当前在线用户发送。仅用于真正的全局平台公告。 |
| `tenantIds`       | 指定租户内的当前在线用户。                                     |
| `organizationIds` | 指定机构的当前在线用户。                                       |
| `departmentIds`   | 指定部门任职人员的当前在线用户。                               |
| `positionIds`     | 指定岗位任职人员的当前在线用户。                               |
| `userIds`         | 指定用户。                                                     |

例如同时指定部门和用户时，属于该部门 **或** 在用户列表中的在线用户都会收到。空范围不会投递。

范围只在服务端用于解析接收人，不会进入浏览器 payload。部门和岗位由 IAM 任职关系解析；停用、失效或已断开实时连接的用户不会收到。

## 动作设计

提醒动作必须是声明式对象，不能传递 JavaScript、任意前端回调或未经约束的 URL。

### 页面导航

使用 `BusinessNotificationNavigateAction` 打开标准模块页面：

```java
new BusinessNotificationNavigateAction(
        "view", "查看", "purchase.order", orderId, "DETAIL", Map.of(), false)
```

前端将其解析为工作台页面。`dismissOnSuccess=false` 表示仅查看不会移除提醒；对于不可关闭提醒，这通常是正确默认值。

### 业务记录动作

使用 `BusinessNotificationRecordAction` 声明记录所属模块、动作目录中的 `actionCode` 和记录 ID：

```java
new BusinessNotificationRecordAction(
        "approve", "同意", "purchase.order", orderId,
        "approve", Map.of(), false, null, true)
```

前端复用标准记录动作入口，并将 `arguments` 置于请求的 `payload`：

```text
POST /purchase.order/approve/{orderId}
```

动作由业务模块的动作目录、Controller 和领域服务实现；平台不提供业务命令分发器，也不接受消息携带的任意 URL 或自定义 endpoint。请求仍须把当前操作者和输入视为不可信，并重新验证：

1. 当前操作者是否具备业务动作权限；
2. 目标记录是否属于可访问的数据范围；
3. 当前状态是否仍允许该动作；
4. 乐观锁、幂等和审计要求是否满足。

接收提醒不代表自动获得执行动作的权限。

## 不可关闭提醒

`dismissible=false` 只影响在线 Workbench：卡片不提供关闭按钮。它不表示平台已经建立待办、处理确认或可靠送达能力。

不可关闭提醒应至少包含一个真正完成业务处理的记录动作，并将该动作设置为 `dismissOnSuccess=true`。纯“查看”动作不应被视为完成处理。

## 限制与演进

当前实现只遍历本进程的实时连接。因此：

- 用户离线、刷新页面或断线期间不会收到，也不会补发；
- 同一用户的多个在线浏览器会同时收到；
- 使用 Spring simple broker 的多实例部署无法跨实例覆盖全部在线用户；
- 可靠送达、已读/已办、历史查询与跨实例广播不属于本次页面提醒的契约，需在相应业务需求出现后独立评估；待处理事实及撤回语义由业务维护，恢复请求与集合合并复用平台通知会话，不要求为此建设消息持久化能力。
