package com.kakarote.ai_crm.mapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kakarote.ai_crm.entity.PO.TenantFileObject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
@Mapper public interface TenantFileObjectMapper extends BaseMapper<TenantFileObject> {
    @Select("SELECT COALESCE(SUM(file_size), 0) FROM crm_file_object") Long usedBytes();

    /** Read access is limited to registered files referenced by the default knowledge library. */
    @InterceptorIgnore(tenantLine = "true")
    @Select("""
            SELECT f.object_key FROM crm_file_object f
            JOIN crm_tenant t ON t.tenant_id = f.tenant_id AND t.tenant_code = 'default'
            JOIN crm_knowledge k ON k.tenant_id = f.tenant_id
            WHERE k.status != 2
              AND (k.file_path = #{path} OR CONCAT('tenants/', k.tenant_id, '/', k.file_path) = #{path})
              AND (f.object_key = k.file_path OR f.object_key = CONCAT('tenants/', k.tenant_id, '/', k.file_path))
            LIMIT 1
            """)
    String sharedKnowledgeKey(@Param("path") String path);
}
