package net.ximatai.muyun.spring.platform.attachment;

import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.EntitySaveLifecycleListener;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.richtext.RichTextDocument;
import net.ximatai.muyun.spring.dynamic.metadata.FieldType;
import net.ximatai.muyun.spring.dynamic.runtime.DynamicRecord;
import org.springframework.stereotype.Component;

@Component
public class DynamicRichTextImageLifecycle implements EntitySaveLifecycleListener {
    private final RichTextImageService images;

    public DynamicRichTextImageLifecycle(RichTextImageService images) {
        this.images = images;
    }

    @Override
    public <T extends EntityContract> void beforeSave(CrudAbility<T> ability, T existing, T incoming) {
        if (!(incoming instanceof DynamicRecord record)) return;
        var values = record.getPlatformValues();
        for (var field : record.getEntity().fields()) {
            if (!field.isPhysical() || field.type() != FieldType.RICH_TEXT || !values.containsKey(field.code())) continue;
            String fieldName = field.code();
            Object previous = existing instanceof DynamicRecord stored ? stored.getValue(fieldName) : null;
            Object next = values.get(fieldName);
            if (RichTextDocument.imageFileIds(previous).isEmpty() && RichTextDocument.imageFileIds(next).isEmpty()) continue;
            var target = new RichTextImageService.Target(ability.getModuleAlias(), record.getEntity().alias(), record.getId(), fieldName);
            images.bindChanges(record.getTenantId(), target, target, previous, next);
        }
    }
}
