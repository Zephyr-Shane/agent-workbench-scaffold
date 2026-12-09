package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.models.LlmRequest;
import com.google.adk.tools.BaseTool;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionDeclaration;
import com.google.genai.types.FunctionResponse;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.Part;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归：ADK 1.14.0 的 Spring AI 适配层是编译在 Spring AI 2.0.x 上的。
 *
 * <p>它的 {@code MessageConverter} 会引用
 * {@code org.springframework.ai.model.tool.StructuredOutputChatOptions} 与
 * {@code org.springframework.ai.chat.messages.ToolResponseMessage$Builder}。
 * 如果工程仍然用 1.1.0-M3（缺这两个类），编译期完全正常，但运行期第一次模型调用
 * 就会抛 {@code NoClassDefFoundError}，表现为「一发起对话就 500」。</p>
 *
 * <p>这里直接走 {@link MyMessageConverter#toLlmPrompt} 的两条关键路径，把「依赖版本
 * 必须满足 ADK 的链接需求」固化成测试：</p>
 * <ul>
 *   <li>带 generation config + 模型默认 options：会进入
 *       {@code MessageConverter.applyGenerationConfig}，触发
 *       {@code StructuredOutputChatOptions} 的类解析；</li>
 *   <li>带 functionResponse 内容：会触发
 *       {@code ToolResponseMessage.builder()}，这是 transfer_to_agent 工具回传的必经路径。</li>
 * </ul>
 */
class AdkSpringAiLinkageTest {

    private final MyMessageConverter converter = new MyMessageConverter(new ObjectMapper());

    @Test
    void toLlmPrompt_appliesGenerationConfig_withoutLinkageError() {
        // 真实链路（MySpringAI）调用的是单参 toLlmPrompt：modelDefaultOptions 为 null，
        // 只有请求里带工具时才会进入 buildChatOptions 的 hasTools 分支并执行
        // applyGenerationConfig，从而触发 StructuredOutputChatOptions 的类解析。
        BaseTool echo = new BaseTool("echo", "echo") {
            @Override
            public Optional<FunctionDeclaration> declaration() {
                return Optional.of(FunctionDeclaration.builder()
                        .name("echo")
                        .description("echo")
                        .build());
            }
        };

        LlmRequest request = LlmRequest.builder()
                .model("test-model")
                .contents(List.of(Content.builder()
                        .role("user")
                        .parts(List.of(Part.builder().text("你好").build()))
                        .build()))
                .config(GenerateContentConfig.builder().temperature(0.2f).build())
                .tools(Map.of("echo", echo))
                .build();

        Prompt prompt = converter.toLlmPrompt(request);

        assertNotNull(prompt);
        assertEquals(0.2d, prompt.getOptions().getTemperature(), 0.0001d);
    }

    @Test
    void toLlmPrompt_convertsFunctionResponse_withoutLinkageError() {
        Content userText = Content.builder()
                .role("user")
                .parts(List.of(Part.builder().text("画一个登录流程图").build()))
                .build();
        // transfer_to_agent 执行后，ADK 会把工具结果作为 functionResponse 内容回传给模型。
        Content toolResponse = Content.builder()
                .role("user")
                .parts(List.of(Part.builder()
                        .functionResponse(FunctionResponse.builder()
                                .id("call-1")
                                .name("transfer_to_agent")
                                .response(Map.of("agent_name", "sequential_draw_process"))
                                .build())
                        .build()))
                .build();

        LlmRequest request = LlmRequest.builder()
                .model("test-model")
                .contents(List.of(userText, toolResponse))
                .build();

        Prompt prompt = converter.toLlmPrompt(request);

        assertNotNull(prompt);
        assertTrue(prompt.getInstructions().stream()
                        .anyMatch(message -> message instanceof ToolResponseMessage),
                "functionResponse 应被转换为 ToolResponseMessage");
    }

    /**
     * 护栏回归：本工程固定在 spring-ai 1.1.x，ADK 1.14 的结构化输出路径需要 2.0.1+。
     * 请求一旦带 responseSchema / responseJsonSchema，必须在转换前抛出可读异常，
     * 而不是等到 ADK 内部触发 {@code NoSuchMethodError: StructuredOutputChatOptions.builder()}。
     */
    @Test
    void toLlmPrompt_rejectsStructuredOutput_withActionableMessage() {
        LlmRequest request = LlmRequest.builder()
                .model("test-model")
                .contents(List.of(Content.builder()
                        .role("user")
                        .parts(List.of(Part.builder().text("输出 JSON").build()))
                        .build()))
                .config(GenerateContentConfig.builder()
                        .responseJsonSchema(Map.of("type", "object"))
                        .build())
                .build();

        UnsupportedOperationException error = assertThrows(
                UnsupportedOperationException.class,
                () -> converter.toLlmPrompt(request));

        assertTrue(error.getMessage().contains("spring-ai 2.0.1"),
                "异常信息应指明所需的 spring-ai 版本，实际为：" + error.getMessage());
    }

    /** 双参重载也必须被护栏覆盖（ADK 官方 SpringAI 走这条路径）。 */
    @Test
    void toLlmPrompt_withDefaultOptions_rejectsStructuredOutput() {
        LlmRequest request = LlmRequest.builder()
                .model("test-model")
                .contents(List.of(Content.builder()
                        .role("user")
                        .parts(List.of(Part.builder().text("输出 JSON").build()))
                        .build()))
                .config(GenerateContentConfig.builder()
                        .responseJsonSchema(Map.of("type", "object"))
                        .build())
                .build();

        assertThrows(
                UnsupportedOperationException.class,
                () -> converter.toLlmPrompt(request, null));
    }
}
