package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.ConversationPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface IConversationDao {

    @Insert("INSERT INTO conversation (id, workspace_id, agent_id, title, status, last_turn_at, created_at, state_json) " +
            "VALUES (#{id}, #{workspaceId}, #{agentId}, #{title}, #{status}, #{lastTurnAt}, #{createdAt}, #{stateJson})")
    int insert(ConversationPO po);

    @Select("SELECT * FROM conversation WHERE workspace_id = #{workspaceId} AND id = #{id}")
    ConversationPO findById(@Param("workspaceId") String workspaceId, @Param("id") String id);

    @Select("SELECT * FROM conversation WHERE workspace_id = #{workspaceId} AND id = #{id} FOR UPDATE")
    ConversationPO findByIdForUpdate(@Param("workspaceId") String workspaceId, @Param("id") String id);

    @Select("SELECT * FROM conversation WHERE workspace_id = #{workspaceId} AND last_turn_at < #{cursor} " +
            "ORDER BY last_turn_at DESC LIMIT #{limit}")
    List<ConversationPO> listByWorkspace(@Param("workspaceId") String workspaceId,
                                         @Param("cursor") long cursor,
                                         @Param("limit") int limit);

    @Update("UPDATE conversation SET last_turn_at = #{lastTurnAt} " +
            "WHERE workspace_id = #{workspaceId} AND id = #{id}")
    int touch(@Param("workspaceId") String workspaceId, @Param("id") String id,
              @Param("lastTurnAt") long lastTurnAt);

    @Update("UPDATE conversation SET status = #{status} WHERE workspace_id = #{workspaceId} AND id = #{id}")
    int updateStatus(@Param("workspaceId") String workspaceId, @Param("id") String id,
                     @Param("status") String status);

    @Update("UPDATE conversation SET state_json = #{stateJson} " +
            "WHERE workspace_id = #{workspaceId} AND id = #{id}")
    int updateState(@Param("workspaceId") String workspaceId, @Param("id") String id,
                    @Param("stateJson") String stateJson);

    @Delete("DELETE FROM conversation WHERE workspace_id = #{workspaceId} AND id = #{id}")
    int delete(@Param("workspaceId") String workspaceId, @Param("id") String id);
}
