package com.kakarote.ai_crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kakarote.ai_crm.entity.PO.ManagerRole;
import com.kakarote.ai_crm.entity.VO.RoleVO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * <p>
 * 角色表 Mapper 接口
 * </p>
 *
 * @author guomenghao
 * @since 2023-02-15
 */

public interface ManagerRoleMapper extends BaseMapper<ManagerRole> {

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM manager_role r
                JOIN manager_user_role ur ON ur.role_id = r.role_id AND ur.tenant_id = r.tenant_id
                WHERE ur.user_id = #{userId}
                  AND (r.realm = 'super_admin' OR
                       (r.role_name IN ('超级管理员', 'super admin') AND
                        (r.realm IS NULL OR r.realm LIKE 'wk_role_%')))
            )
            """)
    boolean isAdministrator(@Param("userId") Long userId);

    /**
     * 查询角色列表包含用户Count。
     */
    List<RoleVO> queryRoleListWithUserCount(@Param("search") String search);
}
