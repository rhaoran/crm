package com.kakarote.ai_crm.entity.PO;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.kakarote.ai_crm.common.tenant.TenantEntity;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@TableName("crm_customer_close_approval")
public class CustomerCloseApproval extends TenantEntity {
    @TableId
    private Long approvalId;
    private Long customerId;
    private String companyName;
    private Long applicantId;
    private String applicantName;
    private String contractKey;
    private String contractName;
    private String status;
    private LocalDateTime submittedAt;
    private Long reviewerId;
    private LocalDateTime reviewedAt;
    private String reviewNote;
}
