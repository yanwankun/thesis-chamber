package org.chamber.dao.system;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.chamber.dao.system.SysSystemConfig;

@Mapper
public interface SysSystemConfigMapper extends BaseMapper<SysSystemConfig> {

    /** 事务内行锁读取，用于并发引导串行化。 */
    @Select("SELECT config_value FROM sys_system_config WHERE config_key = #{key} FOR UPDATE")
    String selectValueForUpdate(@Param("key") String key);
}
