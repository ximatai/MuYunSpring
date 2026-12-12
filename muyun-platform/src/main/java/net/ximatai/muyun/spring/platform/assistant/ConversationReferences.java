package net.ximatai.muyun.spring.platform.assistant;

import net.ximatai.muyun.spring.ability.action.BusinessExceptions;
import net.ximatai.muyun.spring.common.i18n.TextReference;

/** Conversation links retain intent only. They never restore editor contents, operations or permissions. */
record ConversationReferences(String planId, AssistantConversationService.ConfigurationTask configurationTask) {
    void validate() {
        if (planId != null && !planId.matches("[a-zA-Z0-9_-]{1,32}"))
            throw new IllegalArgumentException("无效建设方案标识");
        if (configurationTask != null && (configurationTask.goal() == null || configurationTask.goal().isBlank()
                || configurationTask.goal().length() > 200
                || !("conversation".equals(configurationTask.mode()) || "visual".equals(configurationTask.mode()))))
            throw new IllegalArgumentException("配置任务协作方式无效");
    }

    void requireCompatibleWith(ConversationReferences previous) {
        if (previous.planId != null && !previous.planId.equals(planId))
            throw BusinessExceptions.warningText("platform.assistant-conversation.plan-bound",
                    TextReference.code("platform.assistant-conversation.plan-bound",
                            "当前对话已关联一个建设目标，讨论其他独立目标请新建对话"));
    }
}
