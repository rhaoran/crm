package com.kakarote.ai_crm.common.tenant;

import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;

/** Trusted request/job context. An absent context never means access to all tenants. */
public final class TenantContextHolder {
    private static final ThreadLocal<Context> CONTEXT = new ThreadLocal<>();

    private TenantContextHolder() {}

    public record Context(Long tenantId, Long ownerUserId) {
        public Context {
            if (tenantId == null || tenantId <= 0) {
                throw new IllegalArgumentException("tenantId must be positive");
            }
        }
    }

    public static Context snapshot() { return CONTEXT.get(); }
    public static Long getTenantIdOrNull() { return CONTEXT.get() == null ? null : CONTEXT.get().tenantId(); }
    public static Long requireTenantId() {
        Long id = getTenantIdOrNull();
        if (id == null) throw new BusinessException(SystemCodeEnum.SYSTEM_NOT_LOGIN, "缺少有效的企业身份，请重新登录");
        return id;
    }
    public static Long getOwnerUserId() { return CONTEXT.get() == null ? null : CONTEXT.get().ownerUserId(); }
    public static void restore(Context context) {
        if (context == null) CONTEXT.remove(); else CONTEXT.set(context);
    }
    public static Scope use(Long tenantId, Long ownerUserId) { return use(new Context(tenantId, ownerUserId)); }
    public static Scope use(Context context) {
        Context previous = snapshot();
        restore(context);
        return () -> restore(previous);
    }
    public static void clear() { CONTEXT.remove(); }
    public static String cacheKey(String prefix, Object suffix) {
        return prefix + requireTenantId() + ":" + suffix;
    }
    public interface Scope extends AutoCloseable { @Override void close(); }
}
