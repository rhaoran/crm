package com.kakarote.ai_crm.entity.BO;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class TenantCreateBO {
    @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{2,47}") private String tenantCode;
    // The initial root department uses this name (manager_dept.dept_name).
    @NotBlank @Size(max = 100) private String name;
    @NotBlank @Size(max = 64) private String adminUsername;
    @NotBlank @Size(min = 8, max = 72) private String adminPassword;
    @NotBlank @Size(max = 64) private String adminName;
    @NotBlank private String planCode;
    @Min(1) private Integer seatLimit;
    @Min(1) private Long storageLimitBytes;
    private LocalDateTime expiresAt;
}
