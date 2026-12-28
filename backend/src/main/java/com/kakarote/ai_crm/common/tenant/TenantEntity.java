package com.kakarote.ai_crm.common.tenant;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.Setter;

/** tenantId is assigned by the server, never accepted from a business request. */
@Getter
@Setter
public abstract class TenantEntity {
    @TableField(fill = FieldFill.INSERT, updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long tenantId;
}
