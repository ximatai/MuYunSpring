package net.ximatai.muyun.spring.platform.announcement;

import net.ximatai.muyun.database.spring.boot.sql.annotation.MuYunRepository;
import net.ximatai.muyun.spring.ability.BaseDao;

@MuYunRepository
public interface AnnouncementReceiptDao extends BaseDao<AnnouncementReceipt, String> {
}
