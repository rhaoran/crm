package com.kakarote.ai_crm.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

@Slf4j
@Service
public class KnowledgePreviewTokenService {

    private static final String KEY_PREFIX = "knowledge:preview:";
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Autowired
    private TenantAccessService tenantAccessService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.kakarote.ai_crm.mapper.ManageUserMapper userMapper;

    public KnowledgePreviewTokenService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public PreviewToken createToken(Long knowledgeId, Long userId) {
        String token = IdUtil.fastSimpleUUID();
        Instant expiresAt = Instant.now().plus(DEFAULT_TTL);
        PreviewPayload payload = new PreviewPayload(knowledgeId, userId,
                com.kakarote.ai_crm.common.tenant.TenantContextHolder.requireTenantId(), expiresAt.toEpochMilli());
        try {
            redisTemplate.opsForValue().set(
                    KEY_PREFIX + token,
                    objectMapper.writeValueAsString(payload),
                    DEFAULT_TTL
            );
        } catch (Exception e) {
            log.error("Failed to create knowledge preview token: knowledgeId={}", knowledgeId, e);
            throw new IllegalStateException("Failed to create preview token", e);
        }
        return new PreviewToken(token, expiresAt, DEFAULT_TTL.toSeconds());
    }

    public boolean validateToken(String token, Long knowledgeId) {
        if (StrUtil.isBlank(token) || knowledgeId == null) {
            return false;
        }
        try {
            String value = redisTemplate.opsForValue().get(KEY_PREFIX + token);
            if (StrUtil.isBlank(value)) {
                return false;
            }
            PreviewPayload payload = objectMapper.readValue(value, PreviewPayload.class);
            if (!Objects.equals(payload.knowledgeId(), knowledgeId) || payload.tenantId() == null
                    || payload.expiresAtEpochMillis() < System.currentTimeMillis()) return false;
            Long currentTenant = com.kakarote.ai_crm.common.tenant.TenantContextHolder.getTenantIdOrNull();
            if (currentTenant != null && !currentTenant.equals(payload.tenantId())) return false;
            var tenant = tenantAccessService.requireActive(payload.tenantId());
            com.kakarote.ai_crm.common.tenant.TenantContextHolder.restore(
                    new com.kakarote.ai_crm.common.tenant.TenantContextHolder.Context(tenant.getTenantId(), tenant.getOwnerUserId()));
            var user = userMapper.selectById(payload.userId());
            if (user == null || !Integer.valueOf(1).equals(user.getStatus())) return false;
            var login = new com.kakarote.ai_crm.entity.BO.LoginUser();
            login.setUser(user);
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                    new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(login, null, java.util.List.of()));
            return true;
        } catch (Exception e) {
            log.warn("Failed to validate knowledge preview token: knowledgeId={}", knowledgeId, e);
            return false;
        }
    }

    public record PreviewToken(String token, Instant expiresAt, long expiresInSeconds) {
    }

    private record PreviewPayload(Long knowledgeId, Long userId, Long tenantId, long expiresAtEpochMillis) {
    }
}
