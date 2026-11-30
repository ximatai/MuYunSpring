package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.common.i18n.TextReference;
import java.util.ArrayList;

import net.ximatai.muyun.spring.common.schema.PlatformFieldPolicy;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.platform.module.StaticModuleReadProjectionDefinition;
import net.ximatai.muyun.spring.common.model.title.RecordLabelResolver;
import net.ximatai.muyun.spring.common.option.OptionFieldDefinition;
import net.ximatai.muyun.spring.common.option.OptionFieldResolver;
import net.ximatai.muyun.spring.common.option.OptionItem;
import net.ximatai.muyun.spring.common.option.OptionBinding;
import net.ximatai.muyun.spring.common.model.contract.CodeTitleEnum;
import net.ximatai.muyun.spring.common.option.OptionLoadResolver;
import net.ximatai.muyun.spring.common.option.OptionSelectionMode;
import net.ximatai.muyun.spring.ability.reference.ReferencePlan;
import net.ximatai.muyun.spring.ability.reference.ReferenceProjection;
import net.ximatai.muyun.spring.ability.reference.ReferenceSummaryPlan;
import net.ximatai.muyun.spring.ability.reference.StaticReferenceResolver;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.common.formula.FormulaEngine;
import net.ximatai.muyun.spring.common.formula.FormulaEvaluationException;
import net.ximatai.muyun.spring.common.formula.FormulaNode;
import net.ximatai.muyun.spring.common.formula.FormulaProgram;
import net.ximatai.muyun.spring.platform.module.ModuleKind;
import net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationDescriptor;
import net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationMutationContract;
import net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationQueryContract;
import net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListProjection;
import net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationListField;
import net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationParentConstraint;
import net.ximatai.muyun.spring.platform.ui.ResolvedRelationFormComputeRuleDescriptor;
import net.ximatai.muyun.spring.ability.child.AggregateChildFormulaDefinition;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

public final class ModuleUiDescriptorCompiler {
    private static final FormulaEngine FORMULA_ENGINE = new FormulaEngine();
    private static final Set<String> PAGE_TEXT_FIELDS = Set.of("selection.label", "selection.secondaryLabel");
    private static final String ALIAS_FIELD = "alias";
    private static final Set<String> PLATFORM_FIELD_NAMES = platformFieldNames();
    private static final Map<String, FieldValueType> STANDARD_FIELD_TYPES = standardFieldTypes();

    private ModuleUiDescriptorCompiler() {
    }

    private static Set<String> platformFieldNames() {
        LinkedHashSet<String> fields = new LinkedHashSet<>(StandardEntitySchema.fieldNames());
        fields.add(PlatformAbilityFields.TITLE_FIELD);
        fields.add(PlatformAbilityFields.ENABLED_FIELD);
        fields.add(PlatformAbilityFields.TREE_PARENT_FIELD);
        fields.add(PlatformAbilityFields.SORT_FIELD);
        fields.add(ALIAS_FIELD);
        return Set.copyOf(fields);
    }

    public static ResolvedModuleUiDescriptor compile(StaticModuleDefinition definition) {
        ModuleUiCompilationResult result = compileModule(definition);
        return result == null ? null : result.uiDescriptor();
    }

    /** Compiles static references with target-module facts supplied by the module catalog. */
    public static ResolvedModuleUiDescriptor compile(StaticModuleDefinition definition,
                                                     Function<String, ReferencePickerMode> referencePickerModeResolver) {
        ModuleUiCompilationResult result = compileModule(definition, referencePickerModeResolver);
        return result == null ? null : result.uiDescriptor();
    }

    public static ModuleUiCompilationResult compileModule(StaticModuleDefinition definition) {
        return compileModule(definition, ignored -> ReferencePickerMode.AUTO);
    }

    public static ModuleUiCompilationResult compileModule(StaticModuleDefinition definition,
                                                          Function<String, ReferencePickerMode> referencePickerModeResolver) {
        if (definition == null) {
            return null;
        }
        ModuleUiDefinition uiDefinition = definition.uiDefinition() == null
                ? ModuleUiDefinition.builder(definition.moduleAlias()).build()
                : definition.uiDefinition();
        PageActionOperation.validate(uiDefinition, code -> definition.actions().stream()
                .filter(action -> code.equals(action.actionCode()))
                .map(action -> action.actionLevel().name()).findFirst().orElse(null));
        Map<String, FieldValueType> writeOnlyInputs = StaticWriteOnlyInputFields.resolve(definition.modelClass());
        validateFields(uiDefinition, definition.entities(), definition.moduleAlias(), readOutputFields(definition),
                writeOnlyInputs.keySet());
        validateStaticGroupedListQuerySummaryFields(definition, uiDefinition);
        Function<String, ReferencePickerMode> pickerModeResolver = referencePickerModeResolver == null
                ? ignored -> ReferencePickerMode.AUTO
                : referencePickerModeResolver;
        Map<String, ResolvedReferenceFieldDescriptor> referenceFields = staticReferenceFields(definition.moduleAlias(), definition.modelClass(),
                pickerModeResolver);
        referenceFields = ReferenceFieldDescriptorCompiler.withTreeParentReference(definition.moduleAlias(),
                definition.capabilities().contains(net.ximatai.muyun.spring.common.platform.EntityCapability.TREE),
                referenceFields, pickerModeResolver);
        Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields =
                staticReferenceSummaryFields(definition.modelClass());
        Map<ViewFieldRef, FieldValueType> fieldTypes = new LinkedHashMap<>(fieldTypes(definition.entities()));
        writeOnlyInputs.forEach((fieldName, fieldType) -> fieldTypes.put(ViewFieldRef.main(fieldName), fieldType));
        validateTreeResourceMainEntity(uiDefinition.page(), definition.entities());
        ResolvedModuleUiDescriptor descriptor = compileResolved(uiDefinition, ModuleKind.STATIC, definition.title(),
                        staticOptionFields(definition.modelClass()), referenceFields, referenceSummaryFields,
                        staticRecordLabelField(definition), Map.copyOf(fieldTypes), FieldControlDescriptorCatalog.standard(),
                        false, Map.of(), Map.of(), sortPartitionFieldsByEntity(definition.entities()));
        descriptor = withListQuerySummaryTitles(descriptor, definition.entities().isEmpty()
                ? List.of() : definition.entities().getFirst().fields());
        descriptor = PageActionInvocationCompiler.bind(descriptor, definition.actionInvocations());
        descriptor = withPageContextBindings(descriptor, definition.pageContextBindings());
        List<ResolvedPageDetailEditorContribution> resolvedContributions = uiDefinition.editorContributions().stream()
                .map(contribution -> {
                    Class<?> modelClass = definition.entityModelClasses().get(contribution.resource());
                    return new ResolvedPageDetailEditorContribution(contribution.resource(),
                            compileView(contribution.editor(), staticOptionFields(modelClass),
                                    staticReferenceFields(definition.moduleAlias(), modelClass, referencePickerModeResolver),
                                    staticReferenceSummaryFields(modelClass), fieldTypes(definition.entities()),
                                    FieldControlDescriptorCatalog.standard(), true));
                }).toList();
        validateTreeResourceContribution(descriptor.page(), resolvedContributions);
        descriptor = descriptor.withEditorContributions(resolvedContributions);
        List<ResolvedDetailRelationDescriptor> detailRelations = staticDetailRelations(definition, descriptor);
        validateListRelationExpansions(descriptor.page(), detailRelations);
        descriptor = AssistantFieldPolicyProjection.protectStatic(descriptor, definition);
        descriptor = ModelFieldProjection.project(descriptor, ModelFieldProjection.staticFields(definition),
                ModelFieldProjection.codeFields(definition.entities(), definition.entities().isEmpty() ? null : definition.entities().getFirst().alias()));
        descriptor = descriptor.withFileReferences(fileReferences(definition.entities(), uiDefinition))
                .withDetailRelations(detailRelations);
        // Source ownership belongs to this Java declaration producer, not to the module-kind discriminator.
        descriptor = descriptor.withSourceTexts(ModuleUiTextLocations.codeSources(descriptor));
        return new ModuleUiCompilationResult(descriptor, readModel(definition, uiDefinition));
    }

    private static ResolvedModuleUiDescriptor withPageContextBindings(ResolvedModuleUiDescriptor descriptor,
                                                                       List<PageContextBindingDefinition> bindings) {
        if (bindings == null || bindings.isEmpty() || descriptor.page() == null) return descriptor;
        ResolvedPageNavigatorDescriptor navigator = descriptor.page().navigator();
        List<ResolvedPageContextBindingDescriptor> merged = new ArrayList<>(
                navigator == null ? List.of() : navigator.contextBindings());
        bindings.stream().map(ResolvedPageContextBindingDescriptor::from).forEach(binding -> {
            if (!merged.contains(binding)) merged.add(binding);
        });
        ResolvedPageNavigatorDescriptor resolved = new ResolvedPageNavigatorDescriptor(
                navigator == null ? List.of() : navigator.levels(), merged);
        return descriptor.withPage(descriptor.page().withNavigator(resolved));
    }

    public static ResolvedModuleUiDescriptor compile(ModuleUiDefinition definition) {
        if (definition == null) {
            return null;
        }
        return compileResolved(definition, null, null, Map.of(), Map.of(), Map.of(), null, Map.of(), FieldControlDescriptorCatalog.standard());
    }

    public static ResolvedModuleUiDescriptor compile(ModuleUiDefinition definition,
                                                     ModuleKind moduleKind,
                                                     String title) {
        return compileResolved(definition, moduleKind, title, Map.of(), Map.of(), Map.of(), null, Map.of(), FieldControlDescriptorCatalog.standard());
    }

    public static ResolvedModuleUiDescriptor compile(ModuleUiDefinition definition,
                                                     ModuleKind moduleKind,
                                                     String title,
                                                     Map<String, ResolvedOptionFieldDescriptor> optionFields) {
        if (definition == null) {
            return null;
        }
        return compileResolved(definition, moduleKind, title, optionFields, Map.of(), Map.of(), null, Map.of(), FieldControlDescriptorCatalog.standard());
    }

    public static ResolvedModuleUiDescriptor compile(ModuleUiDefinition definition,
                                                     ModuleKind moduleKind,
                                                     String title,
                                                     Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                     String defaultRecordLabelField) {
        if (definition == null) return null;
        return compileResolved(definition, moduleKind, title, optionFields == null ? Map.of() : optionFields,
                Map.of(), Map.of(), defaultRecordLabelField, Map.of(), FieldControlDescriptorCatalog.standard());
    }

    /**
     * Compiles a source-neutral descriptor with both option and reference field metadata.
     * Static and dynamic modules use this same resolved projection.
     */
    public static ResolvedModuleUiDescriptor compile(ModuleUiDefinition definition,
                                                     ModuleKind moduleKind,
                                                     String title,
                                                     Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                     Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                     String defaultRecordLabelField) {
        if (definition == null) return null;
        return compileResolved(definition, moduleKind, title,
                optionFields == null ? Map.of() : optionFields,
                referenceFields == null ? Map.of() : referenceFields,
                Map.of(), defaultRecordLabelField, Map.of(), FieldControlDescriptorCatalog.standard());
    }

    public static ResolvedModuleUiDescriptor compile(ModuleUiDefinition definition,
                                                     ModuleKind moduleKind,
                                                     String title,
                                                     Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                     Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                     String defaultRecordLabelField,
                                                     Map<ViewFieldRef, FieldValueType> fieldTypes) {
        if (definition == null) return null;
        return compileResolved(definition, moduleKind, title,
                optionFields == null ? Map.of() : optionFields,
                referenceFields == null ? Map.of() : referenceFields,
                Map.of(), defaultRecordLabelField, fieldTypes == null ? Map.of() : fieldTypes, FieldControlDescriptorCatalog.standard());
    }

    /** Compiles a published dynamic definition using its already-resolved control catalog. */
    public static ResolvedModuleUiDescriptor compile(ModuleUiDefinition definition,
                                                     ModuleKind moduleKind,
                                                     String title,
                                                     Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                     Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                     String defaultRecordLabelField,
                                                     Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                     Map<String, ResolvedFieldControlDescriptor> fieldControls) {
        if (fieldControls == null) {
            throw new IllegalArgumentException("resolved field controls must not be null");
        }
        return compileResolved(definition, moduleKind, title, optionFields == null ? Map.of() : optionFields,
                referenceFields == null ? Map.of() : referenceFields, Map.of(), defaultRecordLabelField,
                fieldTypes == null ? Map.of() : fieldTypes, Map.copyOf(fieldControls));
    }

    /**
     * Dynamic aggregate-child editors carry facts owned by their target entity.  Keep that scope
     * in the compiler rather than folding child facts into the main-record field-name maps: a
     * child and its parent may legitimately have fields with the same name but different option
     * or reference contracts.
     */
    static ResolvedModuleUiDescriptor compileDynamicRelationEditors(
            ModuleUiDefinition definition,
            ModuleKind moduleKind,
            String title,
            Map<String, ResolvedOptionFieldDescriptor> optionFields,
            Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
            String defaultRecordLabelField,
            Map<ViewFieldRef, FieldValueType> fieldTypes,
            Map<String, ResolvedFieldControlDescriptor> fieldControls,
            Map<ViewFieldRef, ResolvedOptionFieldDescriptor> relationOptionFields,
            Map<ViewFieldRef, ResolvedReferenceFieldDescriptor> relationReferenceFields) {
        return compileDynamicRelationEditors(definition, moduleKind, title, optionFields, referenceFields,
                defaultRecordLabelField, fieldTypes, fieldControls, relationOptionFields, relationReferenceFields,
                Map.of());
    }

    static ResolvedModuleUiDescriptor compileDynamicRelationEditors(
            ModuleUiDefinition definition,
            ModuleKind moduleKind,
            String title,
            Map<String, ResolvedOptionFieldDescriptor> optionFields,
            Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
            String defaultRecordLabelField,
            Map<ViewFieldRef, FieldValueType> fieldTypes,
            Map<String, ResolvedFieldControlDescriptor> fieldControls,
            Map<ViewFieldRef, ResolvedOptionFieldDescriptor> relationOptionFields,
            Map<ViewFieldRef, ResolvedReferenceFieldDescriptor> relationReferenceFields,
            Map<String, List<String>> sortPartitionFieldsByEntity) {
        if (fieldControls == null) {
            throw new IllegalArgumentException("resolved field controls must not be null");
        }
        return compileResolved(definition, moduleKind, title, optionFields == null ? Map.of() : optionFields,
                referenceFields == null ? Map.of() : referenceFields, Map.of(), defaultRecordLabelField,
                fieldTypes == null ? Map.of() : fieldTypes, Map.copyOf(fieldControls), true,
                relationOptionFields == null ? Map.of() : Map.copyOf(relationOptionFields),
                relationReferenceFields == null ? Map.of() : Map.copyOf(relationReferenceFields),
                sortPartitionFieldsByEntity == null ? Map.of() : Map.copyOf(sortPartitionFieldsByEntity));
    }

    private static ResolvedModuleUiDescriptor compileResolved(ModuleUiDefinition definition,
                                                              ModuleKind moduleKind,
                                                              String title,
                                                              Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                              Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                              Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
                                                              String defaultRecordLabelField,
                                                              Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                              Map<String, ResolvedFieldControlDescriptor> fieldControls) {
        return compileResolved(definition, moduleKind, title, optionFields, referenceFields, referenceSummaryFields,
                defaultRecordLabelField, fieldTypes, fieldControls, true, Map.of(), Map.of());
    }

    /**
     * A static action contribution can own a resource model different from its host module. Its
     * editor must therefore be compiled only after the contribution's resource model, references
     * and field controls have been resolved. The host descriptor is otherwise compiled normally.
     */
    private static ResolvedModuleUiDescriptor compileResolved(ModuleUiDefinition definition,
                                                              ModuleKind moduleKind,
                                                              String title,
                                                              Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                              Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                              Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
                                                              String defaultRecordLabelField,
                                                              Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                              Map<String, ResolvedFieldControlDescriptor> fieldControls,
                                                              boolean compileEditorContributions,
                                                              Map<ViewFieldRef, ResolvedOptionFieldDescriptor> relationOptionFields,
                                                              Map<ViewFieldRef, ResolvedReferenceFieldDescriptor> relationReferenceFields) {
        return compileResolved(definition, moduleKind, title, optionFields, referenceFields, referenceSummaryFields,
                defaultRecordLabelField, fieldTypes, fieldControls, compileEditorContributions,
                relationOptionFields, relationReferenceFields, Map.of());
    }

    private static ResolvedModuleUiDescriptor compileResolved(ModuleUiDefinition definition,
                                                              ModuleKind moduleKind,
                                                              String title,
                                                              Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                              Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                              Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
                                                              String defaultRecordLabelField,
                                                              Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                              Map<String, ResolvedFieldControlDescriptor> fieldControls,
                                                              boolean compileEditorContributions,
                                                              Map<ViewFieldRef, ResolvedOptionFieldDescriptor> relationOptionFields,
                                                              Map<ViewFieldRef, ResolvedReferenceFieldDescriptor> relationReferenceFields,
                                                              Map<String, List<String>> sortPartitionFieldsByEntity) {
        return new ResolvedModuleUiDescriptor(
                ResolvedModuleUiDescriptor.SCHEMA_VERSION,
                definition.moduleAlias(),
                moduleKind,
                title,
                definition.actions().stream()
                        .map(ModuleUiDescriptorCompiler::compileAction)
                        .toList(),
                defaultRecordLabelField,
                List.of(),
                compilePage(definition.page(), definition.pageActions(), definition.managedActions(), optionFields, referenceFields, referenceSummaryFields, fieldTypes, fieldControls,
                        sortPartitionFieldsByEntity),
                definition.defaultEditor() == null ? null : compileView(definition.defaultEditor(), optionFields,
                        referenceFields, referenceSummaryFields, fieldTypes, fieldControls),
                definition.editorSurfaces().stream().map(surface ->
                        new ResolvedEditorSurfaceDescriptor(surface.key(), compileView(surface.editor(), optionFields,
                                referenceFields, referenceSummaryFields, fieldTypes, fieldControls))).toList(),
                compileEditorContributions
                        ? definition.editorContributions().stream().map(contribution ->
                        new ResolvedPageDetailEditorContribution(contribution.resource(), compileRelationEditorView(contribution.editor(),
                                optionFields, referenceFields, referenceSummaryFields, fieldTypes, fieldControls,
                                relationOptionFields, relationReferenceFields))).toList()
                        : List.of(),
                List.of(), definition.sourceTexts()
        );
    }

    private static ResolvedViewDescriptor compileRelationEditorView(
            ViewDefinition editor,
            Map<String, ResolvedOptionFieldDescriptor> optionFields,
            Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
            Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
            Map<ViewFieldRef, FieldValueType> fieldTypes,
            Map<String, ResolvedFieldControlDescriptor> fieldControls,
            Map<ViewFieldRef, ResolvedOptionFieldDescriptor> relationOptionFields,
            Map<ViewFieldRef, ResolvedReferenceFieldDescriptor> relationReferenceFields) {
        if (relationOptionFields.isEmpty() && relationReferenceFields.isEmpty()) {
            return compileView(editor, optionFields, referenceFields, referenceSummaryFields, fieldTypes, fieldControls);
        }
        Map<String, ResolvedOptionFieldDescriptor> scopedOptions = new LinkedHashMap<>();
        Map<String, ResolvedReferenceFieldDescriptor> scopedReferences = new LinkedHashMap<>();
        for (ViewFieldDefinition field : editor.fields()) {
            ViewFieldRef ref = field.fieldRef();
            ResolvedOptionFieldDescriptor option = relationOptionFields.get(ref);
            if (option != null) scopedOptions.put(ref.fieldName(), option);
            ResolvedReferenceFieldDescriptor reference = relationReferenceFields.get(ref);
            if (reference != null) scopedReferences.put(ref.fieldName(), reference);
        }
        return compileView(editor, scopedOptions, scopedReferences, referenceSummaryFields, fieldTypes, fieldControls, true);
    }

    private static List<ResolvedDetailRelationDescriptor> staticDetailRelations(StaticModuleDefinition definition,
                                                                                  ResolvedModuleUiDescriptor descriptor) {
        String sourceEntityAlias = definition.entities().isEmpty() ? null : definition.entities().getFirst().alias();
        if (sourceEntityAlias == null) {
            if (definition.uiDefinition() != null && !definition.uiDefinition().detailRelations().isEmpty()) {
                throw new IllegalArgumentException("static detail relation requires a declared source entity");
            }
            return List.of();
        }
        List<PageDetailRelationDefinition> definitions = definition.uiDefinition() == null
                ? List.of() : definition.uiDefinition().detailRelations();
        return definitions.stream().map(relation -> {
            boolean targetExists = definition.entities().stream()
                    .anyMatch(entity -> relation.targetEntityAlias().equals(entity.alias()));
            if (!targetExists) {
                throw new IllegalArgumentException("static detail relation target entity is not declared by model facts: "
                        + relation.targetEntityAlias());
            }
            ResolvedDetailRelationListProjection listProjection = relation.managedQuery() || relation.embedded()
                    ? relationListProjection(descriptor, relation) : null;
            ResolvedDetailRelationQueryContract queryContract = !relation.managedQuery() ? null
                    : managedDetailRelationQueryContract(definition, relation, listProjection);
            ResolvedDetailRelationMutationContract mutationContract = relation.mutation() == null ? null
                    : managedDetailRelationMutationContract(definition, relation);
            ResolvedDetailRelationParentConstraint parentConstraint = relation.parentConstraint() == null ? null
                    : new ResolvedDetailRelationParentConstraint(relation.parentConstraint().fieldName(),
                    relation.parentConstraint().expectedValue());
            return new ResolvedDetailRelationDescriptor(relation.code(), relation.title(), relation.readOnly(),
                    definition.moduleAlias(), sourceEntityAlias, definition.moduleAlias(), relation.targetEntityAlias(),
                    relation.parentBinding(), queryContract, mutationContract, parentConstraint,
                    new net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationEditing(
                            net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationEditing.Mode.valueOf(
                                    relation.editing().mode().name()),
                            net.ximatai.muyun.spring.platform.ui.ResolvedDetailRelationEditing.SaveMode.valueOf(
                                    relation.editing().saveMode().name()),
                            relation.editing().recycleBinEnabled()),
                    relation.refreshOnDetailReload(), relation.embedded() ? relation.code() : null,
                    listProjection, compileRelationFormComputeRules(descriptor, relation, listProjection), resolvedRule(relation.visible()));
        }).toList();
    }

    /**
     * Compiles embedded-relation formulas through the same FormulaEngine profile as main-form
     * calculations. The relation declaration supplies the event wiring; the expression remains
     * the single source of target and guard semantics for browser and server execution.
     */
    private static List<ResolvedRelationFormComputeRuleDescriptor> compileRelationFormComputeRules(
            ResolvedModuleUiDescriptor descriptor,
            PageDetailRelationDefinition relation,
            ResolvedDetailRelationListProjection listProjection) {
        if (relation.formComputeRules().isEmpty()) return List.of();
        Set<String> relationFields = listProjection == null ? Set.of() : listProjection.fields().stream()
                .map(ResolvedDetailRelationListField::fieldName).collect(java.util.stream.Collectors.toSet());
        Map<String, ResolvedViewFieldDescriptor> editorFields = relationEditorFields(descriptor, relation);
        Set<String> codes = new LinkedHashSet<>();
        ArrayList<ResolvedRelationFormComputeRuleDescriptor> resolved = new ArrayList<>();
        for (AggregateChildFormulaDefinition definition : relation.formComputeRules()) {
            if (!relation.code().equals(definition.relationCode())) {
                throw new IllegalArgumentException("aggregate child formula relation must match detail relation: "
                        + definition.relationCode() + " != " + relation.code());
            }
            var rule = definition.rule();
            if (!codes.add(rule.id())) {
                throw new IllegalArgumentException("duplicate relation form compute rule: " + relation.code() + "." + rule.id());
            }
            FormulaProgram program;
            try {
                program = FORMULA_ENGINE.compileRelationFormComputeProgram(rule.expression(), relation.code());
            } catch (FormulaEvaluationException exception) {
                throw new IllegalArgumentException("relation form compute rule must be a FormulaEngine FORM_COMPUTE expression: "
                        + relation.code() + "." + rule.id(), exception);
            }
            String targetField = relationTargetField(program, rule.id());
            if (!relationFields.contains(targetField)) {
                throw new IllegalArgumentException("relation form compute target field must be declared by its editor: "
                        + relation.code() + "." + targetField);
            }
            ResolvedViewFieldDescriptor target = editorFields.get(targetField);
            if (target == null) {
                throw new IllegalArgumentException("relation form compute target field must be declared by its editor: "
                        + relation.code() + "." + targetField);
            }
            if (Boolean.TRUE.equals(target.readOnly().constant())) {
                throw new IllegalArgumentException("relation form compute target field must be writable: "
                        + relation.code() + "." + targetField);
            }
            requirePortableRelationComputeType(target, "target", relation, rule.id());
            for (String trigger : definition.triggerFields()) {
                if (!relationFields.contains(trigger)) {
                    throw new IllegalArgumentException("relation form compute trigger field must be declared by its editor: "
                            + relation.code() + "." + trigger);
                }
                ResolvedViewFieldDescriptor triggerField = editorFields.get(trigger);
                if (triggerField == null) {
                    throw new IllegalArgumentException("relation form compute trigger field must be declared by its editor: "
                            + relation.code() + "." + trigger);
                }
                requirePortableRelationComputeType(triggerField, "trigger", relation, rule.id());
            }
            for (String field : program.referencedFields()) {
                if (!relationFields.contains(field)) {
                    throw new IllegalArgumentException("relation form compute expression may only reference fields declared by its editor: "
                            + relation.code() + "." + rule.id() + "." + field);
                }
                ResolvedViewFieldDescriptor input = editorFields.get(field);
                if (input == null) {
                    throw new IllegalArgumentException("relation form compute expression may only reference fields declared by its editor: "
                            + relation.code() + "." + rule.id() + "." + field);
                }
                requirePortableRelationComputeType(input, "input", relation, rule.id());
            }
            resolved.add(new ResolvedRelationFormComputeRuleDescriptor(rule.id(), program,
                    targetField, target.valueType().name(), definition.triggerFields()));
        }
        return List.copyOf(resolved);
    }

    private static Map<String, ResolvedViewFieldDescriptor> relationEditorFields(
            ResolvedModuleUiDescriptor descriptor, PageDetailRelationDefinition relation) {
        ResolvedPageDetailEditorContribution editor = descriptor.editorContributions().stream()
                .filter(candidate -> candidate.resource().equals(relation.targetEntityAlias()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException(
                        "detail relation requires an editor contribution: " + relation.code()));
        return editor.editor().fields().stream()
                .collect(java.util.stream.Collectors.toMap(field -> field.fieldRef().fieldName(), field -> field,
                        (left, ignored) -> left, LinkedHashMap::new));
    }

    private static void requirePortableRelationComputeType(ResolvedViewFieldDescriptor field,
                                                           String role,
                                                           PageDetailRelationDefinition relation,
                                                           String ruleCode) {
        if (field.valueType() == null || field.valueType() == FieldValueType.JSON) {
            throw new IllegalArgumentException("relation form compute " + role
                    + " field requires a portable non-JSON value type: " + relation.code() + "." + ruleCode
                    + "." + field.fieldRef().fieldName());
        }
    }

    private static String relationTargetField(FormulaProgram program, String code) {
        FormulaNode root = program.root();
        if (root.kind() != FormulaNode.Kind.ASSIGN || root.arguments().size() < 2
                || root.arguments().size() > 3 || root.arguments().getFirst().kind() != FormulaNode.Kind.OTHERS
                || root.arguments().getFirst().field() == null) {
            throw new IllegalArgumentException("relation form compute must assign others(...): " + code);
        }
        return root.arguments().getFirst().field();
    }

    private static ResolvedDetailRelationListProjection relationListProjection(
            ResolvedModuleUiDescriptor descriptor, PageDetailRelationDefinition relation) {
        ResolvedPageDetailEditorContribution editor = descriptor.editorContributions().stream()
                .filter(candidate -> candidate.resource().equals(relation.targetEntityAlias()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException(
                        "detail relation requires an editor contribution: " + relation.code()));
        Map<String, ResolvedViewFieldDescriptor> fieldsByName = editor.editor().fields().stream()
                .collect(java.util.stream.Collectors.toMap(field -> field.fieldRef().fieldName(),
                        java.util.function.Function.identity(), (left, ignored) -> left, LinkedHashMap::new));
        List<ResolvedViewFieldDescriptor> selected = relation.listFields().isEmpty()
                ? List.copyOf(fieldsByName.values())
                : relation.listFields().stream().map(fieldName -> {
                    ResolvedViewFieldDescriptor field = fieldsByName.get(fieldName);
                    if (field == null) {
                        throw new IllegalArgumentException("detail relation list field is unavailable: "
                                + relation.code() + "." + fieldName);
                    }
                    return field;
                }).toList();
        List<ResolvedDetailRelationListField> fields = selected.stream()
                .map(field -> new ResolvedDetailRelationListField(field.fieldRef().fieldName(), field.label(),
                        null, field.fieldControl() == null ? null : field.fieldControl().alias(),
                        field.valueType() == null ? null : field.valueType().name(),
                        relationColumnWidth(field.width()), field.align(), field.maxDisplayLines(),
                        field.reference() == null ? null : field.reference().titleField()))
                .map(relation::applyColumnProperties)
                .toList();
        return new ResolvedDetailRelationListProjection(null, fields);
    }

    private static ResolvedDetailRelationQueryContract managedDetailRelationQueryContract(
            StaticModuleDefinition definition, PageDetailRelationDefinition relation,
            ResolvedDetailRelationListProjection listProjection) {
        String actionCode = requireRelationAction(definition, relation, "query");
        return new ResolvedDetailRelationQueryContract(null, null, null,
                relation.pagination().pageable(), false,
                listProjection,
                net.ximatai.muyun.spring.ability.query.QuerySchema.from(
                        net.ximatai.muyun.spring.ability.query.QueryDescriptor.builder(relation.targetEntityAlias()).build()),
                true, actionCode, relation.pagination().pageSize(), relation.pagination().pageSizeOptions());
    }

    private static net.ximatai.muyun.spring.platform.ui.ResolvedUiRule<Boolean> resolvedRule(
            UiRule<Boolean> rule) {
        if (rule == null) {
            return net.ximatai.muyun.spring.platform.ui.ResolvedUiRule.constant(Boolean.TRUE);
        }
        return new net.ximatai.muyun.spring.platform.ui.ResolvedUiRule<>(rule.constant(),
                rule.formula() == null ? null : new net.ximatai.muyun.spring.platform.ui.ResolvedUiFormula(
                        rule.formula().expression(), rule.formula().program()));
    }

    private static Integer relationColumnWidth(String width) {
        if (width == null || width.isBlank()) return null;
        String normalized = width.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalized.endsWith("px")) normalized = normalized.substring(0, normalized.length() - 2).trim();
        try {
            int pixels = Integer.parseInt(normalized);
            if (pixels < 1) throw new IllegalArgumentException("relation column width must be positive: " + width);
            return pixels;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("relation column width must use pixels: " + width, exception);
        }
    }

    private static ResolvedDetailRelationMutationContract managedDetailRelationMutationContract(
            StaticModuleDefinition definition, PageDetailRelationDefinition relation) {
        PageDetailRelationMutationDefinition mutation = relation.mutation();
        return new ResolvedDetailRelationMutationContract(
                mutation.createAllowed(), mutation.updateAllowed(), mutation.deleteAllowed(),
                mutation.createAllowed() ? requireRelationAction(definition, relation, "create") : null,
                mutation.updateAllowed() ? requireRelationAction(definition, relation, "update") : null,
                mutation.deleteAllowed() ? requireRelationAction(definition, relation, "delete") : null);
    }

    private static String requireRelationAction(StaticModuleDefinition definition,
                                                PageDetailRelationDefinition relation,
                                                String operation) {
        String actionCode = relation.targetEntityAlias() + "_" + operation;
        boolean declared = definition.actions().stream().anyMatch(action -> action.actionCode().equals(actionCode));
        if (!declared) {
            throw new IllegalArgumentException("managed detail relation requires contributed action: "
                    + definition.moduleAlias() + "." + actionCode);
        }
        return actionCode;
    }

    private static ResolvedModulePageDescriptor compilePage(ModulePageDefinition page, List<PageActionDefinition> pageActions, boolean managedActions,
                                                            Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                            Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                            Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
                                                            Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                            Map<String, ResolvedFieldControlDescriptor> fieldControls,
                                                            Map<String, List<String>> sortPartitionFieldsByEntity) {
        if (page == null) return null;
        return switch (page) {
            case FlatManagementPageDefinition flat -> {
                if (flat.navigator() != null) {
                    validateNavigator(flat.navigator(), referenceFields, "page navigator", editorFieldNames(flat.detail()), false);
                }
                yield new ResolvedModulePageDescriptor(
                    flat.template(), ResolvedPageExplorerDescriptor.from(flat.explorer()),
                    ResolvedPageNavigatorDescriptor.from(flat.navigator()), null, null,
                    detail(flat.detail(), optionFields, referenceFields, referenceSummaryFields, fieldTypes, fieldControls),
                    List.copyOf(flat.traits().values()), flat.quickSearchFields(), resolvedPageActions(pageActions, managedActions), managedActions);
            }
            case ListDetailCardPageDefinition card -> {
                if (card.navigator() != null) {
                    validateNavigator(card.navigator(), referenceFields, "page navigator", editorFieldNames(card.detail()), false);
                }
                yield new ResolvedModulePageDescriptor(card.template(), null,
                        ResolvedPageNavigatorDescriptor.from(card.navigator()),
                        new ResolvedPageListDescriptor(card.list().searchPlaceholder(),
                                compileView(card.list().list(), optionFields, referenceFields,
                                        referenceSummaryFields, fieldTypes, fieldControls),
                                pageText(card.list().title()), pageText(card.list().subtitle()),
                                card.list().relationExpansions().stream()
                                        .map(expansion -> new ResolvedPageListRelationExpansionDescriptor(
                                                expansion.relationCode(), expansion.fields()))
                                        .toList(),
                                card.list().persistentQueryControls().stream()
                                        .map(ResolvedPageListPersistentQueryControlDescriptor::from)
                                        .toList(),
                                card.list().querySummaries().stream()
                                        .map(ResolvedPageListQuerySummaryDescriptor::from)
                                .toList()), null,
                        detail(card.detail(), optionFields, referenceFields, referenceSummaryFields, fieldTypes, fieldControls),
                        List.copyOf(card.traits().values()), card.quickSearchFields(), resolvedPageActions(pageActions, managedActions), managedActions);
            }
            case TreeManagementPageDefinition tree -> {
                if (tree.navigator() != null) {
                    validateNavigator(tree.navigator(), referenceFields, "page navigator", editorFieldNames(tree.detail()), true);
                }
                validateTreeResource(tree.treeResource(), tree.navigator());
                yield new ResolvedModulePageDescriptor(tree.template(), ResolvedPageExplorerDescriptor.from(tree.explorer()),
                        ResolvedPageNavigatorDescriptor.from(tree.navigator()), null,
                        ResolvedPageTreeResourceDescriptor.from(tree.treeResource(),
                                sortPartitionFields(tree.treeResource(), sortPartitionFieldsByEntity)),
                        detail(tree.detail(), optionFields, referenceFields, referenceSummaryFields, fieldTypes, fieldControls),
                        List.copyOf(tree.traits().values()), tree.quickSearchFields(), resolvedPageActions(pageActions, managedActions), managedActions);
            }
        };
    }

    private static List<ResolvedPageActionDescriptor> resolvedPageActions(List<PageActionDefinition> actions, boolean managedActions) {
        return (actions == null ? List.<PageActionDefinition>of() : actions).stream()
                .map(action -> new ResolvedPageActionDescriptor(action.actionCode(), action.anchor(), action.title(),
                        managedActions ? PageActionOperation.resolve(action.actionCode(), action.anchor()) : null,
                        null, action.statusMode()))
                .toList();
    }

    private static ResolvedPageTextDescriptor pageText(PageTextDefinition definition) {
        if (definition == null) return null;
        if (definition.text() != null) return new ResolvedPageTextDescriptor(definition.text(), null);
        FormulaProgram program = FORMULA_ENGINE.compilePageTextProgram(definition.expression());
        if (!PAGE_TEXT_FIELDS.containsAll(program.referencedFields())) {
            throw new IllegalArgumentException("page text may reference only " + PAGE_TEXT_FIELDS);
        }
        return new ResolvedPageTextDescriptor(null, program);
    }

    private static void validateTreeResource(PageTreeResourceDefinition resource, PageNavigatorDefinition navigator) {
        if (resource == null) return;
        if (navigator == null || navigator.levels().stream().noneMatch(level -> level.key().equals(resource.scopeNavigatorKey()))) {
            throw new IllegalArgumentException("tree resource scope navigator is not declared: " + resource.scopeNavigatorKey());
        }
    }

    private static void validateTreeResourceMainEntity(ModulePageDefinition page, List<EntityDefinition> entities) {
        if (!(page instanceof TreeManagementPageDefinition tree) || tree.treeResource() == null) return;
        PageTreeResourceDefinition resource = tree.treeResource();
        if (entities != null && !entities.isEmpty() && resource.resource().equals(entities.getFirst().alias())) {
            throw new IllegalArgumentException("tree resource must be a contributed resource, not the page main entity: "
                    + resource.resource());
        }
    }

    private static void validateTreeResourceContribution(ResolvedModulePageDescriptor page,
                                                         List<ResolvedPageDetailEditorContribution> contributions) {
        if (page == null || page.treeResource() == null) return;
        String resource = page.treeResource().resource();
        if (contributions.stream().noneMatch(contribution -> contribution.resource().equals(resource))) {
            throw new IllegalArgumentException("tree resource requires an editor contribution: " + resource);
        }
        ResolvedPageDetailEditorContribution contribution = contributions.stream()
                .filter(candidate -> candidate.resource().equals(resource))
                .findFirst()
                .orElseThrow();
        boolean hasScopeField = contribution.editor().fields().stream()
                .anyMatch(field -> field.fieldRef().fieldName().equals(page.treeResource().scopeField()));
        if (!hasScopeField) {
            throw new IllegalArgumentException("tree resource editor must declare its scope field: resource="
                    + resource + ", field=" + page.treeResource().scopeField());
        }
    }

    private static Map<String, List<String>> sortPartitionFieldsByEntity(List<EntityDefinition> entities) {
        if (entities == null || entities.isEmpty()) return Map.of();
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (EntityDefinition entity : entities) {
            result.put(entity.alias(), entity.sortPartitionFields());
        }
        return Map.copyOf(result);
    }

    private static List<String> sortPartitionFields(PageTreeResourceDefinition resource,
                                                    Map<String, List<String>> sortPartitionFieldsByEntity) {
        if (resource == null) return List.of();
        List<String> fields = sortPartitionFieldsByEntity.get(resource.resource());
        if (fields == null) {
            throw new IllegalArgumentException("tree resource entity is not declared: " + resource.resource());
        }
        return fields;
    }

    private static void validateListRelationExpansions(ResolvedModulePageDescriptor page,
                                                       List<ResolvedDetailRelationDescriptor> detailRelations) {
        if (page == null || page.list() == null || page.list().relationExpansions().isEmpty()) {
            return;
        }
        for (ResolvedPageListRelationExpansionDescriptor expansion : page.list().relationExpansions()) {
            ResolvedDetailRelationDescriptor relation = detailRelations.stream()
                    .filter(candidate -> candidate.code().equals(expansion.relationCode()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "list relation expansion is not declared as a detail relation: " + expansion.relationCode()));
            if (relation.embeddedField() == null) {
                throw new IllegalArgumentException(
                        "list relation expansion currently requires an aggregate child relation: " + expansion.relationCode());
            }
            Set<String> availableFields = relation.listProjection().fields().stream()
                    .map(ResolvedDetailRelationListField::fieldName)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            if (!availableFields.containsAll(expansion.fields())) {
                throw new IllegalArgumentException(
                        "list relation expansion fields must belong to its declared relation projection: "
                                + expansion.relationCode());
            }
        }
    }

    private static ResolvedPageDetailDescriptor detail(PageDetailDefinition detail,
                                                       Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                       Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                       Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
                                                       Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                       Map<String, ResolvedFieldControlDescriptor> fieldControls) {
        return new ResolvedPageDetailDescriptor(detail.emptyDescription(), detail.createTitle(),
                detail.display() == null ? null : compileView(detail.display(), optionFields, referenceFields,
                        referenceSummaryFields, fieldTypes, fieldControls),
                detail.editor() == null ? null : compileView(detail.editor(), optionFields, referenceFields,
                        referenceSummaryFields, fieldTypes, fieldControls),
                detail.workspaceView() == null ? null
                        : new ResolvedPageDetailWorkspaceViewDescriptor(detail.workspaceView().type()),
                detail.showSystemInfo());
    }

    private static void validateNavigator(PageNavigatorDefinition navigator,
                                          Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                          String moduleAlias,
                                          Set<String> editorFieldNames,
                                          boolean treeParentPickerAllowed) {
        for (PageContextBindingDefinition binding : navigator.contextBindings()) {
            if (binding.source() != PageContextSource.NAVIGATOR
                    || (binding.target() != PageContextTarget.LIST_QUERY
                    && binding.target() != PageContextTarget.PICKER_QUERY)) continue;
            PageNavigatorLevelDefinition level = navigator.levels().stream()
                    .filter(candidate -> candidate.key().equals(binding.sourceKey())).findFirst().orElseThrow();
            ResolvedReferenceFieldDescriptor reference = referenceFields.get(binding.targetKey());
            if (binding.target() == PageContextTarget.PICKER_QUERY) {
                if (!editorFieldNames.contains(binding.targetPickerFieldKey())) {
                    throw new IllegalArgumentException("picker-query target must be declared by the page editor: "
                            + moduleAlias + "." + binding.targetPickerFieldKey());
                }
                ResolvedReferenceFieldDescriptor picker = referenceFields.get(binding.targetPickerFieldKey());
                if (!(treeParentPickerAllowed
                        && PlatformAbilityFields.TREE_PARENT_FIELD.equals(binding.targetPickerFieldKey()))
                        && (picker == null || picker.cardinality()
                        != net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.ONE)) {
                    throw new IllegalArgumentException("picker-query target must be a single record reference: "
                            + moduleAlias + "." + binding.targetPickerFieldKey());
                }
            }
            if (isTenantScopeNavigator(level, binding)) {
                continue;
            }
            if (reference == null) {
                throw new IllegalArgumentException("navigator query field must be a reference: "
                        + moduleAlias + "." + binding.targetKey());
            }
            if (reference.cardinality() != net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.ONE) {
                throw new IllegalArgumentException("navigator query field must be a single reference: "
                        + moduleAlias + "." + binding.targetKey());
            }
            if (!level.sourceModuleAlias().equals(reference.targetModuleAlias())) {
                throw new IllegalArgumentException("navigator query reference target must match level source: "
                        + moduleAlias + "." + binding.targetKey());
            }
        }
    }

    private static Set<String> editorFieldNames(PageDetailDefinition detail) {
        if (detail == null || detail.editor() == null) {
            return Set.of();
        }
        return detail.editor().fields().stream()
                .map(field -> field.fieldRef().fieldName())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /**
     * {@code tenantId} is a standard scope field rather than a model-declared reference. A tenant
     * navigator is therefore the one platform-owned navigator binding that does not require an
     * {@code @ReferenceTo} declaration on every tenant-scoped entity.
     */
    private static boolean isTenantScopeNavigator(PageNavigatorLevelDefinition level,
                                                  PageContextBindingDefinition binding) {
        return StandardEntitySchema.TENANT_ID_FIELD.equals(binding.targetKey())
                && "iam.tenant".equals(level.sourceModuleAlias());
    }

    private static ResolvedUiActionDescriptor compileAction(UiActionDefinition action) {
        UiActionConfirmationDefinition confirmation = action.confirmation();
        return new ResolvedUiActionDescriptor(
                action.actionCode(),
                confirmation == null ? null : new ResolvedUiActionConfirmationDescriptor(
                        ResolvedUiActionConfirmationDescriptor.TYPED_TEXT,
                        confirmation.requiredField())
        );
    }

    public static void validate(ModuleUiDefinition definition, List<EntityDefinition> entities) {
        validate(definition, entities, Set.of());
    }

    static void validate(ModuleUiDefinition definition, List<EntityDefinition> entities,
                         Set<String> writeOnlyInputFields) {
        if (definition == null || entities == null || entities.isEmpty()) {
            return;
        }
        validateFields(definition, entities, definition.moduleAlias(), Set.of(),
                writeOnlyInputFields == null ? Set.of() : writeOnlyInputFields);
    }

    private static ResolvedViewDescriptor compileView(ViewDefinition view,
                                                      Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                      Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                      Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
                                                      Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                      Map<String, ResolvedFieldControlDescriptor> fieldControls) {
        return compileView(view, optionFields, referenceFields, referenceSummaryFields, fieldTypes,
                fieldControls, false);
    }

    private static ResolvedViewDescriptor compileView(ViewDefinition view,
                                                      Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                      Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                      Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
                                                      Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                      Map<String, ResolvedFieldControlDescriptor> fieldControls,
                                                      boolean relationFacts) {
        validateReferenceFormulaPaths(view, referenceFields);
        List<ResolvedViewFieldDescriptor> fields = view.fields().stream()
                .map(field -> compileField(view.viewKind(), field, optionFields, referenceFields,
                        referenceSummaryFields, fieldTypes, fieldControls, relationFacts))
                .toList();
        validateOverrideSources(view, fields);
        return new ResolvedViewDescriptor(
                view.viewCode(),
                view.viewKind(),
                view.clientType(),
                view.title(),
                fields,
                view.sourceUiConfigId(),
                view.formGroups().stream().map(group -> new ResolvedFormGroupDescriptor(
                        group.groupCode(), group.title(), group.subtitle(),
                        group.fields().stream().map(ViewFieldDefinition::fieldRef).toList())).toList(),
                compileFormComputeRules(view, fields),
                BusinessRuleFormProjection.compileDslValidationRules(view.viewCode(), fields, view.businessRules())
        );
    }

    /**
     * The inherited value is rendered from the same form payload. Requiring its source field in
     * the form keeps that payload explicit and turns a misspelled source into a compile-time
     * error instead of an ambiguous "not set" editor.
     */
    private static void validateOverrideSources(ViewDefinition view,
                                                List<ResolvedViewFieldDescriptor> fields) {
        if (view.viewKind() != ModuleViewKind.FORM) {
            return;
        }
        Set<String> declaredMainFields = fields.stream()
                .filter(field -> field.fieldRef().relationCode() == null)
                .map(field -> field.fieldRef().fieldName())
                .collect(java.util.stream.Collectors.toSet());
        for (ResolvedViewFieldDescriptor field : fields) {
            if (field.overrideOf() != null && !declaredMainFields.contains(field.overrideOf())) {
                throw new IllegalArgumentException("override source field must be declared by the same form: "
                        + view.viewCode() + "." + field.fieldRef().fieldName() + " -> " + field.overrideOf());
            }
        }
    }

    /**
     * WEB_UI formulas may only cross one explicitly exposed ONE-reference. The generic formula
     * grammar deliberately does not decide whether a dot denotes a child row or a reference;
     * that decision belongs to this model-aware descriptor compiler.
     */
    private static void validateReferenceFormulaPaths(ViewDefinition view,
                                                      Map<String, ResolvedReferenceFieldDescriptor> referenceFields) {
        if (view == null) {
            return;
        }
        Map<String, ResolvedReferenceFieldDescriptor> declaredReferences = referenceFields == null ? Map.of() : referenceFields;
        for (ViewFieldDefinition field : view.fields()) {
            validateReferenceFormulaPath(view, field.fieldRef().fieldName(), field.visible(), declaredReferences);
            validateReferenceFormulaPath(view, field.fieldRef().fieldName(), field.required(), declaredReferences);
            validateReferenceFormulaPath(view, field.fieldRef().fieldName(), field.readOnly(), declaredReferences);
        }
    }

    private static void validateReferenceFormulaPath(ViewDefinition view,
                                                     String ownerField,
                                                     UiRule<Boolean> rule,
                                                     Map<String, ResolvedReferenceFieldDescriptor> referenceFields) {
        if (rule == null || rule.formula() == null) return;
        for (String path : rule.formula().program().referencedFields()) {
            String[] segments = path.split("\\.");
            if (segments.length == 1) continue;
            ResolvedReferenceFieldDescriptor reference = referenceFields.get(segments[0]);
            if (reference == null) {
                throw new IllegalArgumentException("WEB_UI formula path source must be a declared reference: "
                        + view.viewCode() + "." + ownerField + "." + path);
            }
            if (reference.cardinality() != net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.ONE) {
                throw new IllegalArgumentException("WEB_UI formula path requires a ONE reference: "
                        + view.viewCode() + "." + ownerField + "." + path);
            }
            java.util.List<String> relativePath = java.util.Arrays.stream(segments).skip(1).toList();
            boolean selected = reference.selectionProjections().stream()
                    .anyMatch(projection -> projection.path().equals(relativePath));
            if (!selected) {
                throw new IllegalArgumentException("WEB_UI formula path is not an explicitly authorised reference selection projection: "
                        + view.viewCode() + "." + ownerField + "." + path);
            }
        }
    }

    /**
     * Turns a source declaration into a signed program only after verifying that it can operate on
     * this exact form. The browser therefore never receives a calculation for a hidden relation or
     * an immutable field.
     */
    private static List<ResolvedFormComputeRuleDescriptor> compileFormComputeRules(
            ViewDefinition view, List<ResolvedViewFieldDescriptor> fields) {
        if (view.formComputeRules().isEmpty()) return List.of();
        if (view.viewKind() != ModuleViewKind.FORM) {
            throw new IllegalArgumentException("form compute rules require a FORM view: " + view.viewCode());
        }
        Map<String, ResolvedViewFieldDescriptor> mainFields = fields.stream()
                .filter(field -> field.fieldRef().relationCode() == null)
                .collect(java.util.stream.Collectors.toMap(field -> field.fieldRef().fieldName(), field -> field,
                        (left, ignored) -> left, LinkedHashMap::new));
        if (mainFields.size() != fields.size()) {
            throw new IllegalArgumentException("form compute rules only support main-record fields: " + view.viewCode());
        }
        Set<String> codes = new LinkedHashSet<>();
        ArrayList<ResolvedFormComputeRuleDescriptor> resolved = new ArrayList<>();
        for (FormComputeRuleDefinition rule : view.formComputeRules()) {
            if (!codes.add(rule.code())) {
                throw new IllegalArgumentException("duplicate form compute rule code: " + view.viewCode() + "." + rule.code());
            }
            ResolvedViewFieldDescriptor target = mainFields.get(rule.targetField());
            if (target == null) {
                throw new IllegalArgumentException("form compute target field must be declared by the same form: "
                        + view.viewCode() + "." + rule.targetField());
            }
            if (Boolean.TRUE.equals(target.readOnly().constant())) {
                throw new IllegalArgumentException("form compute target field must be writable: "
                        + view.viewCode() + "." + rule.targetField());
            }
            requirePortableFormComputeType(target, "target", view, rule);
            for (String trigger : rule.triggerFields()) {
                if (!mainFields.containsKey(trigger)) {
                    throw new IllegalArgumentException("form compute trigger field must be declared by the same form: "
                            + view.viewCode() + "." + trigger);
                }
                if (rule.targetField().equals(trigger)) {
                    throw new IllegalArgumentException("form compute target field cannot trigger itself: "
                            + view.viewCode() + "." + rule.targetField());
                }
            }
            FormulaProgram program;
            try {
                program = FORMULA_ENGINE.compileFormComputeProgram(rule.expression());
            } catch (FormulaEvaluationException exception) {
                throw new IllegalArgumentException("form compute rule must be a FormulaEngine FORM_COMPUTE expression: "
                        + view.viewCode() + "." + rule.code() + ", " + exception.getMessage(), exception);
            }
            String assignedTarget = assignedTarget(program);
            if (!rule.targetField().equals(assignedTarget)) {
                throw new IllegalArgumentException("form compute rule target must match formula assignment: "
                        + view.viewCode() + "." + rule.code());
            }
            Set<String> inputFields = valueSideFields(program);
            for (String field : inputFields) {
                ResolvedViewFieldDescriptor input = mainFields.get(field);
                if (input == null) {
                    throw new IllegalArgumentException("form compute expression may only reference fields declared by the same form: "
                            + view.viewCode() + "." + field);
                }
                requirePortableFormComputeType(input, "input", view, rule);
            }
            if (inputFields.contains(rule.targetField())) {
                throw new IllegalArgumentException("form compute target field cannot reference itself: "
                        + view.viewCode() + "." + rule.targetField());
            }
            resolved.add(new ResolvedFormComputeRuleDescriptor(rule.code(), program, rule.targetField(),
                    target.valueType(), rule.triggerFields(), rule.writePolicy()));
        }
        return List.copyOf(resolved);
    }

    private static void requirePortableFormComputeType(ResolvedViewFieldDescriptor field,
                                                       String role,
                                                       ViewDefinition view,
                                                       FormComputeRuleDefinition rule) {
        if (field.valueType() == null || field.valueType() == FieldValueType.JSON) {
            throw new IllegalArgumentException("form compute " + role
                    + " field requires a portable non-JSON value type: " + view.viewCode() + "." + rule.code()
                    + "." + field.fieldRef().fieldName());
        }
    }

    private static String assignedTarget(FormulaProgram program) {
        FormulaNode root = program.root();
        if (root.kind() != FormulaNode.Kind.ASSIGN || root.arguments().size() != 2
                || root.arguments().getFirst().kind() != FormulaNode.Kind.FIELD) {
            return null;
        }
        return root.arguments().getFirst().field();
    }

    private static Set<String> valueSideFields(FormulaProgram program) {
        LinkedHashSet<String> fields = new LinkedHashSet<>();
        collectFields(program.root().arguments().get(1), fields);
        return Set.copyOf(fields);
    }

    private static void collectFields(FormulaNode node, Set<String> fields) {
        if (node == null) return;
        if (node.kind() == FormulaNode.Kind.FIELD && node.field() != null) {
            fields.add(node.field());
        }
        node.arguments().forEach(argument -> collectFields(argument, fields));
    }

    private static ResolvedViewFieldDescriptor compileField(ModuleViewKind viewKind,
                                                            ViewFieldDefinition field,
                                                            Map<String, ResolvedOptionFieldDescriptor> optionFields,
                                                            Map<String, ResolvedReferenceFieldDescriptor> referenceFields,
                                                            Map<String, ResolvedReferenceSummaryFieldDescriptor> referenceSummaryFields,
                                                            Map<ViewFieldRef, FieldValueType> fieldTypes,
                                                            Map<String, ResolvedFieldControlDescriptor> fieldControls,
                                                            boolean relationFacts) {
        ResolvedReferenceSummaryFieldDescriptor referenceSummary = field.fieldRef().relationCode() == null || relationFacts
                ? referenceSummaryFields.get(field.fieldRef().fieldName()) : null;
        ResolvedOptionFieldDescriptor option = field.fieldRef().relationCode() == null || relationFacts
                ? optionFields.get(field.fieldRef().fieldName()) : null;
        ResolvedReferenceFieldDescriptor reference = field.fieldRef().relationCode() == null || relationFacts
                ? referenceFields.get(field.fieldRef().fieldName()) : null;
        var platformPolicy = PlatformFieldPolicy.find(field.fieldRef().fieldName());
        if (platformPolicy != null && platformPolicy.composable() && platformPolicy.referenceModuleAlias() != null) {
            reference = new ResolvedReferenceFieldDescriptor(platformPolicy.referenceModuleAlias(),
                    net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.ONE,
                    platformPolicy.fieldName() + "Title", ReferencePickerMode.LIST);
        }
        FieldValueType resolvedValueType = valueType(field.fieldRef(), fieldTypes);
        validateBooleanStatus(viewKind, field);
        validateTagList(viewKind, field, referenceSummary);
        validateValuePresentation(viewKind, field, resolvedValueType);
        String resolvedUiType = resolvedUiType(viewKind, field, resolvedValueType, option, reference);
        validateOverride(viewKind, field, resolvedValueType, fieldTypes);
        return new ResolvedViewFieldDescriptor(
                field.fieldRef(),
                field.label(),
                field.visible(),
                field.required(),
                PlatformFieldPolicy.isAudit(field.fieldRef().fieldName())
                        ? UiRule.constant(true) : field.readOnly(),
                resolvedUiType,
                resolveFieldControl(viewKind, field.fieldRef(), resolvedUiType, resolvedValueType, field.valuePresentation(),
                        option, reference, fieldControls),
                resolvedValueType,
                field.valuePresentation(),
                field.width(),
                field.columnSpan(),
                field.align(),
                field.fixed(),
                field.booleanStatus(),
                option,
                reference,
                referenceSummary,
                field.maxDisplayLines(),
                field.treeRootTitle(),
                field.overrideOf(),
                field.assistantPolicy()
        );
    }

    /**
     * Override semantics are intentionally explicit: a nullable field cannot infer inheritance from its
     * name. The compiler validates form ownership and type compatibility whenever the source publishes types.
     */
    private static void validateOverride(ModuleViewKind viewKind,
                                         ViewFieldDefinition field,
                                         FieldValueType valueType,
                                         Map<ViewFieldRef, FieldValueType> fieldTypes) {
        String sourceField = field.overrideOf();
        if (sourceField == null) return;
        if (viewKind != ModuleViewKind.FORM || field.fieldRef().relationCode() != null) {
            throw new IllegalArgumentException("override field is supported only on main FORM fields: "
                    + field.fieldRef().fieldName());
        }
        if (sourceField.equals(field.fieldRef().fieldName())) {
            throw new IllegalArgumentException("override field cannot inherit itself: " + sourceField);
        }
        FieldValueType sourceType = fieldTypes.get(ViewFieldRef.main(sourceField));
        // Older source-compatible compiler entry points may not carry model field types. Form-level
        // source ownership is still validated after all fields are resolved.
        if (valueType != null && sourceType != null && sourceType != valueType) {
            throw new IllegalArgumentException("override field must have the same value type as its source: "
                    + field.fieldRef().fieldName());
        }
    }

    /**
     * Static DSL keeps its established {@code uiType} spelling, while the resolved descriptor
     * always carries the adapter-neutral execution fact. A missing or unsupported alias is a
     * compilation error rather than a browser-side text-input fallback.
     */
    private static ResolvedFieldControlDescriptor resolveFieldControl(ModuleViewKind viewKind,
                                                                       ViewFieldRef fieldRef,
                                                                       String uiType,
                                                                       FieldValueType valueType,
                                                                       FieldValuePresentation presentation,
                                                                       ResolvedOptionFieldDescriptor option,
                                                                       ResolvedReferenceFieldDescriptor reference,
                                                                       Map<String, ResolvedFieldControlDescriptor> fieldControls) {
        if (presentation != null) return null;
        String alias = uiType == null ? inferredControlAlias(valueType) : uiType;
        if (alias == null) return null;
        ResolvedFieldControlDescriptor descriptor = fieldControls.get(alias);
        if (descriptor == null) {
            // List and read-only projection renderers do not execute form controls.  Form fields,
            // however, must be executable before a static module starts or a dynamic UI publishes.
            if (viewKind != ModuleViewKind.FORM) return null;
            throw new IllegalArgumentException("unsupported field control alias: " + alias);
        }
        if ("duration_seconds".equals(alias) && (valueType != FieldValueType.INTEGER
                || !"NUMBER".equals(descriptor.rendererType()) || !"SCALAR".equals(descriptor.valueShape()))) {
            throw new IllegalArgumentException("duration_seconds requires INTEGER seconds storage: " + fieldRef.fieldName());
        }
        if ("cron".equals(alias) && ((valueType != null && valueType != FieldValueType.STRING && valueType != FieldValueType.TEXT)
                || !"TEXT".equals(descriptor.rendererType()) || !"SCALAR".equals(descriptor.valueShape()))) {
            throw new IllegalArgumentException("cron requires scalar text storage: " + fieldRef.fieldName());
        }
        if ("RICH_TEXT".equals(descriptor.rendererType())
                && ((valueType != FieldValueType.RICH_TEXT && valueType != FieldValueType.TEXT)
                || !"SCALAR".equals(descriptor.valueShape()))) {
            throw new IllegalArgumentException("rich_text requires scalar TEXT or RICH_TEXT storage: " + fieldRef.fieldName());
        }
        validateReferencePickerControl(fieldRef, descriptor, reference);
        validateDictionaryControl(fieldRef, descriptor, option);
        return descriptor;
    }

    /**
     * An explicit record-picker presentation requires the already-compiled reference contract.
     * Legacy tree-parent controls without a presentation keep their established path. Presentation remains a small adapter-neutral property: the compiler rejects choices that
     * cannot be fulfilled by the current candidate provider rather than letting the browser
     * widen a target query or silently substitute a different picker. SOURCE_FIELD uses the
     * source resolver; TARGET_NAVIGATOR uses the target's REFERENCE navigator endpoint.
     */
    private static void validateReferencePickerControl(ViewFieldRef fieldRef,
                                                       ResolvedFieldControlDescriptor descriptor,
                                                       ResolvedReferenceFieldDescriptor reference) {
        if (!"RECORD_PICKER".equals(descriptor.rendererType())) {
            return;
        }
        String presentation = descriptor.properties().get("presentation");
        if (presentation == null) {
            return;
        }
        if (reference == null) {
            throw new IllegalArgumentException("record picker field must declare a reference: " + fieldRef.fieldName());
        }
        if (!"DROPDOWN".equals(presentation) && !"DIALOG".equals(presentation)) {
            throw new IllegalArgumentException("record picker presentation must be DROPDOWN or DIALOG: "
                    + fieldRef.fieldName() + "." + presentation);
        }
        if (reference.pickerMode() == ReferencePickerMode.TREE) {
            throw new IllegalArgumentException("record picker presentation requires a non-tree reference: "
                    + fieldRef.fieldName());
        }
    }

    /**
     * Dictionary controls are intentionally not record-pickers with a different visual treatment.
     * Their source is a dictionary category and their persisted value remains the item code.  Keep
     * these facts at descriptor compilation so static startup and dynamic page publication fail
     * together instead of allowing the browser to reinterpret an enum or reference field.
     */
    private static void validateDictionaryControl(ViewFieldRef fieldRef,
                                                  ResolvedFieldControlDescriptor descriptor,
                                                  ResolvedOptionFieldDescriptor option) {
        String alias = descriptor.alias();
        boolean presetDictionaryControl = Set.of("dictionary_dropdown", "dictionary_multi_dropdown", "dictionary_dialog",
                "dictionary_multi_dialog", "dictionary_radio").contains(alias);
        boolean dictionaryRenderer = "DICTIONARY_PICKER".equals(descriptor.rendererType())
                || "DICTIONARY_RADIO_GROUP".equals(descriptor.rendererType());
        if (!presetDictionaryControl && dictionaryRenderer) {
            throw new IllegalArgumentException("dictionary renderer requires a platform dictionary control alias: "
                    + fieldRef.fieldName() + "." + alias);
        }
        if (!presetDictionaryControl) {
            return;
        }
        if (option == null) {
            throw new IllegalArgumentException("dictionary control requires an option binding: " + fieldRef.fieldName());
        }
        if (!OptionBinding.DICTIONARY_SOURCE.equals(option.binding().sourceType())) {
            throw new IllegalArgumentException("dictionary control requires a DICTIONARY option source: "
                    + fieldRef.fieldName());
        }
        boolean radio = "dictionary_radio".equals(alias);
        if (radio && option.selectionMode() == OptionSelectionMode.MULTIPLE) {
            throw new IllegalArgumentException("dictionary radio control does not support MULTIPLE selection: "
                    + fieldRef.fieldName());
        }
        boolean multiple = option.selectionMode() == OptionSelectionMode.MULTIPLE;
        boolean aliasSupportsMultiple = "dictionary_multi_dropdown".equals(alias)
                || "dictionary_multi_dialog".equals(alias);
        String expectedRenderer = switch (alias) {
            case "dictionary_dropdown" -> "SELECT";
            case "dictionary_multi_dropdown" -> "MULTI_SELECT";
            case "dictionary_dialog", "dictionary_multi_dialog" -> "DICTIONARY_PICKER";
            case "dictionary_radio" -> "DICTIONARY_RADIO_GROUP";
            default -> throw new IllegalStateException("unexpected dictionary control: " + alias);
        };
        String expectedShape = aliasSupportsMultiple ? "COLLECTION" : "SCALAR";
        if (aliasSupportsMultiple != multiple || !expectedShape.equals(descriptor.valueShape())
                || !expectedRenderer.equals(descriptor.rendererType())) {
            throw new IllegalArgumentException("dictionary control selection mode and value shape must match: "
                    + fieldRef.fieldName() + "." + alias);
        }
        if (radio) {
            String maxOptions = descriptor.properties().get("maxOptions");
            try {
                if (maxOptions == null || Integer.parseInt(maxOptions) <= 0) {
                    throw new IllegalArgumentException("dictionary radio maxOptions must be a positive integer: "
                            + fieldRef.fieldName());
                }
            } catch (NumberFormatException ignored) {
                throw new IllegalArgumentException("dictionary radio maxOptions must be a positive integer: "
                        + fieldRef.fieldName());
            }
        }
    }

    private static String inferredControlAlias(FieldValueType valueType) {
        if (valueType == null) return "text";
        return switch (valueType) {
            case BOOLEAN -> "switch";
            case TEXT -> "textarea";
            case RICH_TEXT -> "rich_text";
            case INTEGER -> "integer";
            case LONG, DECIMAL -> "number";
            case DATE -> "date";
            case TIMESTAMP, ZONED_TIMESTAMP -> "datetime";
            case JSON -> "json";
            default -> "text";
        };
    }

    /**
     * Editable business booleans share the standard switch control by default. Lifecycle enablement is a
     * platform capability rather than an ordinary field, so it keeps its dedicated status control.
     */
    private static String resolvedUiType(ModuleViewKind viewKind,
                                         ViewFieldDefinition field,
                                         FieldValueType valueType,
                                         ResolvedOptionFieldDescriptor option,
                                         ResolvedReferenceFieldDescriptor reference) {
        if (field.uiType() != null) {
            return field.uiType();
        }
        // A reference is a semantic relationship, not an editable ID string. The renderer
        // resolves its single/multiple presentation from the reference cardinality.
        if (viewKind == ModuleViewKind.FORM && reference != null) {
            return "recordPicker";
        }
        if (viewKind == ModuleViewKind.FORM && option != null) {
            return option.selectionMode() == OptionSelectionMode.MULTIPLE ? "multi_select" : "select";
        }
        if (viewKind != ModuleViewKind.FORM || valueType != FieldValueType.BOOLEAN) {
            return null;
        }
        return PlatformAbilityFields.ENABLED_FIELD.equals(field.fieldRef().fieldName()) ? "enabledStatus" : "switch";
    }

    private static void validateValuePresentation(ModuleViewKind viewKind,
                                                  ViewFieldDefinition field,
                                                  FieldValueType valueType) {
        if (field.valuePresentation() != FieldValuePresentation.FILE_SIZE) {
            return;
        }
        if (valueType != null && valueType != FieldValueType.LONG) {
            throw new IllegalArgumentException("file size presentation requires LONG field: "
                    + field.fieldRef().fieldName());
        }
        if (viewKind == ModuleViewKind.FORM && !Boolean.TRUE.equals(field.readOnly().constant())) {
            throw new IllegalArgumentException("file size presentation must be read-only in FORM views: "
                    + field.fieldRef().fieldName());
        }
    }

    private static FieldValueType valueType(ViewFieldRef fieldRef,
                                            Map<ViewFieldRef, FieldValueType> fieldTypes) {
        FieldValueType direct = fieldTypes.get(fieldRef);
        if (direct != null) {
            return direct;
        }
        return fieldTypes.entrySet().stream()
                .filter(entry -> java.util.Objects.equals(entry.getKey().relationCode(), fieldRef.relationCode()))
                .filter(entry -> entry.getKey().fieldName().equals(fieldRef.fieldName()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseGet(() -> STANDARD_FIELD_TYPES.get(fieldRef.fieldName()));
    }

    private static Map<ViewFieldRef, FieldValueType> fieldTypes(List<EntityDefinition> entities) {
        if (entities == null || entities.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<ViewFieldRef, FieldValueType> types = new LinkedHashMap<>();
        for (int index = 0; index < entities.size(); index++) {
            EntityDefinition entity = entities.get(index);
            String relationCode = index == 0 ? null : entity.alias();
            for (FieldDefinition field : entity.fields()) {
                types.put(fieldRef(relationCode, field.fieldName()), FieldValueType.from(field.type()));
            }
            STANDARD_FIELD_TYPES.forEach((fieldName, fieldType) ->
                    types.putIfAbsent(fieldRef(relationCode, fieldName), fieldType));
        }
        return Map.copyOf(types);
    }

    private static ViewFieldRef fieldRef(String relationCode, String fieldName) {
        return relationCode == null ? ViewFieldRef.main(fieldName) : ViewFieldRef.relation(relationCode, fieldName);
    }

    private static List<ResolvedFileReferenceFieldDescriptor> fileReferences(List<EntityDefinition> entities,
                                                                              ModuleUiDefinition uiDefinition) {
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }
        ArrayList<ResolvedFileReferenceFieldDescriptor> resolved = new ArrayList<>();
        Set<ViewFieldRef> exposedFields = uiDefinition == null ? Set.of() : declaredViews(uiDefinition).stream()
                .flatMap(view -> view.fields().stream()).map(ViewFieldDefinition::fieldRef).collect(java.util.stream.Collectors.toSet());
        for (int index = 0; index < entities.size(); index++) {
            EntityDefinition entity = entities.get(index);
            String relationCode = index == 0 ? null : entity.alias();
            entity.fileReferences().forEach((fieldName, definition) -> {
                ViewFieldRef reference = fieldRef(relationCode, fieldName);
                if (exposedFields.contains(reference)) resolved.add(ResolvedFileReferenceFieldDescriptor.from(reference, definition));
            });
        }
        return List.copyOf(resolved);
    }

    private static Map<String, FieldValueType> standardFieldTypes() {
        return Map.ofEntries(
                Map.entry(StandardEntitySchema.ID_FIELD, FieldValueType.STRING),
                Map.entry(ALIAS_FIELD, FieldValueType.STRING),
                Map.entry(StandardEntitySchema.TENANT_ID_FIELD, FieldValueType.STRING),
                Map.entry(StandardEntitySchema.VERSION_FIELD, FieldValueType.INTEGER),
                Map.entry(StandardEntitySchema.DELETED_FIELD, FieldValueType.BOOLEAN),
                Map.entry(StandardEntitySchema.DELETED_AT_FIELD, FieldValueType.TIMESTAMP),
                Map.entry(StandardEntitySchema.DELETED_BY_FIELD, FieldValueType.STRING),
                Map.entry(StandardEntitySchema.CREATED_BY_FIELD, FieldValueType.STRING),
                Map.entry(StandardEntitySchema.CREATED_AT_FIELD, FieldValueType.TIMESTAMP),
                Map.entry(StandardEntitySchema.UPDATED_BY_FIELD, FieldValueType.STRING),
                Map.entry(StandardEntitySchema.UPDATED_AT_FIELD, FieldValueType.TIMESTAMP)
        );
    }

    private static void validateBooleanStatus(ModuleViewKind viewKind, ViewFieldDefinition field) {
        if (!"booleanStatus".equals(field.uiType()) || viewKind != ModuleViewKind.FORM) {
            return;
        }
        if (!Boolean.TRUE.equals(field.readOnly().constant())) {
            throw new IllegalArgumentException("booleanStatus UI field must be read-only in FORM views: "
                    + field.fieldRef().fieldName());
        }
    }


    private static void validateTagList(ModuleViewKind viewKind,
                                        ViewFieldDefinition field,
                                        ResolvedReferenceSummaryFieldDescriptor referenceSummary) {
        if (!"tagList".equals(field.uiType())) {
            return;
        }
        if (viewKind != ModuleViewKind.LIST) {
            throw new IllegalArgumentException("tagList UI field is only supported in LIST views: "
                    + field.fieldRef().fieldName());
        }
        if (referenceSummary == null) {
            throw new IllegalArgumentException("tagList UI field must be a structured reference summary: "
                    + field.fieldRef().fieldName());
        }
        if (referenceSummary.cardinality() != net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.MANY) {
            throw new IllegalArgumentException("tagList UI field must use a MANY reference summary: "
                    + field.fieldRef().fieldName());
        }
        if (!referenceSummary.includes("title")) {
            throw new IllegalArgumentException("tagList reference summary must include title: "
                    + field.fieldRef().fieldName());
        }
    }

    private static Map<String, ResolvedReferenceFieldDescriptor> staticReferenceFields(String moduleAlias,
                                                                                         Class<?> modelClass,
                                                                                         Function<String, ReferencePickerMode> pickerModeResolver) {
        if (modelClass == null) {
            return Map.of();
        }
        java.util.stream.Stream<Map.Entry<String, net.ximatai.muyun.spring.ability.reference.ReferencePlan>> declared =
                StaticReferenceResolver.rules(modelClass).stream()
                        .map(rule -> Map.entry(rule.plan().sourceField(), rule.plan()));
        java.util.stream.Stream<Map.Entry<String, net.ximatai.muyun.spring.ability.reference.ReferencePlan>> discriminated =
                StaticReferenceResolver.discriminatedValuePlans(modelClass).stream()
                        .flatMap(plan -> plan.cases().stream())
                        .filter(plan -> plan.reference() != null)
                        .map(plan -> Map.entry(plan.reference().sourceField(), plan.reference()));
        java.util.stream.Stream<Map.Entry<String, ResolvedReferenceFieldDescriptor>> standardScope =
                java.util.stream.Stream.of(Map.entry(StandardEntitySchema.TENANT_ID_FIELD,
                        new ResolvedReferenceFieldDescriptor("iam.tenant",
                                net.ximatai.muyun.spring.ability.reference.ReferenceCardinality.ONE,
                                StandardEntitySchema.TENANT_TITLE_FIELD, pickerModeResolver.apply("iam.tenant"))));
        Map<String, ResolvedReferenceFieldDescriptor> declaredReferences = java.util.stream.Stream.concat(declared, discriminated)
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        entry -> {
                            net.ximatai.muyun.spring.ability.reference.ReferencePlan plan = entry.getValue();
                            return new ResolvedReferenceFieldDescriptor(plan.target().qualifiedName(), plan.cardinality(),
                                referenceTitleField(modelClass, plan.sourceField()),
                                pickerModeResolver.apply(plan.target().qualifiedName()),
                                ReferenceCandidateDelivery.SOURCE_FIELD,
                                "/platform.module/" + moduleAlias + "/references/"
                                        + plan.sourceField() + "/resolve",
                                plan.candidateDependencies(),
                                plan.selectionProjections().stream()
                                        .map(ResolvedReferenceSelectionProjectionDescriptor::new).toList(),
                                plan.projections().stream()
                                        .map(projection -> new ResolvedReferenceDisplayProjectionDescriptor(
                                                projection.targetField(), projection.outputField()))
                                        .toList());
                        },
                        (left, right) -> left
                ));
        return java.util.stream.Stream.concat(declaredReferences.entrySet().stream(), standardScope)
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (declaredReference, standardReference) -> declaredReference));
    }

    /**
     * A direct {@code @ReferenceLoad(source = "…", field = "title")} is the canonical
     * read-side label for a scalar reference. Deliver its output field so detail views
     * can render the resolved label without a second client request.
     */
    private static String referenceTitleField(Class<?> modelClass, String sourceField) {
        String directTitle = StaticReferenceResolver.rules(modelClass).stream()
                .filter(rule -> rule.plan().sourceField().equals(sourceField))
                .flatMap(rule -> rule.plan().projections().stream())
                .filter(projection -> "title".equals(projection.targetField()))
                .map(ReferenceProjection::outputField)
                .findFirst()
                .orElse(null);
        if (directTitle != null) {
            return directTitle;
        }
        return StaticReferenceResolver.summaryPlans(modelClass).stream()
                .filter(summary -> summary.sourceField().equals(sourceField) && summary.fields().contains("title"))
                .map(ReferenceSummaryPlan::outputField)
                .findFirst()
                .orElse(null);
    }

    private static Map<String, ResolvedReferenceSummaryFieldDescriptor> staticReferenceSummaryFields(Class<?> modelClass) {
        if (modelClass == null) {
            return Map.of();
        }
        return StaticReferenceResolver.summaryPlans(modelClass).stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        ReferenceSummaryPlan::outputField,
                        summary -> new ResolvedReferenceSummaryFieldDescriptor(summary.sourceField(),
                                summary.target().qualifiedName(), summary.cardinality(), summary.fields()),
                        (left, right) -> left
                ));
    }

    private static Map<String, ResolvedOptionFieldDescriptor> staticOptionFields(Class<?> modelClass) {
        if (modelClass == null) {
            return Map.of();
        }
        return OptionFieldResolver.resolve(modelClass).stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        OptionFieldDefinition::fieldName,
                        definition -> new ResolvedOptionFieldDescriptor(definition.binding(), definition.selectionMode(),
                                optionTitleField(modelClass, definition.fieldName()), inlineOptionItems(definition.binding())),
                        (left, right) -> left
                ));
    }

    /**
     * Enum options are immutable module-definition facts, so deliver them with the descriptor.
     * Dictionary options deliberately remain runtime reads because their contents are scope-sensitive.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static List<OptionItem> inlineOptionItems(OptionBinding binding) {
        if (!OptionBinding.ENUM_SOURCE.equals(binding.sourceType())) {
            return List.of();
        }
        try {
            Class<?> type = Class.forName(binding.source());
            if (!type.isEnum() || !CodeTitleEnum.class.isAssignableFrom(type)) {
                throw new IllegalArgumentException("enum option binding requires CodeTitleEnum: " + binding.source());
            }
            return java.util.Arrays.stream(type.getEnumConstants())
                    .map(value -> (CodeTitleEnum) value)
                    .map(value -> new OptionItem(value.getCode(), value.getTitle(), true,
                            ((Enum) value).ordinal() + 1, null,
                            TextReference.code("enum/" + type.getName() + "/" + value.getCode() + "/title", value.getTitle())))
                    .toList();
        } catch (ClassNotFoundException error) {
            throw new IllegalArgumentException("enum option class is unavailable: " + binding.source(), error);
        }
    }

    private static String optionTitleField(Class<?> modelClass, String sourceField) {
        return OptionLoadResolver.resolve(modelClass).stream()
                .filter(definition -> definition.sourceField().equals(sourceField))
                .filter(definition -> definition.optionItemField().equals("title"))
                .map(definition -> definition.outputField())
                .findFirst()
                .orElse(null);
    }

    private static String staticRecordLabelField(StaticModuleDefinition definition) {
        return RecordLabelResolver.resolveFieldName(definition.modelClass()).orElse(null);
    }

    private static void validateFields(ModuleUiDefinition definition, List<EntityDefinition> entityDefinitions) {
        validateFields(definition, entityDefinitions, definition.moduleAlias(), Set.of(), Set.of());
    }

    private static void validateFields(ModuleUiDefinition definition,
                                       List<EntityDefinition> entityDefinitions,
                                       String moduleAlias,
                                       Set<String> readProjectionOutputFields,
                                       Set<String> writeOnlyInputFields) {
        Map<String, EntityDefinition> entities = entitiesByAlias(entityDefinitions);
        if (entities.isEmpty()) {
            return;
        }
        EntityDefinition mainEntity = entityDefinitions.getFirst();
        for (ViewDefinition view : declaredViews(definition)) {
            for (ViewFieldDefinition field : view.fields()) {
                validateField(moduleAlias, view, field, entities, mainEntity, readProjectionOutputFields,
                        writeOnlyInputFields);
            }
        }
        for (ViewFieldRef field : pagePresentationFields(definition)) {
            if (readProjectionOutputFields.contains(field.fieldName())
                    || hasField(mainEntity, field.fieldName())
                    || PLATFORM_FIELD_NAMES.contains(field.fieldName())) {
                continue;
            }
            throw new IllegalArgumentException("page explorer field is not declared by model facts: "
                    + moduleAlias + ".explorer." + field.fieldName());
        }
        validateListQuerySummaryFields(definition.page(), mainEntity, moduleAlias);
    }

    private static void validateListQuerySummaryFields(ModulePageDefinition page, EntityDefinition mainEntity,
                                                       String moduleAlias) {
        if (!(page instanceof ListDetailCardPageDefinition card)) return;
        card.list().querySummaries().stream()
                .filter(summary -> summary.source() == PageListQuerySummaryDefinition.Source.SUM)
                .forEach(summary -> ListQuerySummaryFieldCatalog.requireEligible(summary.fieldName(), mainEntity.fields(),
                        moduleAlias + ".querySummaries"));
    }

    private static void validateStaticGroupedListQuerySummaryFields(StaticModuleDefinition definition,
                                                                     ModuleUiDefinition uiDefinition) {
        if (!(uiDefinition.page() instanceof ListDetailCardPageDefinition page) || definition.entities().isEmpty()) return;
        Map<String, net.ximatai.muyun.spring.common.option.OptionFieldDefinition> options =
                (definition.modelClass() == null ? List.<net.ximatai.muyun.spring.common.option.OptionFieldDefinition>of()
                        : OptionFieldResolver.resolve(definition.modelClass())).stream().collect(java.util.stream.Collectors.toMap(
                        net.ximatai.muyun.spring.common.option.OptionFieldDefinition::fieldName,
                        java.util.function.Function.identity()));
        Map<String, ReferencePlan> references = (definition.modelClass() == null ? List.<ReferencePlan>of()
                : StaticReferenceResolver.plans(definition.modelClass())).stream()
                .collect(java.util.stream.Collectors.toMap(ReferencePlan::sourceField, java.util.function.Function.identity(),
                        (left, ignored) -> left));
        page.list().querySummaries().stream()
                .filter(summary -> summary.source() == PageListQuerySummaryDefinition.Source.GROUPED)
                .forEach(summary -> {
                    ListQuerySummaryGroupFieldCatalog.requireEligible(summary.groupByField(),
                            definition.entities().getFirst().fields(), options, references,
                            definition.moduleAlias() + ".querySummaries");
                    if (summary.fieldName() != null) ListQuerySummaryFieldCatalog.requireEligible(summary.fieldName(),
                            definition.entities().getFirst().fields(), definition.moduleAlias() + ".querySummaries");
                });
    }

    static ResolvedModuleUiDescriptor withListQuerySummaryTitles(ResolvedModuleUiDescriptor descriptor,
                                                                  List<net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition> fields) {
        if (descriptor == null || descriptor.page() == null || descriptor.page().list() == null) return descriptor;
        Map<String, String> titles = (fields == null ? List.<net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition>of() : fields)
                .stream().collect(java.util.stream.Collectors.toMap(
                        net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition::fieldName,
                        net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition::name, (left, ignoredTitle) -> left));
        ResolvedPageListDescriptor list = descriptor.page().list();
        List<ResolvedPageListQuerySummaryDescriptor> summaries = list.querySummaries().stream().map(summary ->
                new ResolvedPageListQuerySummaryDescriptor(summary.key(), summary.title(), summary.source(),
                        summary.fieldName(), summary.contributorKey(), summary.groupByField(),
                        title(titles, summary.groupByField()), title(titles, summary.fieldName()))).toList();
        ResolvedPageListDescriptor resolvedList = new ResolvedPageListDescriptor(list.searchPlaceholder(), list.fields(),
                list.title(), list.subtitle(), list.relationExpansions(), list.persistentQueryControls(), summaries);
        ResolvedModulePageDescriptor page = descriptor.page();
        return descriptor.withPage(new ResolvedModulePageDescriptor(page.template(), page.explorer(), page.navigator(),
                resolvedList, page.treeResource(), page.detail(), page.traits(), page.quickSearchFields(), page.actions(),
                page.managedActions()));
    }

    private static String title(Map<String, String> titles, String fieldName) {
        if (fieldName == null) return null;
        return titles.getOrDefault(fieldName, fieldName);
    }

    private static Map<String, EntityDefinition> entitiesByAlias(StaticModuleDefinition definition) {
        return entitiesByAlias(definition.entities());
    }

    private static Map<String, EntityDefinition> entitiesByAlias(List<EntityDefinition> entityDefinitions) {
        LinkedHashMap<String, EntityDefinition> entities = new LinkedHashMap<>();
        for (EntityDefinition entity : entityDefinitions) {
            if (entity.alias() != null && !entity.alias().isBlank()) {
                entities.put(entity.alias(), entity);
            }
        }
        return entities;
    }

    private static void validateField(String moduleAlias,
                                      ViewDefinition view,
                                      ViewFieldDefinition field,
                                      Map<String, EntityDefinition> entities,
                                      EntityDefinition mainEntity,
                                      Set<String> readProjectionOutputFields,
                                      Set<String> writeOnlyInputFields) {
        ViewFieldRef fieldRef = field.fieldRef();
        if (field.secretInput() && (fieldRef.relationCode() != null
                || !writeOnlyInputFields.contains(fieldRef.fieldName()))) {
            throw new IllegalArgumentException("secret input must target a transient Jackson write-only main field: "
                    + fieldPath(moduleAlias, view, fieldRef));
        }
        if (fieldRef.relationCode() == null && writeOnlyInputFields.contains(fieldRef.fieldName())) {
            if (view.viewKind() != ModuleViewKind.FORM) {
                throw new IllegalArgumentException("write-only input fields are only supported by form views: "
                        + fieldPath(moduleAlias, view, fieldRef));
            }
            return;
        }
        if (fieldRef.relationCode() == null && readProjectionOutputFields.contains(fieldRef.fieldName())) {
            return;
        }
        EntityDefinition entity = entity(moduleAlias, view, fieldRef, entities, mainEntity);
        if (entity == null) {
            return;
        }
        if (hasField(entity, fieldRef.fieldName()) || PLATFORM_FIELD_NAMES.contains(fieldRef.fieldName())) {
            return;
        }
        throw new IllegalArgumentException("static module UI field is not declared by model facts: "
                + fieldPath(moduleAlias, view, fieldRef));
    }

    private static EntityDefinition entity(ViewFieldRef fieldRef,
                                           Map<String, EntityDefinition> entities,
                                           EntityDefinition mainEntity) {
        if (fieldRef.relationCode() == null) {
            return mainEntity;
        }
        EntityDefinition entity = entities.get(fieldRef.relationCode());
        if (entity == null) {
            throw new IllegalArgumentException("static module UI relation is not declared by model facts: "
                    + fieldRef.relationCode());
        }
        return entity;
    }

    private static EntityDefinition entity(String moduleAlias,
                                           ViewDefinition view,
                                           ViewFieldRef fieldRef,
                                           Map<String, EntityDefinition> entities,
                                           EntityDefinition mainEntity) {
        if (fieldRef.relationCode() == null) {
            return mainEntity;
        }
        if (fieldRef.relationCode().contains(".")) {
            return null;
        }
        EntityDefinition entity = entities.get(fieldRef.relationCode());
        if (entity == null) {
            throw new IllegalArgumentException("static module UI relation is not declared by model facts: "
                    + moduleAlias + "." + view.viewCode() + "." + fieldRef.relationCode());
        }
        return entity;
    }

    private static String fieldPath(String moduleAlias, ViewDefinition view, ViewFieldRef fieldRef) {
        return moduleAlias + "." + view.viewCode() + "."
                + (fieldRef.relationCode() == null ? "" : fieldRef.relationCode() + ".")
                + fieldRef.fieldName();
    }

    private static boolean hasField(EntityDefinition entity, String fieldName) {
        return entity.fields().stream()
                .map(FieldDefinition::fieldName)
                .anyMatch(fieldName::equals);
    }

    private static ResolvedModuleReadModel readModel(StaticModuleDefinition definition,
                                                     ModuleUiDefinition uiDefinition) {
        if (definition.entities().isEmpty()) {
            return new ResolvedModuleReadModel(definition.moduleAlias(), null, List.of());
        }
        EntityDefinition mainEntity = definition.entities().getFirst();
        LinkedHashMap<String, ResolvedModuleReadField> fields = new LinkedHashMap<>();
        for (EntityDefinition entity : definition.entities()) {
            String relationCode = relationCode(entity, mainEntity);
            for (FieldDefinition field : entity.fields()) {
                putReadField(fields, new ResolvedModuleReadField(
                        entity.alias(),
                        relationCode,
                        field.fieldName(),
                        false
                ));
            }
        }
        for (StaticModuleReadProjectionDefinition projection : definition.readProjections()) {
            putReadField(fields, new ResolvedModuleReadField(
                    mainEntity.alias(),
                    null,
                    projection.outputField(),
                    true
            ));
        }
        for (String outputField : referenceOutputFields(definition)) {
            putReadField(fields, new ResolvedModuleReadField(mainEntity.alias(), null, outputField, true));
        }
        for (ViewDefinition view : declaredViews(uiDefinition)) {
            for (ViewFieldDefinition field : view.fields()) {
                ViewFieldRef fieldRef = field.fieldRef();
                if (fieldRef.relationCode() != null) {
                    putReadField(fields, new ResolvedModuleReadField(
                            fieldRef.relationCode(),
                            fieldRef.relationCode(),
                            fieldRef.fieldName(),
                            true
                    ));
                    continue;
                }
                if (!PLATFORM_FIELD_NAMES.contains(fieldRef.fieldName())) {
                    continue;
                }
                EntityDefinition entity = entity(fieldRef, entitiesByAlias(definition), mainEntity);
                putReadField(fields, new ResolvedModuleReadField(
                        entity == null ? mainEntity.alias() : entity.alias(),
                        fieldRef.relationCode(),
                        fieldRef.fieldName(),
                        true
                ));
            }
        }
        for (ViewFieldRef fieldRef : pagePresentationFields(uiDefinition)) {
            EntityDefinition entity = entity(fieldRef, entitiesByAlias(definition), mainEntity);
            putReadField(fields, new ResolvedModuleReadField(
                    entity == null ? mainEntity.alias() : entity.alias(),
                    fieldRef.relationCode(), fieldRef.fieldName(), true));
        }
        return new ResolvedModuleReadModel(
                definition.moduleAlias(),
                mainEntity.alias(),
                List.copyOf(fields.values())
        );
    }

    private static List<ViewDefinition> declaredViews(ModuleUiDefinition definition) {
        ArrayList<ViewDefinition> values = new ArrayList<>();
        if (definition.defaultEditor() != null) values.add(definition.defaultEditor());
        definition.editorSurfaces().stream().map(EditorSurfaceDefinition::editor).forEach(values::add);
        if (definition.page() instanceof FlatManagementPageDefinition flat) {
            if (flat.detail().display() != null) values.add(flat.detail().display());
            if (flat.detail().editor() != null) values.add(flat.detail().editor());
        } else if (definition.page() instanceof ListDetailCardPageDefinition card) {
            values.add(card.list().list());
            if (card.detail().display() != null) values.add(card.detail().display());
            if (card.detail().editor() != null) values.add(card.detail().editor());
        } else if (definition.page() instanceof TreeManagementPageDefinition tree) {
            // A contributed tree owns its editor through editorContributions. A normal module tree
            // owns the right-hand detail itself and therefore needs its page editor in model facts.
            if (tree.treeResource() == null) {
                if (tree.detail().display() != null) values.add(tree.detail().display());
                if (tree.detail().editor() != null) values.add(tree.detail().editor());
            }
        }
        definition.editorContributions().stream()
                .map(PageDetailEditorContribution::editor)
                .forEach(values::add);
        return List.copyOf(values);
    }

    private static List<ViewFieldRef> pagePresentationFields(ModuleUiDefinition definition) {
        PageExplorerDefinition explorer = definition.page() instanceof FlatManagementPageDefinition flat ? flat.explorer()
                : definition.page() instanceof TreeManagementPageDefinition tree ? tree.explorer() : null;
        ArrayList<ViewFieldRef> fields = new ArrayList<>();
        if (definition.page() != null && definition.page().quickSearchFields() != null)
            definition.page().quickSearchFields().forEach(field -> fields.add(new ViewFieldRef(null, field, null)));
        if (explorer == null) return List.copyOf(fields);
        fields.add(new ViewFieldRef(null, explorer.titleField(), null));
        if (explorer.secondaryField() != null) {
            fields.add(new ViewFieldRef(null, explorer.secondaryField(), null));
        }
        if (explorer.mutedWhenDisabled()) {
            fields.add(new ViewFieldRef(null, PlatformAbilityFields.ENABLED_FIELD, null));
        }
        return List.copyOf(fields);
    }

    private static void putReadField(Map<String, ResolvedModuleReadField> fields,
                                     ResolvedModuleReadField field) {
        fields.putIfAbsent((field.entityAlias() == null ? "" : field.entityAlias())
                + ":" + (field.relationCode() == null ? "" : field.relationCode())
                + ":" + field.fieldName(), field);
    }

    private static String relationCode(EntityDefinition entity, EntityDefinition mainEntity) {
        if (entity.alias() == null || entity.alias().equals(mainEntity.alias())) {
            return null;
        }
        return entity.alias();
    }

    private static Set<String> readOutputFields(StaticModuleDefinition definition) {
        LinkedHashMap<String, Boolean> fields = new LinkedHashMap<>();
        definition.readProjections().stream()
                .map(StaticModuleReadProjectionDefinition::outputField)
                .forEach(field -> fields.put(field, Boolean.TRUE));
        referenceOutputFields(definition).forEach(field -> fields.put(field, Boolean.TRUE));
        OptionLoadResolver.resolve(definition.modelClass()).forEach(load -> fields.put(load.outputField(), Boolean.TRUE));
        return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(fields.keySet()));
    }

    private static Set<String> referenceOutputFields(StaticModuleDefinition definition) {
        if (definition.modelClass() == null) {
            return Set.of();
        }
        LinkedHashMap<String, Boolean> fields = new LinkedHashMap<>();
        for (ReferencePlan plan : StaticReferenceResolver.plans(definition.modelClass())) {
            for (ReferenceProjection projection : plan.projections()) {
                fields.put(projection.outputField(), Boolean.TRUE);
            }
        }
        for (net.ximatai.muyun.spring.ability.reference.ReferenceLoadPath path
                : StaticReferenceResolver.loadPaths(definition.modelClass())) {
            fields.put(path.outputField(), Boolean.TRUE);
        }
        for (net.ximatai.muyun.spring.ability.reference.ReferenceSummaryPlan summary
                : StaticReferenceResolver.summaryPlans(definition.modelClass())) {
            fields.put(summary.outputField(), Boolean.TRUE);
        }
        return java.util.Collections.unmodifiableSet(new LinkedHashSet<>(fields.keySet()));
    }
}
