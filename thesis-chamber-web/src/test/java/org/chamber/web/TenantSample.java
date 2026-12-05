package org.chamber.web;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/** 006 测试表实体（仅测试使用）。 */
@TableName("t_tenant_sample")
public class TenantSample {

    @TableId(type = IdType.AUTO)
    public Long id;
    public Long userId;
    public String name;

    public TenantSample() {
    }

    public TenantSample(String name) {
        this.name = name;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getName() { return name; }
}