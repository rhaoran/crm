package com.kakarote.ai_crm.im.ws;

import cn.hutool.core.util.StrUtil;
import com.kakarote.ai_crm.config.security.service.TokenService;
import com.kakarote.ai_crm.entity.BO.LoginUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/** Authenticates the STOMP CONNECT frame using the Manager-Token native header. */
@Component
public class ImStompAuthChannelInterceptor implements ChannelInterceptor {
    private final java.util.Map<String, String> sessionTokens = new java.util.concurrent.ConcurrentHashMap<>();

    @Autowired
    private TokenService tokenService;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor != null && StompCommand.CONNECT.equals(accessor.getCommand())) {
            String token = accessor.getFirstNativeHeader("Manager-Token");
            LoginUser loginUser = StrUtil.isBlank(token) ? null : tokenService.getLoginUser(token);
            if (loginUser == null || loginUser.getUser() == null || loginUser.getUser().getUserId() == null
                    || loginUser.getUser().getTenantId() == null) {
                throw new MessagingException("IM 鉴权失败：无效或过期的登录令牌");
            }
            // Build a new mutable accessor so we can set the user principal
            StompHeaderAccessor mutableAccessor = StompHeaderAccessor.wrap(message);
            mutableAccessor.setLeaveMutable(true);
            mutableAccessor.setUser(new ImPrincipal(String.valueOf(loginUser.getUser().getUserId()), loginUser.getUser().getTenantId()));
            sessionTokens.put(accessor.getSessionId(), token);
            return MessageBuilder.createMessage(message.getPayload(), mutableAccessor.getMessageHeaders());
        }
        if (accessor != null && StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            String token = sessionTokens.get(accessor.getSessionId());
            LoginUser login = token == null ? null : tokenService.getLoginUser(token);
            String destination = accessor.getDestination();
            if (login == null || !("/user/queue/im".equals(destination)
                    || ("/topic/im.presence/" + login.getUser().getTenantId()).equals(destination))) {
                throw new MessagingException("无权订阅该消息通道");
            }
        }
        if (accessor != null && StompCommand.SEND.equals(accessor.getCommand())) {
            throw new MessagingException("请通过企业消息接口发送消息");
        }
        if (accessor != null && StompCommand.DISCONNECT.equals(accessor.getCommand())) sessionTokens.remove(accessor.getSessionId());
        return message;
    }

    public ChannelInterceptor outbound() {
        return new ChannelInterceptor() {
            @Override public Message<?> preSend(Message<?> message, MessageChannel channel) {
                var accessor = StompHeaderAccessor.wrap(message);
                if (accessor.getSessionId() == null) return message;
                String token = sessionTokens.get(accessor.getSessionId());
                return token != null && tokenService.getLoginUser(token) == null ? null : message;
            }
        };
    }

    @org.springframework.context.event.EventListener
    public void disconnected(org.springframework.web.socket.messaging.SessionDisconnectEvent event) {
        sessionTokens.remove(event.getSessionId());
    }
}
