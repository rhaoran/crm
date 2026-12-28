package com.kakarote.ai_crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kakarote.ai_crm.entity.PO.CustomerCloseApproval;
import com.kakarote.ai_crm.entity.VO.CustomerCloseCandidate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface CustomerCloseApprovalMapper extends BaseMapper<CustomerCloseApproval> {
    // These customer operations are called only after the explicit tenant admin check.
    @Select(CustomerMapper.CLOSE_CANDIDATE_QUERY + " FOR UPDATE")
    CustomerCloseCandidate lockCustomerForReview(@Param("customerId") Long customerId);

    @Update("""
            UPDATE crm_customer
            SET stage = 'closed', update_user_id = #{reviewerId}, update_time = CURRENT_TIMESTAMP
            WHERE customer_id = #{customerId} AND status = 1 AND owner_id IS NOT NULL
              AND pool_status IS DISTINCT FROM 'public' AND stage IS DISTINCT FROM 'closed'
            """)
    int closeApprovedCustomer(@Param("customerId") Long customerId, @Param("reviewerId") Long reviewerId);
}
