package com.kakarote.ai_crm.entity.VO;

import com.kakarote.ai_crm.entity.PO.CustomerCloseApproval;

import java.time.LocalDateTime;

public record CustomerCloseApprovalVO(Long approvalId, Long customerId, String companyName, String applicantName,
                                      String contractName, String status, LocalDateTime submittedAt,
                                      LocalDateTime reviewedAt, String reviewNote) {
    public static CustomerCloseApprovalVO from(CustomerCloseApproval approval) {
        return new CustomerCloseApprovalVO(approval.getApprovalId(), approval.getCustomerId(),
                approval.getCompanyName(), approval.getApplicantName(), approval.getContractName(), approval.getStatus(),
                approval.getSubmittedAt(), approval.getReviewedAt(), approval.getReviewNote());
    }
}
