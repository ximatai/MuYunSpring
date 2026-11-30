package net.ximatai.muyun.spring.platform.notification;

import net.ximatai.muyun.database.spring.boot.sql.annotation.MuYunRepository;
import net.ximatai.muyun.spring.ability.BaseDao;

@MuYunRepository
public interface RetainedReminderAcknowledgementDao extends BaseDao<RetainedReminderAcknowledgement, String> {
}
