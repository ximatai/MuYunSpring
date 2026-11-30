package net.ximatai.muyun.spring.platform.notification.mail;

import lombok.Getter;
import lombok.Setter;
import net.ximatai.muyun.database.core.annotation.Column;
import net.ximatai.muyun.database.core.annotation.Table;
import net.ximatai.muyun.database.core.builder.ColumnType;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;

@Getter
@Setter
@Table(name = "platform_internal_mail_delivery_receipt", comment = "Committed internal mail request")
public class InternalMailDeliveryReceipt extends StandardEntity {
    @Column(type = ColumnType.VARCHAR, length = 64, nullable = false, comment = "Scoped request identity digest")
    private String requestDigest;

    @Column(type = ColumnType.VARCHAR, length = 64, nullable = false, comment = "Original request fingerprint")
    private String payloadDigest;

    @Column(type = ColumnType.VARCHAR, length = 32, nullable = false, comment = "Created mail or reply id")
    private String deliveryId;
}
