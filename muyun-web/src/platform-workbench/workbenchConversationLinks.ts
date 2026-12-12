import { AppError, type AssistantConversationReferences, type LanguageContext } from '@muyun/web-core';
import { codeControlText } from './assistantControlText';
import type { ConversationLinks } from './useAssistantConversation';
import type { ConfigurationCollaboration } from './configurationCollaboration';
import type { ConstructionPlanSession } from './constructionPlanSession';

/** A missing or temporarily inaccessible editor must not detach a previously bound object on save. */
export function workbenchConversationLinks(
  host: {
    constructionPlan?: ConstructionPlanSession;
    configurationCollaboration?: ConfigurationCollaboration;
  },
  language: LanguageContext,
): ConversationLinks {
  let retained: AssistantConversationReferences = {};
  return {
    clear(leaving) {
      retained = {};
      if (leaving) host.constructionPlan?.resetConversation();
      host.configurationCollaboration?.restore();
    },
    capture() {
      const plan = host.constructionPlan;
      return {
        planId:
          retained.planId ??
          plan?.current().saved?.planId ??
          (plan?.recovery.value ? plan.current().planId : undefined),
        configurationTask: host.configurationCollaboration
          ? host.configurationCollaboration.task.value
          : retained.configurationTask,
      };
    },
    async restore({ planId, configurationTask }, isCurrent) {
      retained = { planId, configurationTask };
      const plan = host.constructionPlan;
      plan?.resetConversation(planId);
      host.configurationCollaboration?.restore(configurationTask);
      if (!plan || !planId) return;
      try {
        await plan.restore(planId, isCurrent);
      } catch (cause) {
        if (isCurrent())
          return cause instanceof AppError && (cause.status === 403 || cause.status === 404)
            ? codeControlText(
                'platform.screen.useAssistantConversation.the-conversation-was-restored-but-the-linked-plan-is-missing',
                '聊天记录已恢复，但关联方案不存在或当前身份无权访问，暂不能继续修改该方案。可以核对登录身份与业务范围；如需重新整理，请新建对话。已有业务仍可按当前配置核实。',
              )
            : codeControlText(
                'platform.screen.useAssistantConversation.historical-construction-records-are-temporarily-unavailable-you-can-still-check',
                '历史建设记录暂时无法读取，仍可直接核实和改进当前业务。未完成设计请稍后重试读取。',
              );
      }
    },
    leaveBlockedReason: () =>
      host.constructionPlan?.recovery.value
        ? language.t(
            'platform.screen.useAssistantConversation.the-construction-confirmation-result-is-unknown-check-it-before-switching',
            '建设确认结果尚未确定，请先查询结果再切换对话。',
          )
        : undefined,
  };
}
