package com.kakarote.ai_crm.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/** The scheduler processes one tenant at a time without an authenticated user. */
@Mapper
public interface CustomerPoolLifecycleMapper {
    record Deadline(Long customerId, Long ownerId, String companyName, LocalDateTime dueAt) {}

    @Select("SELECT LOCALTIMESTAMP")
    LocalDateTime currentTime();

    List<Deadline> findDueCycles(@Param("tenantId") Long tenantId, @Param("now") LocalDateTime now,
                                 @Param("customerId") Long customerId, @Param("afterId") long afterId,
                                 @Param("limit") int limit);

    @Select("""
            SELECT customer_id FROM crm_customer
            WHERE tenant_id = #{tenantId} AND customer_id = #{customerId}
            FOR UPDATE SKIP LOCKED
            """)
    Long lockCustomer(@Param("tenantId") Long tenantId, @Param("customerId") Long customerId);

    int returnIfOverdue(@Param("tenantId") Long tenantId, @Param("customerId") Long customerId,
                        @Param("ownerId") Long ownerId, @Param("now") LocalDateTime now);

    @Insert("""
            INSERT INTO crm_schedule (schedule_id, tenant_id, customer_id, title, description, type,
                                      start_time, end_time, create_user_id)
            VALUES (#{scheduleId}, #{tenantId}, #{customerId}, '客户跟进提醒', #{description}, 'other',
                    #{startTime}, #{endTime}, #{ownerId})
            """)
    int insertReminder(@Param("scheduleId") Long scheduleId, @Param("tenantId") Long tenantId,
                       @Param("customerId") Long customerId, @Param("ownerId") Long ownerId,
                       @Param("description") String description, @Param("startTime") LocalDateTime startTime,
                       @Param("endTime") LocalDateTime endTime);

    @Insert("""
            INSERT INTO crm_customer_pool_log (id, tenant_id, customer_id, action, operator_id, follow_up_due_at)
            VALUES (#{id}, #{tenantId}, #{customerId}, #{action}, #{ownerId}, #{dueAt})
            """)
    int logLifecycleAction(@Param("id") Long id, @Param("tenantId") Long tenantId,
                           @Param("customerId") Long customerId, @Param("ownerId") Long ownerId,
                           @Param("action") String action, @Param("dueAt") LocalDateTime dueAt);
}
