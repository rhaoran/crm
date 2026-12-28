package com.kakarote.ai_crm.config;

import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.common.tenant.TenantEntity;
import com.kakarote.ai_crm.entity.PO.AccessLog;
import com.kakarote.ai_crm.entity.PO.ErrorLog;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import java.util.Collection;
import java.util.Map;

/** Assign ownership before parameter binding, including custom mapper inserts and batches. */
public class TenantWriteGuard implements InnerInterceptor {
    @Override public void beforeUpdate(Executor executor, MappedStatement statement, Object parameter) {
        assign(parameter);
    }
    private void assign(Object value) {
        if (value instanceof TenantEntity entity && !(entity instanceof AccessLog) && !(entity instanceof ErrorLog)) {
            entity.setTenantId(TenantContextHolder.requireTenantId());
        } else if (value instanceof Map<?, ?> map) {
            map.values().forEach(this::assign);
        } else if (value instanceof Collection<?> collection) {
            collection.forEach(this::assign);
        } else if (value instanceof Object[] values) {
            for (Object item : values) assign(item);
        }
    }
}
