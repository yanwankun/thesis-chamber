package org.chamber.dao.asset;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import org.chamber.dao.asset.AstAsset;

@Mapper
public interface AstAssetMapper extends BaseMapper<AstAsset> {
    /** 全局估值任务使用：跨租户读取有 ACTIVE 资产的用户，再逐用户注入上下文。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT DISTINCT user_id FROM ast_asset WHERE status = 'ACTIVE'")
    List<Long> selectActiveUserIds();
}