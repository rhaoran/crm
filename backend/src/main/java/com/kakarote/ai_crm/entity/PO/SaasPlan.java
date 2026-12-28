package com.kakarote.ai_crm.entity.PO;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("saas_plan")
public class SaasPlan {
    @TableId private String planCode;
    private String name;
    private Integer seatLimit;
    private Long storageLimitBytes;
}
