package cn.szenith.ai.domain.packs.drawio.eval;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoutingEvalTest {

    @Test
    void allRecordedRouterOutputsAreClassifiedCorrectly() {
        RoutingEval.Result result = RoutingEval.run(RoutingEval.load());

        assertTrue(result.total() >= 28, "路由评测集至少覆盖 28 条（绘图 + 问答）");
        assertEquals(1.0d, result.accuracy(), result.report());
    }

    @Test
    void explicitTransferIsDraw() {
        assertEquals(RoutingEval.Route.DRAW,
                RoutingEval.classify("{\"functionCall\":{\"name\":\"transfer_to_agent\"}}"));
    }

    @Test
    void plainAnswerIsNotDraw() {
        assertEquals(RoutingEval.Route.ANSWER,
                RoutingEval.classify("流程图用菱形表示判断。"));
    }
}
