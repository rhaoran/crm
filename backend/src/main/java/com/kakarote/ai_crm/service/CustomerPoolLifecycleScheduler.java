package com.kakarote.ai_crm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.mapper.CrmTenantMapper;
import com.kakarote.ai_crm.mapper.CustomerPoolLifecycleMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class CustomerPoolLifecycleScheduler {
    private static final int PAGE_SIZE = 100;

    private final CrmTenantMapper tenants;
    private final CustomerPoolLifecycleMapper mapper;
    private final CustomerPoolLifecycleService lifecycle;

    @Scheduled(fixedDelayString = "${crm.customer-pool.lifecycle-delay-ms:900000}")
    public void run() {
        LocalDateTime now = mapper.currentTime();
        for (CrmTenant tenant : tenants.selectList(Wrappers.<CrmTenant>lambdaQuery()
                .eq(CrmTenant::getStatus, "active"))) {
            if (tenant.getExpiresAt() != null && !tenant.getExpiresAt().isAfter(now)) {
                continue;
            }
            try (var scope = TenantContextHolder.use(tenant.getTenantId(), tenant.getOwnerUserId())) {
                processTenant(tenant.getTenantId(), now);
            } catch (Exception e) {
                log.error("Failed to check customer pool deadlines for tenant {}", tenant.getTenantId(), e);
            }
        }
    }

    private void processTenant(Long tenantId, LocalDateTime now) {
        long afterId = 0L;
        List<CustomerPoolLifecycleMapper.Deadline> page;
        do {
            page = mapper.findDueCycles(tenantId, now, null, afterId, PAGE_SIZE);
            for (var cycle : page) {
                try {
                    lifecycle.process(cycle.customerId(), now);
                } catch (Exception e) {
                    log.error("Failed to process customer pool deadline for tenant {}, customer {}",
                            tenantId, cycle.customerId(), e);
                }
                afterId = cycle.customerId();
            }
        } while (page.size() == PAGE_SIZE);
    }
}
