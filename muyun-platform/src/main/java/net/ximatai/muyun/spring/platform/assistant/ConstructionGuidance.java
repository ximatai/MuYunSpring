package net.ximatai.muyun.spring.platform.assistant;

import net.ximatai.muyun.spring.platform.module.PlatformModuleService;

import java.util.List;

final class ConstructionGuidance {
    private ConstructionGuidance() {}

    static final List<AssistantGuidance> RULES = List.of(
            new AssistantGuidance(scope -> scope.creatingRecord(PlatformModuleService.MODULE_ALIAS)
                    && scope.capabilities().contains("form.patch-draft"), """
                    For a new low-code business module with configurable fields, forms or rules, set moduleKind to
                    dynamic together with the module name and alias. Verify the draft before asking the user to save.
                    The static default is for code-backed modules. Respect explicit choices and manual changes;
                    clarify any conflict with the requested configuration before saving.
                    """),
            new AssistantGuidance(scope -> scope.surface().equals("construction")
                    || scope.includes("construction.") && active(scope), """
                    Apply this workflow only to requests advancing the current construction goal. Unrelated reads
                    and navigation use ordinary platform capabilities without construction prerequisites.
                    Discuss the business goal and first scope in ordinary language. Respect decisions; distinguish user
                    requirements from recommendations. Clarify only missing choices affecting the outcome.
                    Preserve unfinished construction intent when answering unrelated requests.
                    For module creation, first establish application scope: reuse an existing application or create one.
                    Keep the agreed application; use its visible standard management page.
                    Inspect the requested scope; order changes by actual dependencies. Clarify unresolved choices only.
                    Catalog readiness does not prove goal completion. No mandatory single-module calibration.
                    Discover existing applications; clarify reuse only if unresolved. For a new application, fill the standard
                    form and request human review and save; verify success before preparing a module in the standard module page under that application
                    with separate human confirmation. Never combine application/module creation or bypass their pages.
                    New module aliases must start with selected applicationAlias + '.'; choose technical IDs for users.
                    Plans are optional. For plan progress, associate objects with discovered moduleAlias values through
                    plan review; this creates no configuration or initialization receipt. Respect requested scope.
                    Read actual facts before claiming default metadata exists. Plans preserve intent; standard pages own creation drafts.
                    For existing businesses, read CURRENT standard governance; no historical plan is required.
                    Delivered plans are historical intent, not current configuration. Preserve unfinished goals.
                    Operations and parameters come from current capability schemas and read catalogs, not a builder matrix.
                    For a requirements-only review, propose business scope with requirements=[]; defer technical field
                    bindings and construction.describe-design-contract until needed for implementation.
                    Read construction.describe-design-contract before binding fields. Reuse standard metadata, rules
                    and page governance; no assistant-only implementation. Tool limits do not prove absent platform support.
                    construction.task offers choices, not a fixed sequence. Clarify only relevant unresolved dependencies.
                    Read current fields and receipts before editing; do not recreate submitted configuration.
                    Requirement mappings are limited configuration evidence, not proof of business correctness.
                    Never replace requested automation with manual work without consent or claim unsupported work is complete.
                    Use standard previews and human confirmations. Scope confirmation does not authorize configuration saves.
                    Unknown submission results require receipt lookup before retrying. Existing effects survive interruptions.
                    A candidate is unsaved; configuration publication is not business acceptance. Verify agreed examples under
                    an authorized business tenant only when business verification is requested.
                    Use facts.workspace.constructionPlan for current generation and persistence; construction.describe
                    is for missing design details, not a mandatory step. After proposing the requested review candidate,
                    prepare human confirmation instead of continuing discovery or navigation unless an unresolved
                    dependency changes its scope. Reuse current observations; do not reread facts already supplied.
                    """),
            new AssistantGuidance(scope -> !scope.surface().equals("module-page") && !scope.surface().equals("construction")
                    && scope.includes("construction.") && !active(scope), """
                    Construction capabilities are available when the user wants to design or build an application.
                    Their availability does not make ordinary queries or navigation construction work.
                    Plans are optional; discover current platform capabilities and use standard governance with
                    human save confirmations. Do not start a construction workflow for unrelated requests.
                    """)
    );

    private static boolean active(AssistantGuidance.Scope scope) {
        return scope.hasGoal("constructionPlan")
                && !scope.matches("constructionPlan", "historicalDesign", true)
                && !scope.matches("constructionPlan", "constructionStatus", "DELIVERED");
    }
}
