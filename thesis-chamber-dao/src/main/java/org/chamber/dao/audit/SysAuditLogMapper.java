package org.chamber.dao.audit;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.chamber.dao.audit.SysAuditLog;

@Mapper
public interface SysAuditLogMapper extends BaseMapper<SysAuditLog> {
}
