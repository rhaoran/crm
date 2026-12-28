package com.kakarote.ai_crm.controller;

import com.kakarote.ai_crm.common.BasePage;
import com.kakarote.ai_crm.common.result.Result;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.BO.TenantCreateBO;
import com.kakarote.ai_crm.entity.BO.TenantQueryBO;
import com.kakarote.ai_crm.entity.BO.TenantUpdateBO;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.entity.PO.SaasPlan;
import com.kakarote.ai_crm.mapper.ManageUserMapper;
import com.kakarote.ai_crm.service.SaasTenantService;
import com.kakarote.ai_crm.service.TenantAccessService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/saas")
@RequiredArgsConstructor
public class SaasTenantController {
    private final SaasTenantService tenantService;
    private final TenantAccessService accessService;
    private final ManageUserMapper userMapper;
    private final com.kakarote.ai_crm.mapper.TenantFileObjectMapper fileMapper;

    @GetMapping("/current")
    public Result<Map<String, Object>> current() {
        CrmTenant tenant = accessService.requireActive(TenantContextHolder.requireTenantId());
        return Result.ok(Map.of("tenant", tenant, "usedSeats", userMapper.selectCount(null), "usedStorageBytes", fileMapper.usedBytes()));
    }
    @GetMapping("/plans") public Result<List<SaasPlan>> plans() { return Result.ok(tenantService.plans()); }
    @GetMapping("/tenants") public Result<List<CrmTenant>> list() { return Result.ok(tenantService.list()); }
    @GetMapping("/tenants/page")
    public Result<BasePage<CrmTenant>> page(@Valid TenantQueryBO query) {
        return Result.ok(tenantService.page(query));
    }
    @PostMapping("/tenants") public Result<CrmTenant> create(@Valid @RequestBody TenantCreateBO bo) {
        return Result.ok(tenantService.create(bo));
    }
    @PutMapping("/tenants/{tenantId}") public Result<CrmTenant> update(@PathVariable Long tenantId, @Valid @RequestBody TenantUpdateBO bo) {
        return Result.ok(tenantService.update(tenantId, bo));
    }
}
