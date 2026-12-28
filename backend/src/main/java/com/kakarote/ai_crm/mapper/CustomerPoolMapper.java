package com.kakarote.ai_crm.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.kakarote.ai_crm.entity.BO.CustomerPoolQueryBO;
import org.apache.ibatis.annotations.*;
import java.util.Map;

/** Public-pool access deliberately replaces owner scope with public status and explicit tenant scope. */
@Mapper
public interface CustomerPoolMapper {
    @Select("""
        <script>
        SELECT CAST(customer_id AS varchar) AS "customerId", company_name AS "companyName",
               legal_representative AS "legalRepresentative", primary_contact_phone AS "phone",
               unified_social_credit_code AS "creditCode", industry, address,
               province_code AS "provinceCode", city_code AS "cityCode", district_code AS "districtCode",
               intent_level AS "intentLevel", source
        FROM crm_customer
        WHERE tenant_id = #{tenantId} AND pool_status = 'public' AND owner_id IS NULL AND status = 1
        <if test="q.keyword != null and q.keyword != ''">
          AND (company_name ILIKE CONCAT('%', #{q.keyword}, '%')
            OR legal_representative ILIKE CONCAT('%', #{q.keyword}, '%')
            OR primary_contact_phone LIKE CONCAT('%', #{q.keyword}, '%')
            OR unified_social_credit_code ILIKE CONCAT('%', #{q.keyword}, '%'))
        </if>
        <if test="q.industry != null and q.industry != ''">AND industry = #{q.industry}</if>
        <if test="q.source != null and q.source != ''">AND source = #{q.source}</if>
        <if test="q.intentLevel != null and q.intentLevel != ''">AND intent_level = #{q.intentLevel}</if>
        <if test="q.region != null and q.region != ''">
          AND (address ILIKE CONCAT('%', #{q.region}, '%') OR province_code = #{q.region}
               OR city_code = #{q.region} OR district_code = #{q.region})
        </if>
        ORDER BY pool_entered_at DESC NULLS LAST, customer_id DESC
        </script>
        """)
    IPage<Map<String, Object>> query(IPage<Map<String, Object>> page, @Param("q") CustomerPoolQueryBO query,
                                    @Param("tenantId") Long tenantId);

    @Select("""
        SELECT COUNT(*) FROM crm_customer
        WHERE tenant_id = #{tenantId} AND pool_status = 'public' AND owner_id IS NULL AND status = 1
        """)
    long countPublic(@Param("tenantId") Long tenantId);

    @Select("""
        SELECT COUNT(*) FROM crm_customer_pool_log
        WHERE tenant_id = #{tenantId} AND action = 'claim' AND to_owner_id = #{userId}
          AND create_time >= #{weekStart} AND create_time < #{weekEnd}
        """)
    long countClaims(@Param("tenantId") Long tenantId, @Param("userId") Long userId,
                     @Param("weekStart") java.time.LocalDateTime weekStart,
                     @Param("weekEnd") java.time.LocalDateTime weekEnd);

    @Update("""
        UPDATE crm_customer SET pool_status = 'assigned', owner_id = #{userId}, stage = 'lead',
          claimed_at = clock_timestamp(), update_user_id = #{userId}, update_time = CURRENT_TIMESTAMP
        WHERE customer_id = #{customerId} AND tenant_id = #{tenantId}
          AND pool_status = 'public' AND owner_id IS NULL AND status = 1
        """)
    int claim(@Param("customerId") Long customerId, @Param("tenantId") Long tenantId,
              @Param("userId") Long userId);

    @Insert("""
        INSERT INTO crm_customer_pool_log (id, tenant_id, customer_id, action, operator_id, to_owner_id)
        VALUES (#{id}, #{tenantId}, #{customerId}, 'claim', #{userId}, #{userId})
        """)
    int logClaim(@Param("id") Long id, @Param("customerId") Long customerId,
                 @Param("tenantId") Long tenantId, @Param("userId") Long userId);

    @Insert("""
        INSERT INTO crm_customer_pool_log (id, tenant_id, customer_id, action, operator_id)
        VALUES (#{id}, #{tenantId}, #{customerId}, 'return', #{userId})
        """)
    int logReturn(@Param("id") Long id, @Param("customerId") Long customerId,
                  @Param("tenantId") Long tenantId, @Param("userId") Long userId);

    @Insert("""
        INSERT INTO crm_customer_pool_log (id, tenant_id, customer_id, action, operator_id)
        VALUES (#{id}, #{tenantId}, #{customerId}, 'lost_return', #{userId})
        """)
    int logLostReturn(@Param("id") Long id, @Param("customerId") Long customerId,
                      @Param("tenantId") Long tenantId, @Param("userId") Long userId);
}
