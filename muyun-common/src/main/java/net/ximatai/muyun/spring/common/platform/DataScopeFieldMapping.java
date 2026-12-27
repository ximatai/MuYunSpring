package net.ximatai.muyun.spring.common.platform;

import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;

public record DataScopeFieldMapping(
        String ownerUserField,
        String organizationField,
        String departmentField,
        String assigneeColumn,
        String memberColumn,
        OrganizationQualifier organizationQualifier
) {
    public static final DataScopeFieldMapping STANDARD = new DataScopeFieldMapping(
            PlatformAbilityFields.AUTH_USER_FIELD,
            PlatformAbilityFields.AUTH_ORGANIZATION_FIELD,
            PlatformAbilityFields.AUTH_DEPARTMENT_FIELD,
            PlatformAbilityFields.AUTH_ASSIGNEE_COLUMN,
            PlatformAbilityFields.AUTH_MEMBER_COLUMN
    );

    public DataScopeFieldMapping(String ownerUserField, String organizationField, String departmentField,
                                 String assigneeColumn, String memberColumn) {
        this(ownerUserField, organizationField, departmentField, assigneeColumn, memberColumn, null);
    }

    /** Standard CSV columns also have logical names used by ORM queries and reference subqueries. */
    public String assigneeField() {
        return PlatformAbilityFields.AUTH_ASSIGNEE_COLUMN.equals(assigneeColumn)
                ? PlatformAbilityFields.AUTH_ASSIGNEE_FIELD : assigneeColumn;
    }

    public String memberField() {
        return PlatformAbilityFields.AUTH_MEMBER_COLUMN.equals(memberColumn)
                ? PlatformAbilityFields.AUTH_MEMBER_FIELD : memberColumn;
    }

    /** Disambiguates an organization ID stored in a column shared by several owner types. */
    public record OrganizationQualifier(String field, String value) {
        public OrganizationQualifier {
            if (normalize(field) == null || normalize(value) == null) {
                throw new IllegalArgumentException("An organization qualifier requires a field and value");
            }
        }
    }

    public DataScopeFieldMapping {
        ownerUserField = normalize(ownerUserField);
        organizationField = normalize(organizationField);
        departmentField = normalize(departmentField);
        assigneeColumn = normalize(assigneeColumn);
        memberColumn = normalize(memberColumn);
    }

    public static DataScopeFieldMapping of(String ownerUserField,
                                           String organizationField,
                                           String departmentField) {
        return new DataScopeFieldMapping(ownerUserField, organizationField, departmentField, null, null);
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
