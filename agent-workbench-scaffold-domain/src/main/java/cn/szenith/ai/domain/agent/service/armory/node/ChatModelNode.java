package cn.szenith.ai.domain.agent.service.armory.node;

import cn.szenith.ai.domain.agent.model.entity.ArmoryCommandEntity;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentConfigTableVO;
import cn.szenith.ai.domain.agent.model.valobj.AiAgentRegisterVO;
import cn.szenith.ai.domain.agent.service.armory.AbstractArmorySupport;
import cn.szenith.ai.domain.agent.service.armory.factory.DefaultArmoryFactory;
import cn.szenith.ai.domain.agent.service.armory.matter.mcp.client.TooMcpCreateService;
import cn.szenith.ai.domain.agent.service.armory.matter.mcp.client.factory.DefaultMcpClientFactory;
import cn.szenith.ai.domain.agent.service.armory.matter.patch.SafeToolCallingManager;
import cn.szenith.ai.domain.agent.service.armory.matter.patch.SafeToolExecutionEligibilityPredicate;
import cn.szenith.ai.domain.agent.service.armory.matter.skills.ToolSkillsCreateService;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class ChatModelNode extends AbstractArmorySupport {

    @Resource
    private AgentNode agentNode;

    @Resource
    private DefaultMcpClientFactory defaultMcpClientFactory;

    @Resource
    private ToolSkillsCreateService toolSkillsCreateService;

    @Override
    protected AiAgentRegisterVO doApply(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        log.info("Ai Agent 装配操作 - ChatModelNode");

        // 获取上下文对象
        OpenAiApi openAiApi = dynamicContext.getOpenAiApi();

        // 获取配置对象
        AiAgentConfigTableVO aiAgentConfigTableVO = requestParameter.getAiAgentConfigTableVO();
        AiAgentConfigTableVO.Module.ChatModel chatModelConfig = aiAgentConfigTableVO.getModule().getChatModel();
        List<AiAgentConfigTableVO.Module.ChatModel.ToolMcp> toolMcpList = chatModelConfig.getToolMcpList();
        List<AiAgentConfigTableVO.Module.ChatModel.ToolSkills> toolSkillsList = chatModelConfig.getToolSkillsList();

        // 构建mcp服务（工厂）
        List<ToolCallback> toolCallbackList = new ArrayList<>();

        if (null != toolMcpList && !toolMcpList.isEmpty()) {
            for (AiAgentConfigTableVO.Module.ChatModel.ToolMcp toolMcp : toolMcpList) {
                try {
                    TooMcpCreateService tooMcpCreateService = defaultMcpClientFactory.getTooMcpCreateService(toolMcp);
                    ToolCallback[] toolCallbacks = tooMcpCreateService.buildToolCallback(toolMcp);
                    toolCallbackList.addAll(List.of(toolCallbacks));
                } catch (Exception e) {
                    // 单个 MCP 服务不可用（网络/超时/鉴权）时降级跳过，不阻断智能体装配
                    log.error("MCP 工具装配失败，已跳过: {}", toolMcp, e);
                }
            }
        }

        // 构建skills服务
        if (null != toolSkillsList && !toolSkillsList.isEmpty()) {
            for (AiAgentConfigTableVO.Module.ChatModel.ToolSkills toolSkills : toolSkillsList) {
                ToolCallback[] toolCallbacks = toolSkillsCreateService.buildToolCallback(toolSkills);
                toolCallbackList.addAll(List.of(toolCallbacks));
            }
        }

        // 构建对话模型
        // 兼容部分 OpenAI 兼容网关：流式 tool_call 的 function.name 可能为空，
        // Spring AI 默认判定器仍会进入工具执行并抛 NPE（表现为整轮对话卡死）。
        // 用 Safe* 包装：只有存在合法 tool_call 才执行工具，执行前再剔除脏调用，
        // 既保留 MCP 工具能力，又不会因一条畸形数据让整轮失败。
        ChatModel chatModel = OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(OpenAiChatOptions.builder()
                        .model(chatModelConfig.getModel())
                        .toolCallbacks(toolCallbackList)
                        // 让网关在流式响应的最后一个分片里带上 usage（OpenAI 的
                        // stream_options.include_usage）。不开这个开关，流式请求永远拿不到
                        // prompt_tokens，前端上下文占比只能靠字符数估算——这正是「为什么是估算」的根因。
                        .streamUsage(true)
                        .build())
                .toolCallingManager(new SafeToolCallingManager())
                .toolExecutionEligibilityPredicate(new SafeToolExecutionEligibilityPredicate())
                .build();

        // 分诊智能体专用模型：关闭 Spring AI 的内部工具执行，把工具执行权交回 ADK。
        //
        // 现状：MCP / 技能工具是挂在 Spring AI 模型上的 ToolCallback，由 Spring AI 自己
        // 执行并二次请求模型（ADK 只能拿到最终文本）。这在普通流水线里能跑，但 ADK 的
        // transfer_to_agent 必须是「ADK 工具」——它要在 ToolContext.eventActions() 上
        // 写入转移动作，Spring AI 侧执行时拿不到 InvocationContext，必然失败。
        //
        // 因此入口智能体改用这个模型：默认不挂 toolCallbacks，由 AgentNode/RootAgentNode
        // 把工具转成 ADK 工具挂到 LlmAgent 上，ADK 负责声明与执行。
        ChatModel routerChatModel = OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(OpenAiChatOptions.builder()
                        .model(chatModelConfig.getModel())
                        .streamUsage(true)
                        .internalToolExecutionEnabled(false)
                        .build())
                .toolCallingManager(new SafeToolCallingManager())
                .toolExecutionEligibilityPredicate(new SafeToolExecutionEligibilityPredicate())
                .build();

        dynamicContext.setChatModel(chatModel);
        dynamicContext.setRouterChatModel(routerChatModel);
        dynamicContext.setToolCallbacks(toolCallbackList);

        return router(requestParameter, dynamicContext);
    }

    @Override
    public StrategyHandler<ArmoryCommandEntity, DefaultArmoryFactory.DynamicContext, AiAgentRegisterVO> get(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        return agentNode;
    }

}
