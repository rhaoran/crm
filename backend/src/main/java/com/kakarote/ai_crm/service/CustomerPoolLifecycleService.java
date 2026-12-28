package com.kakarote.ai_crm.service;

import cn.hutool.core.util.IdUtil;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.mapper.CustomerPoolLifecycleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Service
@RequiredArgsConstructor
public class CustomerPoolLifecycleService {
    private static final DateTimeFormatter REMINDER_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final CustomerPoolLifecycleMapper mapper;
    private final IGlobalSearchIndexService searchIndexService;

    @Transactional(rollbackFor = Exception.class)
    public void process(Long customerId, LocalDateTime now) {
        Long tenantId = TenantContextHolder.requireTenantId();
        if (mapper.lockCustomer(tenantId, customerId) == null) {
            return;
        }
        // Recheck after taking the row lock so an interaction or another job can invalidate the candidate.
        var due = mapper.findDueCycles(tenantId, now, customerId, 0L, 1);
        if (due.isEmpty()) {
            return;
        }
        var cycle = due.getFirst();
        if (!cycle.dueAt().isAfter(now)) {
            if (mapper.returnIfOverdue(tenantId, customerId, cycle.ownerId(), now) == 1) {
                log(tenantId, cycle, "auto_return");
                searchIndexService.refreshCustomerIndex(customerId);
                searchIndexService.refreshCustomerRelatedIndexes(customerId);
            }
            return;
        }

        Long scheduleId = IdUtil.getSnowflakeNextId();
        LocalDateTime reminderTime = cycle.dueAt().minusDays(7);
        if (reminderTime.isBefore(now)) {
            reminderTime = now;
        }
        String description = "请跟进「%s」。若持续无互动，客户预计于 %s 退回公海池。"
                .formatted(cycle.companyName(), cycle.dueAt().format(REMINDER_DATE));
        mapper.insertReminder(scheduleId, tenantId, customerId, cycle.ownerId(), description,
                reminderTime, reminderTime.plusMinutes(15));
        log(tenantId, cycle, "reminder");
        searchIndexService.refreshScheduleIndex(scheduleId);
    }

    private void log(Long tenantId, CustomerPoolLifecycleMapper.Deadline cycle, String action) {
        mapper.logLifecycleAction(IdUtil.getSnowflakeNextId(), tenantId, cycle.customerId(), cycle.ownerId(),
                action, cycle.dueAt());
    }
}
