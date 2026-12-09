package cn.szenith.ai.infrastructure.adapter.session;

import cn.szenith.ai.domain.agent.service.session.IAdkSessionServiceFactory;
import cn.szenith.ai.infrastructure.dao.IAdkEventDao;
import cn.szenith.ai.infrastructure.dao.IAdkSessionDao;
import com.google.adk.sessions.BaseSessionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/**
 * ADK 持久化 SessionService 工厂（配置 adk.session-service=mysql 时启用）。
 */
@Slf4j
@Component
public class AdkSessionServiceFactory implements IAdkSessionServiceFactory {

    @Value("${adk.session-service:memory}")
    private String mode;

    @Resource
    private IAdkSessionDao sessionDao;

    @Resource
    private IAdkEventDao eventDao;

    private volatile MySQLSessionService singleton;

    @Override
    public boolean enabled() {
        return "mysql".equalsIgnoreCase(mode);
    }

    @Override
    public BaseSessionService sessionService() {
        if (singleton == null) {
            synchronized (this) {
                if (singleton == null) {
                    singleton = new MySQLSessionService(sessionDao, eventDao);
                    log.info("MySQLSessionService 初始化完成（ADK 短期记忆持久化已启用）");
                }
            }
        }
        return singleton;
    }

}
