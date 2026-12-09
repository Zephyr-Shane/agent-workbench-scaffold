package cn.szenith.ai.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 租户
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkspacePO {

    private String id;
    private String name;
    private String ownerId;
    private String plan;
    private Long createdAt;
}
