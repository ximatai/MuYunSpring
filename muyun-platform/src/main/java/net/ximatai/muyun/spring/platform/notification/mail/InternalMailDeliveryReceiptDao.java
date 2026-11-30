package net.ximatai.muyun.spring.platform.notification.mail;

import net.ximatai.muyun.database.spring.boot.sql.annotation.MuYunRepository;
import net.ximatai.muyun.spring.ability.BaseDao;

@MuYunRepository
public interface InternalMailDeliveryReceiptDao extends BaseDao<InternalMailDeliveryReceipt, String> {
}
