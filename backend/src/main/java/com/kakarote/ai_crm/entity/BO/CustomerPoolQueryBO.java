package com.kakarote.ai_crm.entity.BO;

import com.kakarote.ai_crm.common.PageEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class CustomerPoolQueryBO extends PageEntity {
    private String keyword;
    private String industry;
    private String source;
    private String intentLevel;
    private String region;
}
