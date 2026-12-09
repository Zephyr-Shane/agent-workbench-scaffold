package cn.szenith.ai.trigger.runtime;

import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import cn.szenith.ai.infrastructure.adapter.runtime.adk.AdkEventTranslator;
import com.google.adk.events.Event;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.Part;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdkEventTranslatorTest {

    private final AdkEventTranslator translator = new AdkEventTranslator();

    @Test
    void translatesTextDelta() {
        Event event = Event.builder()
                .author("agent_drawer")
                .partial(true)
                .content(Content.builder()
                        .role("model")
                        .parts(Part.builder().text("{\"type\":\"node\"}").build())
                        .build())
                .build();

        List<RuntimeEvent> events = translator.translate(event);

        assertEquals(1, events.size());
        assertEquals(KernelStatus.EVENT_TEXT_DELTA, events.get(0).getType());
        assertEquals("{\"type\":\"node\"}", events.get(0).getPayload().get("content"));
        assertEquals(true, events.get(0).getPayload().get("partial"));
        assertEquals("agent_drawer", events.get(0).getPayload().get("author"));
    }

    @Test
    void translatesFunctionCall() {
        Event event = Event.builder()
                .author("agent_analyst")
                .content(Content.builder()
                        .role("model")
                        .parts(Part.builder()
                                .functionCall(FunctionCall.builder()
                                        .id("call-1")
                                        .name("baidu_search")
                                        .args(java.util.Map.of("q", "drawio"))
                                        .build())
                                .build())
                        .build())
                .build();

        List<RuntimeEvent> events = translator.translate(event);

        assertEquals(1, events.size());
        assertEquals(KernelStatus.EVENT_TOOL_CALL, events.get(0).getType());
        assertEquals("baidu_search", events.get(0).getPayload().get("name"));
        assertEquals("call-1", events.get(0).getPayload().get("id"));
    }

    @Test
    void translatesErrorMessage() {
        Event event = Event.builder()
                .author("agent_drawer")
                .errorMessage("model timeout")
                .build();

        List<RuntimeEvent> events = translator.translate(event);

        assertTrue(events.stream().anyMatch(e -> KernelStatus.EVENT_RUNTIME_ERROR.equals(e.getType())));
    }

    @Test
    void ignoresEmptyEvent() {
        assertTrue(translator.translate(null).isEmpty());
        assertTrue(translator.translate(Event.builder().author("a").build()).isEmpty());
    }
}
