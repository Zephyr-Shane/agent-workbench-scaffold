package cn.szenith.ai.trigger.config;

import cn.szenith.ai.domain.platform.artifact.BlobStore;
import cn.szenith.ai.domain.platform.repository.ArtifactRepository;
import cn.szenith.ai.domain.platform.repository.ConversationRepository;
import cn.szenith.ai.domain.platform.repository.EventStore;
import cn.szenith.ai.domain.platform.repository.RunRepository;
import cn.szenith.ai.domain.platform.repository.TurnRepository;
import cn.szenith.ai.domain.platform.repository.WorkspaceRepository;
import cn.szenith.ai.domain.platform.runtime.AgentRuntime;
import cn.szenith.ai.domain.platform.runtime.RunBudget;
import cn.szenith.ai.domain.platform.runtime.fake.FakeAgentRuntime;
import cn.szenith.ai.domain.platform.service.ArtifactService;
import cn.szenith.ai.domain.platform.service.ConversationService;
import cn.szenith.ai.domain.platform.service.RunService;
import cn.szenith.ai.domain.platform.service.WorkspaceService;
import cn.szenith.ai.domain.packs.drawio.DrawioPipeline;
import cn.szenith.ai.domain.packs.drawio.runtime.DrawioRuntime;
import cn.szenith.ai.domain.packs.drawio.runtime.ScriptedSemanticRuntime;
import cn.szenith.ai.domain.agent.service.IChatService;
import cn.szenith.ai.infrastructure.adapter.runtime.adk.AdkAgentRuntime;
import cn.szenith.ai.infrastructure.adapter.runtime.adk.AdkEventTranslator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * 内核装配。
 *
 * <p>domain 层刻意不使用 Spring 注解（P2-02），由触发器层集中装配，
 * 保持内核可在无 Spring 环境下单独测试与替换。</p>
 */
@Configuration
public class KernelConfiguration {

    @Bean
    public AgentRuntime fakeAgentRuntime() {
        return new FakeAgentRuntime();
    }

    @Bean
    public AdkEventTranslator adkEventTranslator() {
        return new AdkEventTranslator();
    }

    @Bean
    public AgentRuntime adkAgentRuntime(IChatService chatService, AdkEventTranslator translator) {
        return new AdkAgentRuntime(chatService, translator);
    }

    /**
     * DrawIO 场景：ADK 负责对话，服务端负责语义图 → XML。
     */
    @Bean
    public AgentRuntime drawioAgentRuntime(IChatService chatService, AdkEventTranslator translator) {
        return new DrawioRuntime(new AdkAgentRuntime(chatService, translator));
    }

    /**
     * 本地演示：不调用模型，固定输出一份语义图，用于验证内核全链路。
     */
    @Bean
    public AgentRuntime demoDrawioRuntime() {
        return new DrawioRuntime(new ScriptedSemanticRuntime(), new DrawioPipeline(), "drawio-demo");
    }

    /**
     * 慢速演示：用于本地验证断线重连 / 刷新续传（默认每行间隔 2s，
     * 可用 {@code PLATFORM_DRAWIO_DEMO_DELAY_MS} 调整）。
     */
    @Bean
    public AgentRuntime demoSlowDrawioRuntime(
            @org.springframework.beans.factory.annotation.Value("${platform.drawio.demo-delay-ms:2000}") long delayMillis) {
        return new DrawioRuntime(new ScriptedSemanticRuntime(delayMillis), new DrawioPipeline(), "drawio-demo-slow");
    }

    @Bean
    public WorkspaceService workspaceService(WorkspaceRepository workspaceRepository) {
        return new WorkspaceService(workspaceRepository);
    }

    @Bean
    public ConversationService conversationService(ConversationRepository conversationRepository,
                                                   TurnRepository turnRepository,
                                                   RunRepository runRepository,
                                                   cn.szenith.ai.domain.platform.repository.EventStore eventStore) {
        return new ConversationService(conversationRepository, turnRepository, runRepository, eventStore);
    }

    @Bean
    public ArtifactService artifactService(ArtifactRepository artifactRepository, BlobStore blobStore) {
        return new ArtifactService(artifactRepository, blobStore);
    }

    @Bean
    public RunService runService(RunRepository runRepository,
                                 TurnRepository turnRepository,
                                 ConversationRepository conversationRepository,
                                 EventStore eventStore,
                                 ArtifactService artifactService,
                                 List<AgentRuntime> agentRuntimes,
                                 cn.szenith.ai.domain.platform.memory.ConversationStateService conversationStateService,
                                 cn.szenith.ai.domain.platform.context.ContextBuilder contextBuilder,
                                 cn.szenith.ai.domain.platform.observability.RunTracer runTracer,
                                 @org.springframework.beans.factory.annotation.Value("${platform.run-budget.max-tokens:0}") int maxTokens,
                                 @org.springframework.beans.factory.annotation.Value("${platform.run-budget.max-duration-ms:300000}") long maxDuration,
                                 @org.springframework.beans.factory.annotation.Value("${platform.run-budget.max-events:5000}") int maxEvents,
                                 @org.springframework.beans.factory.annotation.Value("${platform.run-budget.max-tool-calls:50}") int maxToolCalls,
                                 @org.springframework.beans.factory.annotation.Value("${platform.context.max-tokens:8000}") int contextMaxTokens) {
        return new RunService(runRepository, turnRepository, conversationRepository, eventStore, artifactService,
                agentRuntimes, new RunBudget(maxTokens, maxDuration, maxEvents, maxToolCalls),
                conversationStateService, contextBuilder, contextMaxTokens, runTracer);
    }

    @Bean
    public cn.szenith.ai.domain.platform.memory.ConversationStateService conversationStateService(
            ConversationRepository conversationRepository) {
        return new cn.szenith.ai.domain.platform.memory.ConversationStateService(conversationRepository);
    }

    @Bean
    public cn.szenith.ai.domain.platform.context.ContextBuilder contextBuilder() {
        return new cn.szenith.ai.domain.platform.context.ContextBuilder();
    }
}
