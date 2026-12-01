package org.chamber.app.user;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** sys_user 数据访问；全局表不经过租户插件。 */
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {
}
