package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.AgentEventPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IAgentEventDao {

    @Insert("INSERT INTO agent_event (run_id, workspace_id, seq, type, payload_json, created_at) " +
            "VALUES (#{runId}, #{workspaceId}, #{seq}, #{type}, #{payloadJson}, #{createdAt})")
    int insert(AgentEventPO po);

    @Select("SELECT * FROM agent_event WHERE workspace_id = #{workspaceId} AND run_id = #{runId} " +
            "AND seq >= #{fromSeq} ORDER BY seq ASC LIMIT #{limit}")
    List<AgentEventPO> readFromSeq(@Param("workspaceId") String workspaceId,
                                   @Param("runId") String runId,
                                   @Param("fromSeq") long fromSeq,
                                   @Param("limit") int limit);

    @Delete("DELETE FROM agent_event WHERE workspace_id = #{workspaceId} AND run_id IN " +
            "(<script><foreach collection='runIds' item='id' separator=','>#{id}</foreach></script>)")
    int deleteByRunIds(@Param("workspaceId") String workspaceId, @Param("runIds") List<String> runIds);
}
