package com.kakarote.ai_crm.controller;

import com.kakarote.ai_crm.common.BasePage;
import com.kakarote.ai_crm.common.auth.RequirePermission;
import com.kakarote.ai_crm.common.result.Result;
import com.kakarote.ai_crm.entity.VO.CustomerCloseApprovalVO;
import com.kakarote.ai_crm.service.CustomerCloseApprovalService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/customer/close-approvals")
@RequiredArgsConstructor
public class CustomerCloseApprovalController {
    private final CustomerCloseApprovalService service;

    @GetMapping("/customer/{customerId}")
    @RequirePermission("customer:change_stage")
    public Result<CustomerCloseApprovalVO> latest(@PathVariable Long customerId) {
        return Result.ok(service.latest(customerId));
    }

    @PostMapping(value = "/customer/{customerId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission("customer:change_stage")
    public Result<CustomerCloseApprovalVO> submit(@PathVariable Long customerId,
                                                  @RequestPart(value = "contract", required = false) MultipartFile contract) {
        return Result.ok(service.submit(customerId, contract));
    }

    @GetMapping("/pending")
    public Result<BasePage<CustomerCloseApprovalVO>> pending(@RequestParam(defaultValue = "1") long page) {
        return Result.ok(service.pending(Math.max(1, page)));
    }

    @GetMapping("/{approvalId}/contract")
    public ResponseEntity<Resource> download(@PathVariable Long approvalId) {
        var contract = service.download(approvalId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(contract.filename(), StandardCharsets.UTF_8).build().toString())
                .body(new InputStreamResource(contract.stream()));
    }

    @PostMapping("/{approvalId}/review")
    public Result<CustomerCloseApprovalVO> review(@PathVariable Long approvalId, @RequestBody @Valid Review request) {
        return Result.ok(service.review(approvalId, request.approved(), request.note()));
    }

    public record Review(@NotNull Boolean approved, @Size(max = 500) String note) {}
}
