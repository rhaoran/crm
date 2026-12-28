package com.kakarote.ai_crm.entity.PO;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("saas_admin_audit")
public class SaasAdminAudit {
    @TableId private Long auditId;
    private Long operatorId;
    private Long operatorTenantId;
    private Long targetTenantId;
    private String action;
    private String detail;
    private LocalDateTime createTime;
}
