package net.ximatai.muyun.spring.platform.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import net.ximatai.muyun.spring.common.web.PlatformWebWireContract;
import net.ximatai.muyun.spring.web.WebPageResponse;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.List;
import java.util.Map;

/**
 * Applies the standard-module numeric wire contract to an already application-serialized record.
 *
 * <p>The supplied mapper is the application's managed mapper. Serializing to a tree first keeps
 * mixins and registered serializers (such as {@code CodeTitleEnum}) authoritative before this
 * adapter changes only LONG and DECIMAL fields.</p>
 */
final class StaticModuleWebWireValues {
    static final String FIELD_TYPES_ATTRIBUTE = StaticModuleWebWireValues.class.getName() + ".fieldTypes";

    private static final String DETAIL_ATTRIBUTE = StaticModuleWebWireValues.class.getName() + ".detail";
    private record DetailFields(Object owner, Map<String, Object> fields) {}

    static void markDetail(Object record, Map<String, Object> fields) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null && !fields.isEmpty()) {
            attributes.setAttribute(DETAIL_ATTRIBUTE, new DetailFields(record, Map.copyOf(fields)),
                    RequestAttributes.SCOPE_REQUEST);
        }
    }

    static Map<String, Object> detailFields(Object record, RequestAttributes attributes) {
        Object value = attributes.getAttribute(DETAIL_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return value instanceof DetailFields detail && detail.owner() == record ? detail.fields() : Map.of();
    }

    private StaticModuleWebWireValues() {
    }

    static void markCurrentResponse(Map<String, FieldValueType> fieldTypes) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null && fieldTypes != null && !fieldTypes.isEmpty()) {
            attributes.setAttribute(FIELD_TYPES_ATTRIBUTE, Map.copyOf(fieldTypes), RequestAttributes.SCOPE_REQUEST);
        }
    }

    static Object adapt(Object record, Map<String, FieldValueType> fieldTypes, ObjectMapper objectMapper) {
        return adapt(record, fieldTypes, Map.of(), objectMapper);
    }

    static Object adapt(Object record, Map<String, FieldValueType> fieldTypes,
                        Map<String, Object> detailFields, ObjectMapper objectMapper) {
        if (record == null || ((fieldTypes == null || fieldTypes.isEmpty()) && detailFields.isEmpty())) {
            return record;
        }
        JsonNode serialized = objectMapper.valueToTree(record);
        if (!(serialized instanceof ObjectNode values)) {
            return record;
        }
        detailFields.forEach((name, value) -> {
            if (!values.has(name)) values.set(name, objectMapper.valueToTree(value));
        });
        if (fieldTypes != null) {
            fieldTypes.forEach((fieldName, fieldType) -> adaptPath(values, fieldName.split("\\."), 0, fieldType));
        }
        Map<?, ?> output = objectMapper.convertValue(values, Map.class);
        net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onOwnerCopy(record, output);
        return output;
    }

    static WebPageResponse<?> adaptPage(WebPageResponse<?> response,
                                   Map<String, FieldValueType> fieldTypes,
                                   ObjectMapper objectMapper) {
        if (response == null || fieldTypes == null || fieldTypes.isEmpty()) {
            return response;
        }
        List<Object> records = response.records().stream()
                .map(record -> adapt(record, fieldTypes, objectMapper))
                .toList();
        return new WebPageResponse<>(records, response.total(), response.pageNum(), response.pageSize(),
                response.pages(), response.totalKnown(), response.navigation(), response.summaries(), response.businessContent());
    }

    private static boolean isLosslessNumeric(FieldValueType fieldType) {
        return fieldType == FieldValueType.LONG || fieldType == FieldValueType.DECIMAL;
    }

    private static void adaptPath(JsonNode node, String[] path, int index, FieldValueType fieldType) {
        if (node == null || index >= path.length || fieldType == null || !isLosslessNumeric(fieldType)) {
            return;
        }
        if (node.isArray()) {
            node.forEach(item -> adaptPath(item, path, index, fieldType));
            return;
        }
        if (!(node instanceof ObjectNode object)) return;
        String segment = path[index];
        JsonNode value = object.get(segment);
        if (index + 1 < path.length) {
            adaptPath(value, path, index + 1, fieldType);
        } else if (value != null && !value.isNull()) {
            Object wireValue = PlatformWebWireContract.responseValue(fieldType.name(), value.isNumber() && fieldType == FieldValueType.DECIMAL ? value.decimalValue() : value.asText());
            if (wireValue instanceof String text) object.put(segment, text);
        }
    }
}
