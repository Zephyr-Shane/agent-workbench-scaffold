package cn.szenith.ai.infrastructure.adapter.runtime.adk;

import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import com.google.adk.events.Event;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.FunctionResponse;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.google.genai.types.Part;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ADK Event → 平台 RuntimeEvent。只在适配器层出现 ADK 类型（INV-01）。
 */
public class AdkEventTranslator {

    public List<RuntimeEvent> translate(Event event) {
        List<RuntimeEvent> result = new ArrayList<>();
        if (event == null) {
            return result;
        }
        boolean partial = event.partial().orElse(false);

        event.content().ifPresent(content -> content.parts().ifPresent(parts -> {
            for (Part part : parts) {
                if (part.text().isPresent()) {
                    String text = part.text().get();
                    if (text == null || text.isEmpty()) {
                        continue;
                    }
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("content", text);
                    payload.put("partial", partial);
                    payload.put("author", event.author());
                    result.add(event(part.thought().orElse(false)
                            ? KernelStatus.EVENT_TEXT_THOUGHT
                            : KernelStatus.EVENT_TEXT_DELTA, payload));
                }
                part.functionCall().ifPresent(call -> result.add(call(event, call)));
                part.functionResponse().ifPresent(response -> result.add(response(event, response)));
            }
        }));

        if (event.actions() != null && !event.actions().stateDelta().isEmpty()) {
            result.add(event(KernelStatus.EVENT_STATE_DELTA, Map.of(
                    "keys", new ArrayList<>(event.actions().stateDelta().keySet()),
                    "author", event.author())));
        }
        if (event.actions() != null && event.actions().transferToAgent().isPresent()) {
            result.add(event(KernelStatus.EVENT_AGENT_TRANSFER, Map.of(
                    "to", event.actions().transferToAgent().get(),
                    "from", event.author())));
        }
        event.usageMetadata().ifPresent(usage -> result.add(event(KernelStatus.EVENT_USAGE, usage(usage))));
        if (event.errorMessage().isPresent() || event.errorCode().isPresent()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            event.errorCode().ifPresent(code -> payload.put("code", code.toString()));
            event.errorMessage().ifPresent(message -> payload.put("message", message));
            result.add(event(KernelStatus.EVENT_RUNTIME_ERROR, payload));
        }
        return result;
    }

    private RuntimeEvent call(Event event, FunctionCall call) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", call.id().orElse(""));
        payload.put("name", call.name().orElse(""));
        payload.put("args", call.args().orElse(Map.of()));
        payload.put("author", event.author());
        return event(KernelStatus.EVENT_TOOL_CALL, payload);
    }

    private RuntimeEvent response(Event event, FunctionResponse response) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", response.id().orElse(""));
        payload.put("name", response.name().orElse(""));
        payload.put("response", response.response().orElse(Map.of()));
        payload.put("author", event.author());
        return event(KernelStatus.EVENT_TOOL_RESULT, payload);
    }

    private Map<String, Object> usage(GenerateContentResponseUsageMetadata usage) {
        Map<String, Object> payload = new LinkedHashMap<>();
        usage.promptTokenCount().ifPresent(v -> payload.put("promptTokens", v));
        usage.candidatesTokenCount().ifPresent(v -> payload.put("candidatesTokens", v));
        usage.totalTokenCount().ifPresent(v -> payload.put("totalTokens", v));
        usage.thoughtsTokenCount().ifPresent(v -> payload.put("thoughtsTokens", v));
        return payload;
    }

    private RuntimeEvent event(String type, Map<String, Object> payload) {
        return RuntimeEvent.builder().type(type).payload(payload).build();
    }
}
