package com.kakarote.ai_crm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kakarote.ai_crm.common.BasePage;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import com.kakarote.ai_crm.entity.PO.CustomerCloseApproval;
import com.kakarote.ai_crm.entity.PO.ManagerUser;
import com.kakarote.ai_crm.entity.VO.CustomerCloseApprovalVO;
import com.kakarote.ai_crm.entity.VO.CustomerCloseCandidate;
import com.kakarote.ai_crm.mapper.CustomerCloseApprovalMapper;
import com.kakarote.ai_crm.mapper.CustomerMapper;
import com.kakarote.ai_crm.mapper.ManageUserMapper;
import com.kakarote.ai_crm.utils.UserUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@Slf4j
@RequiredArgsConstructor
public class CustomerCloseApprovalService {
    private static final String PENDING = "pending";
    private static final Set<String> CONTRACT_EXTENSIONS = Set.of("pdf", "doc", "docx", "png", "jpg", "jpeg");
    private static final long MAX_CONTRACT_SIZE = 25L * 1024 * 1024;

    private final CustomerCloseApprovalMapper approvals;
    private final CustomerMapper customers;
    private final ManageUserMapper users;
    private final ICustomerService customerService;
    private final FileStorageService storage;
    private final TenantFileService tenantFiles;
    private final TransactionTemplate transactions;

    public CustomerCloseApprovalVO latest(Long customerId) {
        if (customers.findCloseCandidate(customerId) == null) {
            throw invalid("客户不存在或无权访问");
        }
        CustomerCloseApproval approval = findLatest(customerId);
        return approval == null ? null : CustomerCloseApprovalVO.from(approval);
    }

    public CustomerCloseApprovalVO submit(Long customerId, MultipartFile contract) {
        String filename = validateContract(contract);
        CustomerCloseCandidate original = customers.findCloseCandidate(customerId);
        requireEligibleCustomer(original);
        requireNoPending(customerId);

        String extension = filename.substring(filename.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        String path = TenantFileService.CUSTOMER_CONTRACT_DIRECTORY + "/" + UUID.randomUUID() + extension;
        String key = tenantFiles.withCustomerContractAccess(() -> storage.upload(contract, path));
        try {
            return transactions.execute(transaction -> {
                CustomerCloseCandidate customer = customers.lockCloseCandidate(customerId);
                requireEligibleCustomer(customer);
                if (!customer.equals(original)) {
                    throw invalid("客户状态已变更，请刷新后重新提交");
                }
                requireNoPending(customerId);
                CustomerCloseApproval approval = new CustomerCloseApproval();
                approval.setCustomerId(customerId);
                approval.setCompanyName(customer.companyName());
                approval.setApplicantId(UserUtil.getUserId());
                approval.setApplicantName(UserUtil.getUsername());
                approval.setContractKey(key);
                approval.setContractName(filename);
                approval.setStatus(PENDING);
                approval.setSubmittedAt(LocalDateTime.now().truncatedTo(ChronoUnit.MICROS));
                approvals.insert(approval);
                return CustomerCloseApprovalVO.from(approval);
            });
        } catch (RuntimeException failure) {
            try {
                if (!approvals.exists(new LambdaQueryWrapper<CustomerCloseApproval>()
                        .eq(CustomerCloseApproval::getContractKey, key))) {
                    tenantFiles.withCustomerContractAccess(() -> {
                        storage.delete(key);
                        return null;
                    });
                }
            } catch (RuntimeException cleanupFailure) {
                log.warn("Failed to clean up an unsubmitted customer contract", cleanupFailure);
            }
            throw failure;
        }
    }

    public BasePage<CustomerCloseApprovalVO> pending(long page) {
        requireAdmin();
        return approvals.selectPage(new BasePage<CustomerCloseApproval>(page, 20), new LambdaQueryWrapper<CustomerCloseApproval>()
                .eq(CustomerCloseApproval::getStatus, PENDING)
                .orderByDesc(CustomerCloseApproval::getApprovalId)).copy(CustomerCloseApprovalVO.class, CustomerCloseApprovalVO::from);
    }

    public ContractDownload download(Long approvalId) {
        requireAdmin();
        CustomerCloseApproval approval = getApproval(approvalId);
        InputStream stream = tenantFiles.withCustomerContractAccess(() -> storage.getFileStream(approval.getContractKey()));
        return new ContractDownload(approval.getContractName(), stream);
    }

    @Transactional(rollbackFor = Exception.class)
    public CustomerCloseApprovalVO review(Long approvalId, boolean approved, String note) {
        Long reviewer = requireAdmin();
        CustomerCloseApproval request = getApproval(approvalId);
        CustomerCloseCandidate customer = approvals.lockCustomerForReview(request.getCustomerId());
        CustomerCloseApproval approval = approvals.selectOne(new LambdaQueryWrapper<CustomerCloseApproval>()
                .eq(CustomerCloseApproval::getApprovalId, approvalId).last("FOR UPDATE"));
        if (approval == null || !PENDING.equals(approval.getStatus())) {
            throw invalid("该申请已处理或已失效，请刷新审批列表");
        }
        requireEligibleCustomer(customer);

        approval.setStatus(approved ? "approved" : "rejected");
        approval.setReviewerId(reviewer);
        approval.setReviewedAt(LocalDateTime.now().truncatedTo(ChronoUnit.MICROS));
        approval.setReviewNote(note == null || note.isBlank() ? null : note.strip());
        approvals.updateById(approval);
        if (approved) {
            if (approvals.closeApprovedCustomer(customer.customerId(), reviewer) != 1) {
                throw invalid("客户状态已变更，请刷新审批列表");
            }
            customerService.refreshCustomerActivity(customer.customerId());
        }
        return CustomerCloseApprovalVO.from(approval);
    }

    private Long requireAdmin() {
        Long userId = UserUtil.getUserId();
        ManagerUser account = users.selectById(userId);
        if (account == null || !userId.equals(UserUtil.getSuperUserId())
                || !"admin".equals(account.getUsername()) || !Integer.valueOf(1).equals(account.getStatus())) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_AUTH, "仅 admin 账号可查看和审批客户合同");
        }
        return userId;
    }

    private CustomerCloseApproval getApproval(Long approvalId) {
        CustomerCloseApproval approval = approvals.selectById(approvalId);
        if (approval == null) {
            throw invalid("成交申请不存在");
        }
        return approval;
    }

    private CustomerCloseApproval findLatest(Long customerId) {
        return approvals.selectOne(new LambdaQueryWrapper<CustomerCloseApproval>()
                .eq(CustomerCloseApproval::getCustomerId, customerId)
                .orderByDesc(CustomerCloseApproval::getApprovalId).last("LIMIT 1"));
    }

    private void requireNoPending(Long customerId) {
        if (approvals.exists(new LambdaQueryWrapper<CustomerCloseApproval>()
                .eq(CustomerCloseApproval::getCustomerId, customerId)
                .eq(CustomerCloseApproval::getStatus, PENDING))) {
            throw invalid("该客户已有待审批的成交申请");
        }
    }

    private void requireEligibleCustomer(CustomerCloseCandidate customer) {
        if (customer == null || customer.ownerId() == null || "public".equals(customer.poolStatus())
                || "closed".equals(customer.stage()) || "lost".equals(customer.stage())) {
            throw invalid("当前客户不可提交或审批成交申请，请确认客户状态");
        }
    }

    private String validateContract(MultipartFile contract) {
        if (contract == null || contract.isEmpty()) {
            throw invalid("请上传客户合同");
        }
        if (contract.getSize() > MAX_CONTRACT_SIZE) {
            throw invalid("客户合同大小不能超过 25 MB");
        }
        String rawName = Objects.toString(contract.getOriginalFilename(), "").replace('\\', '/');
        String name = rawName.substring(rawName.lastIndexOf('/') + 1).strip();
        int dot = name.lastIndexOf('.');
        if (dot < 1 || name.length() > 255 || name.chars().anyMatch(Character::isISOControl)
                || !CONTRACT_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT))) {
            throw invalid("请上传 PDF、Word、PNG 或 JPG 格式的客户合同");
        }
        return name;
    }

    private BusinessException invalid(String message) {
        return new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, message);
    }

    public record ContractDownload(String filename, InputStream stream) {}
}
