package com.kakarote.ai_crm.entity.BO;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class TenantUpdateBO {
    @NotBlank @Size(max = 120) private String name;
    @NotBlank @Pattern(regexp = "active|suspended") private String status;
    @NotBlank private String planCode;
    @Min(1) private Integer seatLimit;
    @Min(1) private Long storageLimitBytes;
    private LocalDateTime expiresAt;
}
