package cn.szenith.ai.domain.agent.service.armory.node;

import cn.szenith.ai.domain.agent.model.entity.ArmoryCommandEntity;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentConfigTableVO;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentRegisterVO;
import cn.szenith.ai.domain.agent.service.armory.AbstractArmorySupport;
import cn.szenith.ai.domain.agent.service.armory.factory.DefaultArmoryFactory;
import cn.szenith.ai.domain.agent.service.armory.matter.patch.MySpringAI;
import cn.szenith.ai.domain.agent.service.armory.matter.patch.RouterGuard;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.google.adk.agents.BaseAgent;
import com.google.adk.agents.LlmAgent;
import com.google.adk.models.springai.ToolConverter;
import com.google.adk.tools.BaseTool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;

/**
 * 入口（分诊）智能体装配节点。
 *
 * <p>装配顺序：ChatModelNode → AgentNode（普通 agent）→ AgentWorkflowNode（工作流）
 * → <b>RootAgentNode</b> → RunnerNode。</p>
 *
 * <p>为什么必须单独一个节点：{@link LlmAgent} 的子智能体在构造时就绑定父子关系，
 * 而入口智能体的子节点往往是工作流（例如 sequential_draw_process），工作流要等
 * AgentWorkflowNode 跑完才存在。因此入口智能体只能在最后构建。</p>
 *
 * <p>与普通 agent 的两点差异：</p>
 * <ol>
 *   <li>使用 {@code routerChatModel}（关闭 Spring AI 内部工具执行），让 ADK 真正拥有
 *       工具执行权——只有这样才能执行 {@code transfer_to_agent} 并写入转移动作；</li>
 *   <li>把 MCP / 技能工具转成 ADK 工具挂到 agent 上（Spring AI 不再代为执行）。</li>
 * </ol>
 */
@Slf4j
@Service
public class RootAgentNode extends AbstractArmorySupport {

    @Resource
    private RunnerNode runnerNode;

    @Override
    protected AiAgentRegisterVO doApply(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        log.info("Ai Agent 装配操作 - RootAgentNode");

        AiAgentConfigTableVO aiAgentConfigTableVO = requestParameter.getAiAgentConfigTableVO();
        List<AiAgentConfigTableVO.Module.Agent> agents = aiAgentConfigTableVO.getModule().getAgents();

        if (agents != null) {
            for (AiAgentConfigTableVO.Module.Agent agentConfig : agents) {
                List<String> subAgentNames = agentConfig.getSubAgents();
                if (subAgentNames == null || subAgentNames.isEmpty()) {
                    continue;
                }
                dynamicContext.getAgentGroup().put(
                        agentConfig.getName(), buildRootAgent(agentConfig, subAgentNames, dynamicContext));
                log.info("入口智能体装配完成 name:{} subAgents:{}",
                        agentConfig.getName(), subAgentNames);
            }
        }

        return router(requestParameter, dynamicContext);
    }

    private LlmAgent buildRootAgent(AiAgentConfigTableVO.Module.Agent agentConfig,
                                    List<String> subAgentNames,
                                    DefaultArmoryFactory.DynamicContext dynamicContext) {
        ChatModel routerChatModel = dynamicContext.getRouterChatModel();
        if (routerChatModel == null) {
            throw new IllegalStateException(
                    "入口智能体 " + agentConfig.getName() + " 需要 ADK 原生工具执行，但 routerChatModel 未装配");
        }

        List<BaseAgent> subAgents = dynamicContext.queryAgentList(subAgentNames);
        if (subAgents.size() != subAgentNames.size()) {
            List<String> missing = new ArrayList<>(subAgentNames);
            missing.removeIf(name -> dynamicContext.getAgentGroup().containsKey(name));
            throw new IllegalStateException(
                    "入口智能体 " + agentConfig.getName() + " 的子智能体未找到: " + missing
                            + "（带 sub-agents 的 agent 不能作为工作流的子节点，必须先定义工作流）");
        }

        LlmAgent.Builder builder = LlmAgent.builder()
                .name(agentConfig.getName())
                .description(agentConfig.getDescription())
                .model(new MySpringAI(routerChatModel))
                .instruction(agentConfig.getInstruction())
                .outputKey(agentConfig.getOutputKey())
                .subAgents(subAgents);

        // 只有一个子智能体时，兜底才能确定「该转给谁」。多子智能体属于更复杂的路由，
        // 交给模型自主决策，不做猜测性强制转交（宁可这一轮少画一张图，也不能转错）。
        if (subAgentNames.size() == 1) {
            builder.afterModelCallback(new RouterGuard(subAgentNames.get(0)));
        }

        List<BaseTool> tools = convertTools(dynamicContext.getToolCallbacks());
        if (!tools.isEmpty()) {
            builder.tools(tools);
        }

        return builder.build();
    }

    /**
     * Spring AI 的 ToolCallback（MCP / 技能）转成 ADK 工具。
     *
     * <p>转换后由 ADK 负责声明与执行，执行时能拿到真实的 ToolContext，
     * 与 Spring AI 内部执行的效果一致，但不会抢走 {@code transfer_to_agent}。</p>
     */
    private List<BaseTool> convertTools(List<ToolCallback> toolCallbacks) {
        if (toolCallbacks == null || toolCallbacks.isEmpty()) {
            return List.of();
        }
        try {
            return new ToolConverter().convertToAdkTools(toolCallbacks);
        } catch (Exception e) {
            // 工具声明转换失败不应该阻断整轮装配；入口智能体仍可完成问答与路由
            log.warn("入口智能体工具转换失败，本轮仅保留路由能力", e);
            return List.of();
        }
    }

    @Override
    public StrategyHandler<ArmoryCommandEntity, DefaultArmoryFactory.DynamicContext, AiAgentRegisterVO> get(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        return runnerNode;
    }

}
