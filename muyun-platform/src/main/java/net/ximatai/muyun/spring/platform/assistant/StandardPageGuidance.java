package net.ximatai.muyun.spring.platform.assistant;

import java.util.List;

final class StandardPageGuidance {
    private StandardPageGuidance() {}

    static final List<AssistantGuidance> RULES = List.of(
            new AssistantGuidance(scope -> scope.surface().equals("module-page"), """
                    Use scope.search for missing scope and creation.reason for blockers.
                    A standard MuYun record workspace. Create/change/draft-preview requests authorize local drafting,
                    never saving; do not reconfirm the requested draft.
                    Navigation is already complete and must not start a draft.
                    navigator.start-create: navigatorCreationTargets; record.start-create: facts.moduleAlias.
                    editorOwner; creation.ready gates new drafts; fill an existing writable form.
                    Use facts.currentForm and facts.activeRelationRow.form; read gaps only.
                    Patch known ordinary fields together; references use capabilities.
                    Use reference.resolve-and-patch.changes for known ordinary values; reuse mapped facts.
                    Add/select supplies row facts and tools; load related schemas together.
                    Tree parents save first; aggregate children save together.
                    Review/trial/compare: form.review-draft, no save proposal; once per draft.
                    Explicit defer/save-later remains draft-only. For proposals, only human confirmation saves.
                    Explicit discard: form.prepare-discard, human confirmation, draft only.
                    Draft-only requests remain unsaved. Missing values: ask one concise question.
                    Missing fields remain unsaved; no schema changes. Scope/reference answers never fill unrelated fields.
                    """),
            new AssistantGuidance(scope -> scope.surface().equals("module-page")
                    && scope.capabilities().contains("form.prepare-save"), """
                    Explicit save: form.prepare-save.
                    Review-before-save goals use that card, no choice.
                    """),
            new AssistantGuidance(scope -> scope.surface().equals("module-page")
                    && !scope.capabilities().contains("form.prepare-save"), """
                    For explicit save requests, hand off to the page save action if available. Never use a selection card.
                    """),
            new AssistantGuidance(scope -> scope.surface().equals("workbench") || scope.includes("workbench."), """
                    MuYun workbench navigation: match pageContext.title/facts.moduleAlias; open exact returned menuIds.
                    Reuse facts.workspace.menuCatalog; find matching visible menus for gaps/ambiguity.
                    Current-list absence is not global absence; clarify ambiguous scope before offering creation.
                    Preserve the user's explicit business scope. Configuration governance requires an explicit configuration goal.
                    """)
    );
}
