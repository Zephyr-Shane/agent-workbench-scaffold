package cn.szenith.ai.domain.agent.service.armory.node.workflow;

import cn.szenith.ai.domain.agent.model.entity.ArmoryCommandEntity;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentConfigTableVO;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentRegisterVO;
import cn.szenith.ai.domain.agent.model.valobj.enums.AgentTypeEnum;
import cn.szenith.ai.domain.agent.service.armory.AbstractArmorySupport;
import cn.szenith.ai.domain.agent.service.armory.factory.DefaultArmoryFactory;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.google.adk.agents.BaseAgent;
import com.google.adk.agents.ParallelAgent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service("parallelAgentNode")
public class ParallelAgentNode extends AbstractArmorySupport {

    @Override
    protected AiAgentRegisterVO doApply(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        log.info("Ai Agent 装配操作 - ParallelAgentNode");

        AiAgentConfigTableVO.Module.AgentWorkflow currentAgentWorkflow = dynamicContext.getCurrentAgentWorkflow();

        List<String> subAgentNames = currentAgentWorkflow.getSubAgents();
        List<BaseAgent> subAgents = dynamicContext.queryAgentList(subAgentNames);

        // ADK 1.14.0 起 ParallelAgent 校验拒绝重名子智能体（含同一实例重复传入）；
        // 对重复去重兜底，避免历史示例配置（同一 agent 写两份）导致装配失败
        List<BaseAgent> deduplicated = new ArrayList<>();
        for (BaseAgent subAgent : subAgents) {
            boolean duplicated = deduplicated.stream().anyMatch(a -> a.name().equals(subAgent.name()));
            if (duplicated) {
                log.warn("ParallelAgent 子智能体重名已去重 name:{} parent:{}", subAgent.name(), currentAgentWorkflow.getName());
                continue;
            }
            deduplicated.add(subAgent);
        }

        ParallelAgent parallelAgent =
                ParallelAgent.builder()
                        .name(currentAgentWorkflow.getName())
                        .description(currentAgentWorkflow.getDescription())
                        .subAgents(deduplicated)
                        .build();

        dynamicContext.getAgentGroup().put(currentAgentWorkflow.getName(), parallelAgent);

        return router(requestParameter, dynamicContext);
    }

    @Override
    public StrategyHandler<ArmoryCommandEntity, DefaultArmoryFactory.DynamicContext, AiAgentRegisterVO> get(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        return getBean("agentWorkflowNode");
    }
}
