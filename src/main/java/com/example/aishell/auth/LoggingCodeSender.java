package com.example.aishell.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class LoggingCodeSender implements CodeSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingCodeSender.class);

    @Override
    public void send(String target, String targetType, String code, String scene) {
        log.info("[验证码] 类型={} 目标={} 场景={} 验证码={}", targetType, target, scene, code);
    }
}
