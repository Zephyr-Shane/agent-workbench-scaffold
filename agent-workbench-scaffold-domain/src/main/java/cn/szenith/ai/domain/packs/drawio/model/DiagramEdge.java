package cn.szenith.ai.domain.packs.drawio.model;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 语义图连线。
 */
@Data
@AllArgsConstructor
public class DiagramEdge {

    private final String id;
    private final String source;
    private final String target;
    private final String label;

    public String dedupKey() {
        return source + "->" + target + "#" + (label == null ? "" : label);
    }
}
