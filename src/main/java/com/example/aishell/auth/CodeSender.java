package com.example.aishell.auth;

/**
 * 验证码发送通道抽象（短信/邮件服务商由部署环境接入），默认实现仅记录日志。
 */
public interface CodeSender {

    void send(String target, String targetType, String code, String scene);
}
