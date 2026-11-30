package com.bank.transaction.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // In-memory message broker to carry messages to clients on destinations prefixed with /topic
        registry.enableSimpleBroker("/topic");
        // Prefix for messages bound for @MessageMapping methods
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Primary WebSocket STOMP endpoint for frontend client connection
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns("*");

        // Optional SockJS fallback endpoint
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns("*")
                .withSockJS();

        // Transaction stream specific endpoint alias
        registry.addEndpoint("/ws/transactions")
                .setAllowedOriginPatterns("*");

        registry.addEndpoint("/ws/transactions")
                .setAllowedOriginPatterns("*")
                .withSockJS();
    }
}
