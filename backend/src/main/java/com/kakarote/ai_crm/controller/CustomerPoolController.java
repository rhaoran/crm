package com.kakarote.ai_crm.controller;

import com.kakarote.ai_crm.common.BasePage;
import com.kakarote.ai_crm.common.auth.RequirePermission;
import com.kakarote.ai_crm.common.result.Result;
import com.kakarote.ai_crm.entity.BO.CustomerPoolQueryBO;
import com.kakarote.ai_crm.service.CustomerPoolService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/customer/pool")
@RequiredArgsConstructor
public class CustomerPoolController {
    private final CustomerPoolService service;

    @PostMapping("/queryPageList")
    @RequirePermission("customer:view")
    public Result<BasePage<Map<String, Object>>> query(@RequestBody CustomerPoolQueryBO query) {
        return Result.ok(service.query(query));
    }

    @GetMapping("/statistics")
    @RequirePermission("customer:view")
    public Result<Map<String, Long>> statistics() {
        return Result.ok(service.statistics());
    }

    @PostMapping("/claim")
    @RequirePermission("customer:edit")
    public Result<Integer> claim(@RequestBody List<Long> customerIds) {
        return Result.ok(service.claim(customerIds));
    }

    @PostMapping("/return/{customerId}")
    @RequirePermission("customer:view")
    public Result<String> returnToPool(@PathVariable Long customerId) {
        service.returnToPool(customerId);
        return Result.ok();
    }
}
