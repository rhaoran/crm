package com.kakarote.ai_crm.entity.PO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.kakarote.ai_crm.common.tenant.TenantEntity;
import lombok.Data;
import java.time.LocalDateTime;
@Data @TableName("crm_file_object")
public class TenantFileObject extends TenantEntity {
    @TableId private Long fileId;
    private String objectKey;
    private Long fileSize;
    private Long createUserId;
    private LocalDateTime createTime;
}
