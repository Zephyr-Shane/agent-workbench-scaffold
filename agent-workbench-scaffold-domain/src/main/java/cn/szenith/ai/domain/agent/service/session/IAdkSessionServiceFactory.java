package cn.szenith.ai.domain.agent.service.session;

import com.google.adk.sessions.BaseSessionService;

/**
 * ADK SessionService 提供者接口。
 * domain 层只声明契约，持久化实现由 infrastructure 层提供（Spring 运行时注入），
 * 用于把 ADK 的短期记忆（Session + Events）从 JVM 内存切换到 MySQL。
 */
public interface IAdkSessionServiceFactory {

    /**
     * 是否启用持久化 SessionService（配置 adk.session-service=mysql 时为 true）
     */
    boolean enabled();

    /**
     * 获取持久化 SessionService 实例（单例）
     */
    BaseSessionService sessionService();

}
