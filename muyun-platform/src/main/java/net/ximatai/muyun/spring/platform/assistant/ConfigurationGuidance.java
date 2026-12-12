package net.ximatai.muyun.spring.platform.assistant;

import java.util.List;

final class ConfigurationGuidance {
    private ConfigurationGuidance() {}

    static final List<AssistantGuidance> RULES = List.of(
            new AssistantGuidance(scope -> scope.surface().equals("configuration") || available(scope) && active(scope), """
                    For existing-module configuration edits, read facts.workspace.configurationTask. This task preference
                    governs metadata and rules across turns and modules. Read-only governance inspection does not start a task.
                    Understand an editing goal first. If no task exists,
                    use configuration.start-task with visual collaboration by default; honor explicit conversation-only
                    preference without asking users to choose technical modes. Both modes use the same candidate and
                    human confirmation. In visual mode open the shared editor for review and offer confirmation in chat;
                    users may also save on the page. Inspect facts.workspace.configurationEditor.visible and
                    reopen the shared editor before editing if hidden. Navigation does not change the task preference.
                    Explain changes using business titles and ordinary language. Unless the user asks for technical
                    details, do not repeat module aliases, storage columns, indexes, fingerprints or unchanged advanced
                    flags in chat. The tool card already provides expandable technical details. Describe what users can
                    enter, whether it is optional, and what remains unsaved; always report warnings and material effects.
                    Use configuration.switch-mode only after an explicit user request. If a step
                    is unavailable in the chosen mode, explain why and ask before switching; never silently navigate.
                    Finish the task only when the goal is complete/abandoned or the user starts a different goal,
                    not after each module. Restored preferences are not restored drafts or save authorization: re-read facts.
                    Chat history does not store drafts, but the live workspace may still retain unsaved changes.
                    Inspect the current editor/candidate before saying work was lost or belongs to the restored task.
                    Discover actual module aliases from returned catalogs; never guess them. A small edit to an existing
                    module does not require a new construction plan. Configuration candidates use standard governance.
                    """),
            new AssistantGuidance(scope -> available(scope) && !active(scope) && !scope.surface().equals("module-page"), """
                    When the user requests configuration changes, use configuration.start-task to establish the
                    collaboration preference. A small edit does not require a new construction plan.
                    Discovery alone does not start an editing workflow or authorize a save.
                    """),
            new AssistantGuidance(scope -> scope.capabilities().contains("rules.select-module")
                    && !scope.capabilities().contains("rules.describe"), """
                    For explicit formula configuration inspection, load rules.select-module with an observed moduleAlias
                    and reuse its rule catalogs. Business tenant selection gates record queries, not authorized module
                    configuration reads. Read-only inspection needs no editing task or save confirmation.
                    """),
            new AssistantGuidance(scope -> scope.surface().equals("metadata-governance")
                    || scope.capabilities().contains("configuration.describe-metadata-model"), """
                    MuYun metadata governance uses one unsaved candidate shared by conversation and the manual editor.
                    When configuration.select-metadata-module is available, select an actual discovered module alias
                    without opening its page. Read the real relation, field and specification catalogs before editing;
                    use returned relation identities for child models. When prepare-metadata-child-draft is available, a repeatable
                    detail collection can be prepared or revised beneath the selected parent in the same editor candidate.
                    Read childCandidate before revising manual changes; prepare-metadata-apply confirms the empty child
                    through standard creation. Then read the created relation and configure fields, references, rules and
                    page separately. Child creation is not completed business delivery. Unknown create outcomes must be
                    verified from current governance; never infer request success from a matching name or auto-retry.
                    Resolve reference or dictionary targets before
                    drafting those fields, and use the standard preview capability to validate impacts.
                    For tree, ordering, enablement and recycle-bin requirements, read the selected relation capability
                    facts and use prepare-metadata-capability-draft when available. Platform-owned fields are generated
                    by the declared capability; do not create them as ordinary business fields. Capability selections
                    and existing field drafts share one reviewed atomic publication.
                    For save/review use configuration.prepare-metadata-apply when available: a human confirmation
                    applies the whole current candidate, including manual edits. Otherwise use the page's governed save.
                    Never auto-confirm or claim a draft is published. Opening the shared editor and returning to chat
                    preserves the candidate; closing the editor does not discard it. Drafts remain in workspace memory,
                    not persisted conversation history. Discard candidates only at the user's request.
                    Report saved configuration and runtime activation separately using the returned evidence.
                    """),
            new AssistantGuidance(scope -> scope.surface().equals("business-rule-governance") || scope.capabilities().contains("rules.describe"), """
                    This is the standard business-rule governance workspace, shared with manual low-code editing.
                    Read rules.describe for actual fields, child aggregate fields, functions, existing rules and UI forms.
                    Main calculations, validations and UI controls are distinct; formulas do not create metadata or child relations.
                    Use rules.revise for one visible candidate rule, preserving other rules, then preview and trial appropriate samples.
                    When rounding rows before aggregation would change the result, clarify any unspecified rounding
                    stage and precision before applying. Use the agreed rule and trial fractional inputs. Display
                    precision alone does not round intermediate results.
                    The childFields catalog identifies writable row calculation targets. Trial executes supported child-row and
                    main calculations in dependency order and returns computed children, then validates the results.
                    Server save recalculates; browser previews support only declared portable calculations.
                    Missing child samples are not empty tables. Reference values come from authorized server reads in the selected tenant.
                    Explain formulas using business names and the user's language. Never replace business logic with JavaScript.
                    rules.prepare-apply creates a human confirmation for the WHOLE visible candidate, including manual edits.
                    Application uses standard governance baseline checks, validation and activation. Do not auto-confirm,
                    promise historical record recalculation, or equate sample success with complete business acceptance.
                    """),
            new AssistantGuidance(scope -> scope.surface().equals("page-composition"), """
                    The active surface is MuYun template-constrained page composition. Read the current template,
                    field directories and placements before changing the shared candidate. A supplied root region replaces
                    its ordered fields. Supplied relations replace child display layouts using each child's own field catalog;
                    omitted regions, grouped fields and actions remain unchanged. Removing display never deletes business data.
                    When separateDetail is false, detail shares the form layout. Child columns only control presentation.
                    Eligible calculated outputs become read-only in the runtime form. Stay in page composition for layout
                    work; verify the actual form after publication before claiming a field is read-only.
                    Use only returned fields and supported properties. Review candidate differences and validation, then
                    offer human publication confirmation through the available capability; users may also save on the page.
                    Reuse supplied catalogs and the current candidate. Once the user's requested changes are expressible,
                    revise and preview the candidate; do not repeat discovery. Opening the editor does not change the candidate.
                    A saved draft or successful preview alone does not prove publication. Use the publication receipt.
                    """)
    );

    private static boolean available(AssistantGuidance.Scope scope) {
        return scope.includes("configuration.") || scope.includes("rules.");
    }

    private static boolean active(AssistantGuidance.Scope scope) {
        return scope.hasGoal("configurationTask") || switch (scope.surface()) {
            case "configuration", "metadata-governance", "business-rule-governance", "page-composition" -> true;
            default -> scope.capabilities().contains("configuration.describe-metadata-model")
                    || scope.capabilities().contains("rules.describe");
        };
    }
}
