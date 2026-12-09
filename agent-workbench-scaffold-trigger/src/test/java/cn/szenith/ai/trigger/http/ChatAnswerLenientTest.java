package cn.szenith.ai.trigger.http;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归：第五轮用户反馈——长回答被 800 字符截断成非法 JSON，补发回答失败，
 * 前端显示「未收到有效响应」。extractChatAnswerLenient 必须容错提取。
 */
class ChatAnswerLenientTest {

    private String invoke(String text) throws Exception {
        AgentServiceController controller = new AgentServiceController();
        Method method = AgentServiceController.class.getDeclaredMethod("extractChatAnswerLenient", String.class);
        method.setAccessible(true);
        return (String) method.invoke(controller, text);
    }

    @Test
    void strictJsonAnswerExtracted() throws Exception {
        String text = "{\"type\": \"chat\", \"content\": \"电商是电子商务的简称。\"}";
        assertEquals("电商是电子商务的简称。", invoke(text));
    }

    @Test
    void truncatedJsonStillExtracted() throws Exception {
        // 模拟日志中的真实场景：长回答被截断，JSON 没有闭合引号和大括号
        String text = "{\"type\": \"chat\", \"content\": \"我并没有看到您之前提供过具体的电商购物流程图或设计稿，" +
                "所以无法针对某个特定的“设计”进行解释。不过，我可以为您解释其背后的逻辑。\\n\\n1.  **遵循用户自然行为路径**：" +
                "流程的起点“商品浏览”模拟了用户从进入平台到发现心仪商品的最自然行为。";
        String result = invoke(text);
        assertTrue(result != null && result.startsWith("我并没有看到您之前提供过"), "截断 JSON 也应提取出正文，实际: " + result);
        assertTrue(result.contains("遵循用户自然行为路径"), "截断处之前的完整内容应保留");
    }

    @Test
    void unescapedChineseQuotesExtracted() throws Exception {
        // 模型在 content 里直接写中文引号（合法中文、非法 JSON 转义场景之一）
        String text = "{\"type\": \"user\", \"content\": \"请补充关于“支付”环节的具体信息}";
        String result = invoke(text);
        assertTrue(result != null && result.contains("请补充关于“支付”环节"), "实际: " + result);
    }

    @Test
    void internalAnalysisNotSent() throws Exception {
        // 内部绘图需求分析（纯文本，无 type 标记）不补发
        assertNull(invoke("用户想要一个购物流程图，包含浏览、下单、支付等环节。"));
    }

    @Test
    void reviewerChatJsonFoundEvenWhenAnalystPlain() throws Exception {
        // 回归 2026-12-07：知识问答「你知道 Springcloud 吗？」——模型没遵守输出契约，
        // analyst 输出纯文本回答、reviewer 才包 chat JSON。旧逻辑只收集 analyst，
        // extractChatAnswerLenient(analyst 纯文本) 返回 null，整轮回答丢失。
        // 新逻辑从后往前收集每个 agent：这里验证 reviewer 的 chat JSON 能被提取。
        String analystPlain = "知道。Spring Cloud 是基于 Spring Boot 的一套微服务/分布式系统解决方案集合。";
        String reviewerJson = "{\"type\":\"chat\",\"content\":\"知道。Spring Cloud 是基于 Spring Boot 的一套微服务/分布式系统解决方案集合，不是单个框架。\"}";
        assertNull(invoke(analystPlain), "analyst 纯文本不应补发（无 type 标记）");
        assertEquals("知道。Spring Cloud 是基于 Spring Boot 的一套微服务/分布式系统解决方案集合，不是单个框架。",
                invoke(reviewerJson), "reviewer 的 chat JSON 应提取出正文");
    }

    @Test
    void diagramJsonNotSent() throws Exception {
        // node/edge 语义图不是回答，不补发
        assertNull(invoke("{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\"}\n{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"3\"}"));
    }

    @Test
    void blankInputNull() throws Exception {
        assertNull(invoke(""));
        assertNull(invoke("   "));
    }
}
