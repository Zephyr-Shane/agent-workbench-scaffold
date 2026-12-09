package cn.szenith.ai.domain.agent.service.armory.factory;

import cn.szenith.ai.domain.agent.model.entity.ArmoryCommandEntity;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentConfigTableVO;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentRegisterVO;
import cn.szenith.ai.domain.agent.service.armory.node.RootNode;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.google.adk.agents.BaseAgent;
import com.google.adk.agents.SequentialAgent;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 默认的装配工厂
 *
 * @author xiaofuge bugstack.cn @小傅哥
 * 2025/12/17 08:16
 */
@Service
public class DefaultArmoryFactory {

    @Resource
    private ApplicationContext applicationContext;

    @Resource
    private RootNode rootNode;

    public StrategyHandler<ArmoryCommandEntity, DynamicContext, AiAgentRegisterVO> armoryStrategyHandler() {
        return rootNode;
    }

    public AiAgentRegisterVO getAiAgentRegisterVO(String agentId) {
        return applicationContext.getBean(agentId, AiAgentRegisterVO.class);
    }

    /**
     * 定义一个上下文对象，用于各个节点串联的时候，写入数据和使用数据
     */
    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class DynamicContext {

        /**
         * LLM API
         */
        private OpenAiApi openAiApi;

        /**
         * LLM ChatModel
         */
        private ChatModel chatModel;

        /**
         * 供「入口 / 分诊」智能体使用的 ChatModel。
         *
         * <p>与 {@link #chatModel} 的区别：关闭了 Spring AI 的内部工具执行
         * （{@code internalToolExecutionEnabled=false}），并且不挂默认 toolCallbacks。
         * 这样工具声明与执行都回到 ADK：ADK 才能把 {@code transfer_to_agent} 当成
         * 真正的工具执行，拿到带 InvocationContext 的 ToolContext 并写入转移动作。
         * 普通子智能体仍用 {@link #chatModel}，行为保持不变。</p>
         */
        private ChatModel routerChatModel;

        /**
         * MCP / 技能等 Spring AI 工具回调。分诊智能体需要把它们转成 ADK 工具后再挂载，
         * 才能在「关闭 Spring AI 内部执行」的前提下继续使用检索能力。
         */
        private List<org.springframework.ai.tool.ToolCallback> toolCallbacks;

        /**
         * 智能体配置组
         */
        private Map<String, BaseAgent> agentGroup = new HashMap<>();

        private AtomicInteger currentStepIndex = new AtomicInteger(0);

        private AiAgentConfigTableVO.Module.AgentWorkflow currentAgentWorkflow;

        private Map<String, Object> dataObjects = new HashMap<>();

        public <T> void setValue(String key, T value) {
            dataObjects.put(key, value);
        }

        public <T> T getValue(String key) {
            return (T) dataObjects.get(key);
        }

        public List<BaseAgent> queryAgentList(List<String> agentNames) {
            if (agentNames == null || agentNames.isEmpty() || agentGroup == null) {
                return Collections.emptyList();
            }

            List<BaseAgent> agents = new ArrayList<>();
            for (String name : agentNames) {
                BaseAgent agent = agentGroup.get(name);
                if (agent != null) {
                    agents.add(agent);
                }
            }

            return agents;
        }

        public void addCurrentStepIndex() {
            currentStepIndex.incrementAndGet();
        }

        public int getCurrentStepIndex() {
            return currentStepIndex.get();
        }

    }

}
