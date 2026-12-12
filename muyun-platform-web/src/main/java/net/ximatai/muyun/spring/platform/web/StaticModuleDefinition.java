package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.common.exception.DeclarationValidationException;
import net.ximatai.muyun.spring.common.i18n.DiagnosticText;
import net.ximatai.muyun.spring.platform.module.StaticModuleReadProjectionDefinition;

import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.platform.module.ModuleEntryType;
import net.ximatai.muyun.spring.platform.module.StaticModuleActionDefinition;
import net.ximatai.muyun.spring.platform.module.StaticModuleRegistration;
import net.ximatai.muyun.spring.platform.module.StaticReferenceDefinition;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Map;

public final class StaticModuleDefinition implements StaticModuleRegistration {
    private final String applicationAlias;
    private final String moduleAlias;
    private final String title;
    private final String description;
    private final String parentModuleAlias;
    private final ModuleEntryType entryType;
    private final String entryRoute;
    private final String entryExternalUrl;
    private final Set<EntityCapability> capabilities;
    private final List<StaticModuleActionDefinition> actions;
    private final Map<String, Map<PageActionAnchor, PageActionInvocation>> actionInvocations;
    private final List<EntityDefinition> entities;
    private final ModuleUiDefinition uiDefinition;
    private final List<PageContextBindingDefinition> pageContextBindings;
    private final List<StaticReferenceDefinition> references;
    private final List<StaticModuleReadProjectionDefinition> readProjections;
    private final Class<?> modelClass;
    private final List<String> sortPartitionFields;
    private final Map<String, Class<?>> entityModelClasses;
    private final List<RelationProjectionJoinDefinition> projectionJoins;
    private final QueryDescriptor queryDescriptor;
    private final boolean openApiAvailable;
    private final boolean tenantRequired;
    private final boolean tenantAccessible;
    private final boolean standardRecordSave;

    private StaticModuleDefinition(String applicationAlias,
                                   String moduleAlias,
                                   String title,
                                   String description,
                                   String parentModuleAlias,
                                   ModuleEntryType entryType,
                                   String entryRoute,
                                   String entryExternalUrl,
                                   Set<EntityCapability> capabilities,
                                   List<StaticModuleActionDefinition> actions,
                                   Map<String, Map<PageActionAnchor, PageActionInvocation>> actionInvocations,
                                   List<EntityDefinition> entities,
                                   ModuleUiDefinition uiDefinition,
                                   List<PageContextBindingDefinition> pageContextBindings,
                                   List<StaticReferenceDefinition> references,
                                   List<StaticModuleReadProjectionDefinition> readProjections,
                                   Class<?> modelClass,
                                   List<String> sortPartitionFields,
                                   Map<String, Class<?>> entityModelClasses,
                                   List<RelationProjectionJoinDefinition> projectionJoins,
                                   QueryDescriptor queryDescriptor,
                                   boolean openApiAvailable,
                                   boolean tenantRequired, boolean tenantAccessible, boolean standardRecordSave) {
        applicationAlias = PlatformNameRules.requireApplicationAlias(applicationAlias);
        moduleAlias = PlatformNameRules.requireModuleAliasInApplication(moduleAlias, applicationAlias);
        title = title == null || title.isBlank() ? moduleAlias : title.trim();
        if (parentModuleAlias != null && parentModuleAlias.isBlank()) {
            parentModuleAlias = null;
        }
        if (parentModuleAlias != null) {
            parentModuleAlias = PlatformNameRules.requireModuleAliasInApplication(parentModuleAlias, applicationAlias);
        }
        if (entryType == null) {
            entryType = ModuleEntryType.MODULE;
        }
        if (entryRoute != null) {
            entryRoute = entryRoute.trim();
        }
        if (entryExternalUrl != null) {
            entryExternalUrl = entryExternalUrl.trim();
        }
        capabilities = normalizeCapabilities(capabilities);
        actions = actions == null ? List.of() : List.copyOf(actions);
        entities = entities == null ? List.of() : List.copyOf(entities);
        if (uiDefinition != null && !moduleAlias.equals(uiDefinition.moduleAlias())) {
            throw new DeclarationValidationException(DiagnosticText.code("platform.static.diagnostic.static-module-ui-definition-alias-must-match-module-alias",
                    "static module UI definition alias must match module alias: {moduleAlias} != {uiModuleAlias}", Map.of("moduleAlias", String.valueOf(moduleAlias), "uiModuleAlias", String.valueOf(uiDefinition.moduleAlias()))));
        }
        pageContextBindings = pageContextBindings == null ? List.of() : List.copyOf(pageContextBindings);
        references = references == null ? List.of() : List.copyOf(references);
        readProjections = readProjections == null ? List.of() : List.copyOf(readProjections);
        sortPartitionFields = sortPartitionFields == null ? List.of() : List.copyOf(sortPartitionFields);
        projectionJoins = projectionJoins == null ? List.of() : List.copyOf(projectionJoins);
        validateReferences(moduleAlias, references);
        validateReadProjectionOutputFields(moduleAlias, entities, readProjections);
        this.applicationAlias = applicationAlias;
        this.moduleAlias = moduleAlias;
        this.title = title;
        this.description = description == null || description.isBlank() ? null : description.trim();
        this.parentModuleAlias = parentModuleAlias;
        this.entryType = entryType;
        this.entryRoute = entryRoute;
        this.entryExternalUrl = entryExternalUrl;
        this.capabilities = capabilities;
        this.actions = actions;
        this.actionInvocations = actionInvocations.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> Map.copyOf(entry.getValue())));
        this.entities = entities;
        this.uiDefinition = uiDefinition;
        this.pageContextBindings = pageContextBindings;
        this.references = references;
        this.readProjections = readProjections;
        this.modelClass = modelClass;
        this.sortPartitionFields = sortPartitionFields;
        this.entityModelClasses = entityModelClasses == null ? Map.of() : Map.copyOf(entityModelClasses);
        this.projectionJoins = projectionJoins;
        this.queryDescriptor = queryDescriptor;
        this.openApiAvailable = openApiAvailable;
        this.tenantRequired = tenantRequired;
        this.tenantAccessible = tenantAccessible;
        this.standardRecordSave = standardRecordSave;
    }

    public boolean standardRecordSave() { return standardRecordSave; }
    public boolean tenantAccessible() { return tenantAccessible; }
    public String applicationAlias() { return applicationAlias; }
    public String moduleAlias() { return moduleAlias; }
    public String title() { return title; }
    public String description() { return description; }
    public String parentModuleAlias() { return parentModuleAlias; }
    public ModuleEntryType entryType() { return entryType; }
    public String entryRoute() { return entryRoute; }
    public String entryExternalUrl() { return entryExternalUrl; }
    public Set<EntityCapability> capabilities() { return capabilities; }
    public List<StaticModuleActionDefinition> actions() { return actions; }
    public Map<String, Map<PageActionAnchor, PageActionInvocation>> actionInvocations() { return actionInvocations; }
    public List<EntityDefinition> entities() { return entities; }
    public ModuleUiDefinition uiDefinition() { return uiDefinition; }
    public List<PageContextBindingDefinition> pageContextBindings() { return pageContextBindings; }
    public List<StaticReferenceDefinition> references() { return references; }
    public List<StaticModuleReadProjectionDefinition> readProjections() { return readProjections; }
    public Class<?> modelClass() { return modelClass; }
    public List<String> sortPartitionFields() { return sortPartitionFields; }
    public Map<String, Class<?>> entityModelClasses() { return entityModelClasses; }
    public List<RelationProjectionJoinDefinition> projectionJoins() { return projectionJoins; }
    public QueryDescriptor queryDescriptor() { return queryDescriptor; }
    public boolean tenantRequired() { return tenantRequired; }

    public boolean openApiAvailable() { return openApiAvailable; }

    public String getApplicationAlias() { return applicationAlias; }
    public String getModuleAlias() { return moduleAlias; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public String getParentModuleAlias() { return parentModuleAlias; }
    public ModuleEntryType getEntryType() { return entryType; }
    public String getEntryRoute() { return entryRoute; }
    public String getEntryExternalUrl() { return entryExternalUrl; }
    public Set<EntityCapability> getCapabilities() { return capabilities; }
    public List<StaticModuleActionDefinition> getActions() { return actions; }
    public Map<String, Map<PageActionAnchor, PageActionInvocation>> getActionInvocations() { return actionInvocations; }
    public List<EntityDefinition> getEntities() { return entities; }
    public ModuleUiDefinition getUiDefinition() { return uiDefinition; }
    public List<PageContextBindingDefinition> getPageContextBindings() { return pageContextBindings; }
    public List<StaticReferenceDefinition> getReferences() { return references; }
    public List<StaticModuleReadProjectionDefinition> getReadProjections() { return readProjections; }
    public Class<?> getModelClass() { return modelClass; }
    public List<String> getSortPartitionFields() { return sortPartitionFields; }
    public Map<String, Class<?>> getEntityModelClasses() { return entityModelClasses; }
    public List<RelationProjectionJoinDefinition> getProjectionJoins() { return projectionJoins; }
    public QueryDescriptor getQueryDescriptor() { return queryDescriptor; }
    public boolean isTenantRequired() { return tenantRequired; }
    public boolean isOpenApiAvailable() { return openApiAvailable; }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof StaticModuleDefinition that)) return false;
        return Objects.equals(applicationAlias, that.applicationAlias)
                && Objects.equals(moduleAlias, that.moduleAlias)
                && Objects.equals(title, that.title)
                && Objects.equals(description, that.description)
                && Objects.equals(parentModuleAlias, that.parentModuleAlias)
                && entryType == that.entryType
                && Objects.equals(entryRoute, that.entryRoute)
                && Objects.equals(entryExternalUrl, that.entryExternalUrl)
                && Objects.equals(capabilities, that.capabilities)
                && Objects.equals(actions, that.actions)
                && Objects.equals(actionInvocations, that.actionInvocations)
                && Objects.equals(entities, that.entities)
                && Objects.equals(uiDefinition, that.uiDefinition)
                && Objects.equals(pageContextBindings, that.pageContextBindings)
                && Objects.equals(references, that.references)
                && Objects.equals(readProjections, that.readProjections)
                && Objects.equals(modelClass, that.modelClass)
                && Objects.equals(sortPartitionFields, that.sortPartitionFields)
                && Objects.equals(entityModelClasses, that.entityModelClasses)
                && Objects.equals(projectionJoins, that.projectionJoins)
                && Objects.equals(queryDescriptor, that.queryDescriptor)
                && standardRecordSave == that.standardRecordSave
                && tenantAccessible == that.tenantAccessible
                && tenantRequired == that.tenantRequired
                && openApiAvailable == that.openApiAvailable;
    }

    @Override
    public int hashCode() {
        return Objects.hash(applicationAlias, moduleAlias, title, description, parentModuleAlias, entryType, entryRoute,
                entryExternalUrl, capabilities, actions, actionInvocations, entities, uiDefinition, pageContextBindings, references, readProjections,
                modelClass, sortPartitionFields, entityModelClasses, projectionJoins, queryDescriptor, openApiAvailable, tenantRequired, tenantAccessible, standardRecordSave);
    }

    @Override
    public String toString() {
        return "StaticModuleDefinition[applicationAlias=" + applicationAlias
                + ", moduleAlias=" + moduleAlias
                + ", title=" + title
                + ", parentModuleAlias=" + parentModuleAlias
                + ", entryType=" + entryType
                + ", entryRoute=" + entryRoute
                + ", entryExternalUrl=" + entryExternalUrl
                + ", capabilities=" + capabilities
                + ", actions=" + actions
                + ", actionInvocations=" + actionInvocations
                + ", entities=" + entities
                + ", uiDefinition=" + uiDefinition
                + ", pageContextBindings=" + pageContextBindings
                + ", references=" + references
                + ", readProjections=" + readProjections
                + ", modelClass=" + modelClass
                + ", sortPartitionFields=" + sortPartitionFields
                + ", entityModelClasses=" + entityModelClasses
                + ", projectionJoins=" + projectionJoins
                + ", queryDescriptor=" + queryDescriptor
                + ", openApiAvailable=" + openApiAvailable + ", tenantRequired=" + tenantRequired
                + ", standardRecordSave=" + standardRecordSave + "]";
    }

    public boolean supports(EntityCapability capability) {
        return capabilities.contains(capability);
    }

    public static Builder builder(String applicationAlias, String moduleAlias, String title) {
        return new Builder(applicationAlias, moduleAlias, title);
    }

    public Builder toBuilder() {
        return builder(applicationAlias, moduleAlias, title)
                .description(description)
                .parentModuleAlias(parentModuleAlias)
                .entry(entryType, entryRoute, entryExternalUrl)
                .capabilities(capabilities)
                .actions(actions)
                .actionInvocations(actionInvocations)
                .entities(entities)
                .uiDefinition(uiDefinition)
                .pageContextBindings(pageContextBindings)
                .references(references)
                .readProjections(readProjections)
                .modelClass(modelClass)
                .sortPartitionFields(sortPartitionFields)
                .entityModelClasses(entityModelClasses)
                .projectionJoins(projectionJoins)
                .queryDescriptor(queryDescriptor)
                .openApiAvailable(openApiAvailable)
                .tenantRequired(tenantRequired).tenantAccessible(tenantAccessible).standardRecordSave(standardRecordSave);
    }

    public static final class Builder {
        private final String applicationAlias;
        private final String moduleAlias;
        private final String title;
        private String description;
        private String parentModuleAlias;
        private ModuleEntryType entryType = ModuleEntryType.MODULE;
        private String entryRoute;
        private String entryExternalUrl;
        private Set<EntityCapability> capabilities = Set.of();
        private List<StaticModuleActionDefinition> actions = List.of();
        private Map<String, Map<PageActionAnchor, PageActionInvocation>> actionInvocations = Map.of();
        private List<EntityDefinition> entities = List.of();
        private ModuleUiDefinition uiDefinition;
        private List<PageContextBindingDefinition> pageContextBindings = List.of();
        private List<StaticReferenceDefinition> references = List.of();
        private List<StaticModuleReadProjectionDefinition> readProjections = List.of();
        private Class<?> modelClass;
        private List<String> sortPartitionFields = List.of();
        private Map<String, Class<?>> entityModelClasses = Map.of();
        private List<RelationProjectionJoinDefinition> projectionJoins = List.of();
        private QueryDescriptor queryDescriptor;
        private boolean openApiAvailable;
        private boolean tenantRequired;
        private boolean tenantAccessible;
        private boolean standardRecordSave;

        private Builder(String applicationAlias, String moduleAlias, String title) {
            this.applicationAlias = applicationAlias;
            this.moduleAlias = moduleAlias;
            this.title = title;
        }

        public Builder parentModuleAlias(String parentModuleAlias) {
            this.parentModuleAlias = parentModuleAlias;
            return this;
        }

        public Builder entry(ModuleEntryType entryType, String entryRoute, String entryExternalUrl) {
            this.entryType = entryType;
            this.entryRoute = entryRoute;
            this.entryExternalUrl = entryExternalUrl;
            return this;
        }

        public Builder capabilities(Set<EntityCapability> capabilities) {
            this.capabilities = capabilities;
            return this;
        }


        public Builder actions(List<StaticModuleActionDefinition> actions) {
            this.actions = actions;
            return this;
        }

        public Builder actionInvocations(Map<String, Map<PageActionAnchor, PageActionInvocation>> value) {
            this.actionInvocations = value == null ? Map.of() : value;
            return this;
        }

        public Builder entities(List<EntityDefinition> entities) {
            this.entities = entities;
            return this;
        }

        public Builder uiDefinition(ModuleUiDefinition uiDefinition) {
            this.uiDefinition = uiDefinition;
            return this;
        }

        public Builder pageContextBindings(List<PageContextBindingDefinition> pageContextBindings) {
            this.pageContextBindings = pageContextBindings == null ? List.of() : List.copyOf(pageContextBindings);
            return this;
        }

        public Builder references(List<StaticReferenceDefinition> references) {
            this.references = references;
            return this;
        }

        public Builder readProjections(List<StaticModuleReadProjectionDefinition> readProjections) {
            this.readProjections = readProjections;
            return this;
        }

        public Builder modelClass(Class<?> modelClass) {
            this.modelClass = modelClass;
            return this;
        }

        public Builder sortPartitionFields(List<String> sortPartitionFields) {
            this.sortPartitionFields = sortPartitionFields == null ? List.of() : List.copyOf(sortPartitionFields);
            return this;
        }

        public Builder entityModelClasses(Map<String, Class<?>> value) {
            this.entityModelClasses = value == null ? Map.of() : Map.copyOf(value);
            return this;
        }

        public Builder projectionJoins(List<RelationProjectionJoinDefinition> projectionJoins) {
            this.projectionJoins = projectionJoins;
            return this;
        }

        public Builder queryDescriptor(QueryDescriptor queryDescriptor) {
            this.queryDescriptor = queryDescriptor;
            return this;
        }

        /** Both mutations and their read-only receipt lookup use the standard request contract. */
        public Builder standardRecordSave(boolean value) {
            this.standardRecordSave = value;
            return this;
        }

        public Builder tenantAccessible(boolean value) {
            this.tenantAccessible = value;
            return this;
        }

        public Builder tenantRequired(boolean value) {
            this.tenantRequired = value;
            return this;
        }

        public Builder openApiAvailable(boolean value) {
            this.openApiAvailable = value;
            return this;
        }

        public Builder description(String value) {
            this.description = value;
            return this;
        }

        public StaticModuleDefinition build() {
            return new StaticModuleDefinition(applicationAlias, moduleAlias, title, description, parentModuleAlias, entryType,
                    entryRoute, entryExternalUrl, capabilities, actions, actionInvocations, entities, uiDefinition, pageContextBindings, references,
                    readProjections, modelClass, sortPartitionFields, entityModelClasses, projectionJoins, queryDescriptor, openApiAvailable, tenantRequired, tenantAccessible, standardRecordSave);
        }
    }

    private static Set<EntityCapability> normalizeCapabilities(Set<EntityCapability> capabilities) {
        if (capabilities == null || capabilities.isEmpty()) {
            return Set.of();
        }
        EnumSet<EntityCapability> normalized = EnumSet.copyOf(capabilities);
        if (normalized.contains(EntityCapability.APPROVAL)) {
            normalized.add(EntityCapability.WORKFLOW);
        }
        return Set.copyOf(normalized);
    }

    private static void validateReadProjectionOutputFields(String moduleAlias,
                                                           List<EntityDefinition> entities,
                                                           List<StaticModuleReadProjectionDefinition> projections) {
        if (projections.isEmpty()) {
            return;
        }
        Set<String> outputFields = new java.util.LinkedHashSet<>();
        for (StaticModuleReadProjectionDefinition projection : projections) {
            if (!outputFields.add(projection.outputField())) {
                throw new DeclarationValidationException(DiagnosticText.code("platform.static.diagnostic.duplicate-static-module-read-projection-output-field",
                    "duplicate static module read projection output field: {moduleAlias}.{outputField}", Map.of("moduleAlias", String.valueOf(moduleAlias), "outputField", String.valueOf(projection.outputField()))));
            }
        }
        if (entities.isEmpty()) {
            return;
        }
        Set<String> reservedFields = new java.util.LinkedHashSet<>();
        reservedFields.add(StandardEntitySchema.ID_FIELD);
        reservedFields.add(StandardEntitySchema.TENANT_ID_FIELD);
        reservedFields.add(StandardEntitySchema.VERSION_FIELD);
        reservedFields.add(StandardEntitySchema.DELETED_FIELD);
        reservedFields.add(StandardEntitySchema.DELETED_AT_FIELD);
        reservedFields.add(StandardEntitySchema.DELETED_BY_FIELD);
        reservedFields.add(StandardEntitySchema.CREATED_BY_FIELD);
        reservedFields.add(StandardEntitySchema.CREATED_AT_FIELD);
        reservedFields.add(StandardEntitySchema.UPDATED_BY_FIELD);
        reservedFields.add(StandardEntitySchema.UPDATED_AT_FIELD);
        reservedFields.add(PlatformAbilityFields.TITLE_FIELD);
        reservedFields.add(PlatformAbilityFields.ENABLED_FIELD);
        reservedFields.add(PlatformAbilityFields.TREE_PARENT_FIELD);
        reservedFields.add(PlatformAbilityFields.SORT_FIELD);
        entities.getFirst().fields().stream()
                .map(net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition::fieldName)
                .forEach(reservedFields::add);
        for (StaticModuleReadProjectionDefinition projection : projections) {
            if (reservedFields.contains(projection.outputField())) {
                throw new DeclarationValidationException(DiagnosticText.code("platform.static.diagnostic.static-module-read-projection-output-field-conflicts-with-main-field",
                    "static module read projection output field conflicts with main field: {moduleAlias}.{outputField}", Map.of("moduleAlias", String.valueOf(moduleAlias), "outputField", String.valueOf(projection.outputField()))));
            }
        }
    }

    private static void validateReferences(String moduleAlias, List<StaticReferenceDefinition> references) {
        if (references.isEmpty()) {
            return;
        }
        Set<String> codes = new java.util.LinkedHashSet<>();
        for (StaticReferenceDefinition reference : references) {
            if (!codes.add(reference.code())) {
                throw new DeclarationValidationException(DiagnosticText.code("platform.static.diagnostic.duplicate-static-reference-code",
                    "duplicate static reference code: {moduleAlias}.{code}", Map.of("moduleAlias", String.valueOf(moduleAlias), "code", String.valueOf(reference.code()))));
            }
        }
    }
}
