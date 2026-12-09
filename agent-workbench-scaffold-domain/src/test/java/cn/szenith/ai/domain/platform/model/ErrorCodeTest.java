package cn.szenith.ai.domain.platform.model;

import cn.szenith.ai.domain.packs.drawio.validator.DiagramValidationException;
import cn.szenith.ai.domain.platform.runtime.RunBudgetExceededException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ErrorCodeTest {

    @Test
    void mapsBudgetExceededThroughCauseChain() {
        Exception wrapped = new RuntimeException("outer",
                new IllegalStateException("inner", new RunBudgetExceededException("maxEvents=5")));
        assertEquals(ErrorCode.BUDGET_EXCEEDED, ErrorCode.from(wrapped));
    }

    @Test
    void mapsKnownValidationCodes() {
        assertEquals(ErrorCode.EMPTY_GRAPH,
                ErrorCode.from(new DiagramValidationException("EMPTY_GRAPH", "空图")));
        assertEquals(ErrorCode.DANGLING_EDGE,
                ErrorCode.from(new DiagramValidationException("DANGLING_EDGE", "悬空")));
    }

    @Test
    void unknownValidationCodeFallsBackToRuntimeError() {
        assertEquals(ErrorCode.RUNTIME_ERROR,
                ErrorCode.from(new DiagramValidationException("SOMETHING_NEW", "新校验")));
    }

    @Test
    void plainExceptionFallsBackToRuntimeError() {
        assertEquals(ErrorCode.RUNTIME_ERROR, ErrorCode.from(new RuntimeException("boom")));
        assertEquals(ErrorCode.RUNTIME_ERROR, ErrorCode.from(null));
    }

    @Test
    void byCodeIsExactMatchOnly() {
        assertEquals(ErrorCode.BUDGET_EXCEEDED, ErrorCode.byCode("BUDGET_EXCEEDED"));
        assertNull(ErrorCode.byCode("budget_exceeded"));
        assertNull(ErrorCode.byCode(""));
        assertNull(ErrorCode.byCode(null));
    }

    @Test
    void everyCodeHasUserMessage() {
        for (ErrorCode code : ErrorCode.values()) {
            assertTrue(code.userMessage() != null && !code.userMessage().isBlank(),
                    code + " 缺少用户可读文案");
        }
    }
}
