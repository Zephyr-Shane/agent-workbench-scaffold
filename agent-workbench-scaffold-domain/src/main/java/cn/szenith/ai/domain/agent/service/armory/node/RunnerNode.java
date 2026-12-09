package cn.szenith.ai.domain.agent.service.armory.node;

import cn.szenith.ai.domain.agent.model.entity.ArmoryCommandEntity;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentConfigTableVO;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentRegisterVO;
import cn.szenith.ai.domain.agent.service.armory.AbstractArmorySupport;
import cn.szenith.ai.domain.agent.service.armory.factory.DefaultArmoryFactory;
import cn.szenith.ai.types.enums.ResponseCode;
import cn.szenith.ai.types.exception.AppException;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.google.adk.agents.BaseAgent;
import com.google.adk.agents.SequentialAgent;
import com.google.adk.apps.App;
import com.google.adk.plugins.BasePlugin;
import com.google.adk.runner.InMemoryRunner;
import com.google.adk.runner.Runner;
import com.google.adk.summarizer.EventsCompactionConfig;
import com.google.adk.summarizer.LlmEventSummarizer;
import cn.szenith.ai.domain.agent.service.armory.matter.patch.MySpringAI;
import cn.szenith.ai.domain.agent.service.session.IAdkSessionServiceFactory;
import com.google.common.collect.ImmutableList;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 执行节点
 *
 * @author xiaofuge bugstack.cn @小傅哥
 * 2025/12/29 16:09
 */
@Slf4j
@Service
public class RunnerNode extends AbstractArmorySupport {

    /**
     * ADK 持久化 SessionService 工厂（infrastructure 层提供，配置 adk.session-service=mysql 时启用）。
     * 默认（未提供或 memory）保持 InMemoryRunner 行为，向后兼容。
     */
    @Autowired(required = false)
    private IAdkSessionServiceFactory adkSessionServiceFactory;

    /**
     * 上下文压缩（ADR-007 配套）：当会话事件累积的 prompt token 超过阈值时，
     * 由 ADK 用 LLM 把较早的轮次滚动总结成一条 compaction 事件，只保留最近若干条原文。
     * 默认关闭（<=0），避免在未知模型上额外消耗一次调用。
     */
    @Value("${adk.compaction.token-threshold:0}")
    private int compactionTokenThreshold;

    /** 压缩时保留的最近事件条数（原文，不压缩）。 */
    @Value("${adk.compaction.retention-events:20}")
    private int compactionRetentionEvents;

    /** 触发压缩所需的滑动窗口间隔（新增多少个 invocation 后检查一次）。 */
    @Value("${adk.compaction.interval:4}")
    private int compactionInterval;

    /** 相邻两次压缩摘要之间重叠的 invocation 数，保持上下文连续。 */
    @Value("${adk.compaction.overlap:1}")
    private int compactionOverlap;

    protected AiAgentRegisterVO doApply(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        log.info("Ai Agent 装配操作 - RunnerNode");

        AiAgentConfigTableVO aiAgentConfigTableVO = requestParameter.getAiAgentConfigTableVO();
        String appName = aiAgentConfigTableVO.getAppName();
        AiAgentConfigTableVO.Agent agent = aiAgentConfigTableVO.getAgent();
        String agentId = agent.getAgentId();
        String agentName = agent.getAgentName();
        String agentDesc = agent.getAgentDesc();

        Runner runner = getRunner(dynamicContext, aiAgentConfigTableVO, appName);

        AiAgentRegisterVO aiAgentRegisterVO = AiAgentRegisterVO.builder()
                .appName(appName)
                .agentId(agentId)
                .agentName(agentName)
                .agentDesc(agentDesc)
                .runner(runner)
                .build();

        // 注册到 Spring 容器
        registerBean(agentId, AiAgentRegisterVO.class, aiAgentRegisterVO);

        return aiAgentRegisterVO;
    }

    private Runner getRunner(DefaultArmoryFactory.DynamicContext dynamicContext, AiAgentConfigTableVO aiAgentConfigTableVO, String appName) {
        AiAgentConfigTableVO.Module.Runner runnerConfig = aiAgentConfigTableVO.getModule().getRunner();

        String agentName = runnerConfig.getAgentName();
        if (StringUtils.isBlank(agentName)) {
            log.error("runner.agentName is null");
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
        }

        BaseAgent baseAgent = dynamicContext.getAgentGroup().get(agentName);

        List<BasePlugin> plugins;
        List<String> pluginNameList = runnerConfig.getPluginNameList();
        if (null != pluginNameList && !pluginNameList.isEmpty()) {
            plugins = new ArrayList<>();
            for (String pluginName : pluginNameList) {
                BasePlugin plugin = getBean(pluginName);
                plugins.add(plugin);
            }
        } else {
            plugins = ImmutableList.of();
        }

        // 配置 adk.session-service=mysql 时注入 MySQL 持久化 SessionService（短期记忆落盘，重启不丢上下文）
        if (adkSessionServiceFactory != null && adkSessionServiceFactory.enabled()) {
            log.info("Runner 装配使用 MySQLSessionService（ADK 会话持久化）appName:{}", appName);
            // 上下文压缩（可选）：只有配置了正阈值才开启
            EventsCompactionConfig compaction = buildCompactionConfig(dynamicContext);
            if (compaction != null) {
                log.info("ADK 上下文压缩已启用 appName:{} threshold:{} retention:{} interval:{} overlap:{}",
                        appName, compactionTokenThreshold, compactionRetentionEvents,
                        compactionInterval, compactionOverlap);
                // Runner.Builder 没有直接的 compaction 入口，通过 App 装配（App 才携带 compaction 配置）
                App app = App.builder()
                        .name(appName)
                        .rootAgent(baseAgent)
                        .plugins(plugins)
                        .eventsCompactionConfig(compaction)
                        .build();
                return Runner.builder()
                        .app(app)
                        .sessionService(adkSessionServiceFactory.sessionService())
                        .build();
            }
            return Runner.builder()
                    .agent(baseAgent)
                    .appName(appName)
                    .sessionService(adkSessionServiceFactory.sessionService())
                    .plugins(plugins)
                    .build();
        }

        return new InMemoryRunner(baseAgent, appName, plugins);
    }

    /**
     * 构建事件压缩配置。阈值 <=0 或拿不到模型时返回 null（不启用）。
     *
     * <p>用 {@link LlmEventSummarizer} 复用当前 ChatModel 做摘要；滑动窗口配置
     * （interval/overlap）走 ADK 的 invocation 计数逻辑，tokenThreshold 触发
     * tail-retention 压缩，只保留最近 {@link #compactionRetentionEvents} 条原文。</p>
     */
    private EventsCompactionConfig buildCompactionConfig(DefaultArmoryFactory.DynamicContext dynamicContext) {
        if (compactionTokenThreshold <= 0) {
            return null;
        }
        org.springframework.ai.chat.model.ChatModel chatModel =
                dynamicContext == null ? null : dynamicContext.getChatModel();
        if (chatModel == null) {
            log.warn("上下文压缩无法启用：上下文里没有可用的 ChatModel");
            return null;
        }
        return EventsCompactionConfig.builder()
                .compactionInterval(Math.max(1, compactionInterval))
                .overlapSize(Math.max(0, compactionOverlap))
                .summarizer(new LlmEventSummarizer(new MySpringAI(chatModel)))
                .tokenThreshold(compactionTokenThreshold)
                .eventRetentionSize(Math.max(0, compactionRetentionEvents))
                .build();
    }

    @Override
    public StrategyHandler<ArmoryCommandEntity, DefaultArmoryFactory.DynamicContext, AiAgentRegisterVO> get(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        return defaultStrategyHandler;
    }


}
