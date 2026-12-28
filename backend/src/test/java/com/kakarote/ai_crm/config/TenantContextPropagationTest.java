package com.kakarote.ai_crm.config;

import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import static org.assertj.core.api.Assertions.*;

class TenantContextPropagationTest {
    @Test void reactiveWorkersReceiveTenantAndDoNotLeakItToTheNextTask() {
        new ContextPropagationConfig().init();
        try (var scope = TenantContextHolder.use(1L, 1L)) {
            Long tenant = Mono.fromCallable(TenantContextHolder::requireTenantId)
                    .subscribeOn(Schedulers.boundedElastic())
                    .contextWrite(context -> context.put("crm.tenant", new TenantContextHolder.Context(2L, 20L))).block();
            assertThat(tenant).isEqualTo(2L);
            assertThat(TenantContextHolder.requireTenantId()).isEqualTo(1L);
        }
        assertThat(Mono.fromCallable(() -> TenantContextHolder.getTenantIdOrNull() == null)
                .subscribeOn(Schedulers.boundedElastic()).block()).isTrue();
    }
}
