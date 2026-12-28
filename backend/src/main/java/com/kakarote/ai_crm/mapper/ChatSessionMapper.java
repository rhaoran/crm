package com.kakarote.ai_crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.kakarote.ai_crm.entity.PO.ChatSession;
import com.kakarote.ai_crm.entity.VO.ChatSessionVO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 会话Mapper
 */
@Mapper
public interface ChatSessionMapper extends BaseMapper<ChatSession> {

    /**
     * 分页查询用户会话
     */
    IPage<ChatSessionVO> queryPageList(IPage<ChatSessionVO> page, @Param("userId") Long userId);

    /**
     * 查询会话详情
     */
    ChatSessionVO getSessionById(@Param("sessionId") Long sessionId);

    @Select("""
            SELECT s.*
            FROM crm_chat_session s
            JOIN crm_customer c ON c.customer_id = s.customer_id AND c.tenant_id = s.tenant_id
            WHERE s.customer_id = #{customerId} AND s.user_id = #{userId}
              AND (c.claimed_at IS NULL OR s.create_time >= c.claimed_at)
            ORDER BY COALESCE(s.update_time, s.create_time) DESC NULLS LAST, s.session_id DESC
            LIMIT 1
            """)
    ChatSession findCurrentCustomerSession(@Param("customerId") Long customerId, @Param("userId") Long userId);

    @Insert("""
            INSERT INTO crm_chat_session (session_id, tenant_id, user_id, customer_id, title, app_code,
                                          pinned, status, create_time, update_time)
            SELECT #{sessionId}, c.tenant_id, #{userId}, c.customer_id, c.company_name, 'general',
                   FALSE, 1, clock_timestamp(), clock_timestamp()
            FROM crm_customer c
            WHERE c.customer_id = #{customerId} AND c.tenant_id = #{tenantId} AND c.status = 1
            """)
    int insertEmptyCustomerSession(@Param("sessionId") Long sessionId, @Param("tenantId") Long tenantId,
                                   @Param("customerId") Long customerId, @Param("userId") Long userId);
}
