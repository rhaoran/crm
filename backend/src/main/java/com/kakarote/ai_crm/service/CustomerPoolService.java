package com.kakarote.ai_crm.service;

import cn.hutool.core.util.IdUtil;
import com.kakarote.ai_crm.common.BasePage;
import com.kakarote.ai_crm.common.enums.CustomerStageEnum;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.BO.CustomerPoolQueryBO;
import com.kakarote.ai_crm.entity.PO.Customer;
import com.kakarote.ai_crm.mapper.ChatSessionMapper;
import com.kakarote.ai_crm.mapper.CustomerMapper;
import com.kakarote.ai_crm.mapper.CustomerPoolMapper;
import com.kakarote.ai_crm.utils.UserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CustomerPoolService {
    private final CustomerPoolMapper mapper;
    private final CustomerMapper customerMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final IGlobalSearchIndexService searchIndexService;
    private final PermissionService permissionService;

    public BasePage<Map<String, Object>> query(CustomerPoolQueryBO query) {
        query.setPage(Math.max(1, query.getPage()));
        query.setLimit(Math.max(1, Math.min(100, query.getLimit())));
        if (query.getKeyword() != null) query.setKeyword(query.getKeyword().trim());
        BasePage<Map<String, Object>> page = query.parse();
        mapper.query(page, query, TenantContextHolder.requireTenantId());
        return page;
    }

    public Map<String, Long> statistics() {
        Long tenantId = TenantContextHolder.requireTenantId();
        LocalDateTime start = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay();
        return Map.of("total", mapper.countPublic(tenantId), "weeklyClaimed",
                mapper.countClaims(tenantId, UserUtil.getUserId(), start, start.plusWeeks(1)));
    }

    /** Batch is all-or-nothing; deterministic lock order avoids reverse-order batch deadlocks. */
    @Transactional(rollbackFor = Exception.class)
    public int claim(List<Long> customerIds) {
        if (customerIds == null || customerIds.isEmpty() || customerIds.size() > 100
                || customerIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "请选择 1 至 100 个有效客户");
        }
        Long tenantId = TenantContextHolder.requireTenantId();
        Long userId = UserUtil.getUserId();
        List<Long> ids = customerIds.stream().distinct().sorted().toList();
        for (Long id : ids) {
            if (mapper.claim(id, tenantId, userId) != 1) {
                throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID,
                        "所选客户已被领取或不在当前企业公海，本次领取未生效，请刷新后重试");
            }
            mapper.logClaim(IdUtil.getSnowflakeNextId(), id, tenantId, userId);
            if (chatSessionMapper.insertEmptyCustomerSession(IdUtil.getSnowflakeNextId(), tenantId, id, userId) != 1) {
                throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "无法创建客户会话，本次领取未生效");
            }
            searchIndexService.refreshCustomerIndex(id);
            searchIndexService.refreshCustomerRelatedIndexes(id);
        }
        return ids.size();
    }

    @Transactional(rollbackFor = Exception.class)
    public void returnToPool(Long customerId) {
        if (customerId == null || customerId <= 0) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "请选择有效客户");
        }
        Long tenantId = TenantContextHolder.requireTenantId();
        Long userId = UserUtil.getUserId();
        String closedStage = CustomerStageEnum.CLOSED.getCode();
        boolean canTransfer = permissionService.hasPermission("customer:transfer");
        if (customerMapper.returnToPool(customerId, tenantId, userId, closedStage, canTransfer) != 1) {
            Customer customer = customerMapper.selectById(customerId);
            String message = customer != null && closedStage.equals(customer.getStage())
                    ? "已成交的客户不能退回公海池"
                    : "客户不存在、已在公海池或无权退回";
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, message);
        }
        mapper.logReturn(IdUtil.getSnowflakeNextId(), customerId, tenantId, userId);
        searchIndexService.refreshCustomerIndex(customerId);
        searchIndexService.refreshCustomerRelatedIndexes(customerId);
    }
}
