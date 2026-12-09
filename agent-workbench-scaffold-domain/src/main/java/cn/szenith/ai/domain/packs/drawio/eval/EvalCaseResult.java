package cn.szenith.ai.domain.packs.drawio.eval;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 单条评测结果。
 */
@Data
@Builder
public class EvalCaseResult {

    private String id;
    private String category;
    private boolean ok;
    private List<String> failures;
    private int nodeCount;
    private int edgeCount;
    /** 节点重叠率（0~1） */
    private double overlapRatio;
    private long elapsedMs;
    private int xmlSize;
}
