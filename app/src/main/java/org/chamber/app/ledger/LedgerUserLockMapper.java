package org.chamber.app.ledger;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 发布锁读取载体；SELECT FOR UPDATE 使同一用户批次串行。 */
@Mapper
public interface LedgerUserLockMapper {
    class LedgerUserLock {
        private Long id;
        private Long ledgerVersion;
        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public Long getLedgerVersion() { return ledgerVersion; }
        public void setLedgerVersion(Long ledgerVersion) { this.ledgerVersion = ledgerVersion; }
    }

    @Select("SELECT id, ledger_version FROM sys_user WHERE id = #{userId} FOR UPDATE")
    LedgerUserLock lockForPublish(Long userId);

    /** 一致性读：不加行锁，供校准上下文与读接口取版本。 */
    @Select("SELECT id, ledger_version FROM sys_user WHERE id = #{userId}")
    LedgerUserLock readVersion(Long userId);

    @Update("UPDATE sys_user SET ledger_version = ledger_version + 1 WHERE id = #{userId}")
    int incrementLedgerVersion(Long userId);
}
