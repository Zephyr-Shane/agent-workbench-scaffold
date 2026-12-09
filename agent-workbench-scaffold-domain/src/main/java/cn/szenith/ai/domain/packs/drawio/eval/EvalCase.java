package cn.szenith.ai.domain.packs.drawio.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 一条 DrawIO 评测用例。
 *
 * <p>{@code modelOutput} 是「已经录下来的模型原始输出」（语义 JSON 逐行），
 * 评测的是平台侧管线（解析 / 校验 / 布局 / XML），不依赖网络与模型。
 * 需要评模型质量时，用 live 模式重新录制这份输出。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class EvalCase {

    private String id;
    /** flowchart / uml / sequence / architecture */
    private String category;
    private String prompt;
    /** 录制的模型输出（逐行语义 JSON） */
    private String modelOutput;
    /** 期望最少节点数；null 表示不校验 */
    private Integer minNodes;
    /** 期望最少连线数 */
    private Integer minEdges;
    /** 期望必带的标签（用于验证没有丢关键信息） */
    @Builder.Default
    private List<String> requiredLabels = new ArrayList<>();
}
