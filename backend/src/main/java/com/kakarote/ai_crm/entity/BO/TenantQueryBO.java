package com.kakarote.ai_crm.entity.BO;

import com.kakarote.ai_crm.common.PageEntity;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class TenantQueryBO extends PageEntity {
    @Size(max = 120)
    private String keyword;

    @Pattern(regexp = "active|suspended|expired", message = "租户状态无效")
    private String status;
}
