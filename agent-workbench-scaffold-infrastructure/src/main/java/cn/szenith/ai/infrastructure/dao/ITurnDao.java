package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.TurnPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ITurnDao {

    @Insert("INSERT INTO turn (id, conversation_id, workspace_id, seq, user_input, attachments_json, status, started_at, ended_at) " +
            "VALUES (#{id}, #{conversationId}, #{workspaceId}, #{seq}, #{userInput}, #{attachmentsJson}, #{status}, #{startedAt}, #{endedAt})")
    int insert(TurnPO po);

    @Select("SELECT * FROM turn WHERE workspace_id = #{workspaceId} AND id = #{id}")
    TurnPO findById(@Param("workspaceId") String workspaceId, @Param("id") String id);

    @Select("SELECT COALESCE(MAX(seq), 0) + 1 FROM turn WHERE workspace_id = #{workspaceId} AND conversation_id = #{conversationId}")
    int nextSeq(@Param("workspaceId") String workspaceId, @Param("conversationId") String conversationId);

    @Select("SELECT * FROM turn WHERE workspace_id = #{workspaceId} AND conversation_id = #{conversationId} " +
            "AND seq < #{cursor} ORDER BY seq DESC LIMIT #{limit}")
    List<TurnPO> listByConversation(@Param("workspaceId") String workspaceId,
                                    @Param("conversationId") String conversationId,
                                    @Param("cursor") int cursor,
                                    @Param("limit") int limit);

    @Update("UPDATE turn SET status = #{status}, ended_at = #{endedAt} " +
            "WHERE workspace_id = #{workspaceId} AND id = #{id}")
    int updateStatus(@Param("workspaceId") String workspaceId, @Param("id") String id,
                     @Param("status") String status, @Param("endedAt") long endedAt);

    @Delete("DELETE FROM turn WHERE workspace_id = #{workspaceId} AND conversation_id = #{conversationId}")
    int deleteByConversation(@Param("workspaceId") String workspaceId,
                             @Param("conversationId") String conversationId);
}
