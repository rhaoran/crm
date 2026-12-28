package com.kakarote.ai_crm.config;

import com.alibaba.fastjson.JSON;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kakarote.ai_crm.entity.BO.LoginUser;
import com.kakarote.ai_crm.entity.PO.ManagerUser;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class TenantSessionSerializationTest {
    @Test void redisSessionKeepsTenantMembership() {
        ManagerUser user = new ManagerUser(); user.setUserId(23L); user.setTenantId(12L); user.setPlatformAdmin(false);
        LoginUser login = new LoginUser(); login.setUser(user);
        LoginUser restored = JSON.parseObject(JSON.toJSONString(login), LoginUser.class);
        assertThat(restored.getUser().getTenantId()).isEqualTo(12L);
    }
    @Test void businessJsonCannotAssignTenantOrPlatformPrivilege() throws Exception {
        ManagerUser user = new ObjectMapper().readValue("{\"userId\":23,\"tenantId\":999,\"platformAdmin\":true}", ManagerUser.class);
        assertThat(user.getTenantId()).isNull();
        assertThat(user.getPlatformAdmin()).isNull();
    }
}
