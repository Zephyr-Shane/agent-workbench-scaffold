package cn.szenith.ai.domain.platform.runtime;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 运行时事件。平台负责分配 seq、落库与广播。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RuntimeEvent {

    private String type;
    private Map<String, Object> payload;
}
