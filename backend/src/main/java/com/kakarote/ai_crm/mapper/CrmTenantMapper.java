package com.kakarote.ai_crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface CrmTenantMapper extends BaseMapper<CrmTenant> {
    @Select("SELECT * FROM crm_tenant WHERE tenant_id = #{id} FOR UPDATE")
    CrmTenant lockById(Long id);
}
