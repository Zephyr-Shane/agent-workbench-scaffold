package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.ArtifactPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IArtifactDao {

    @Insert("INSERT INTO artifact (id, workspace_id, conversation_id, turn_id, type, title, version, parent_artifact_id, " +
            "content_hash, blob_key, size, status, created_at) " +
            "VALUES (#{id}, #{workspaceId}, #{conversationId}, #{turnId}, #{type}, #{title}, #{version}, #{parentArtifactId}, " +
            "#{contentHash}, #{blobKey}, #{size}, #{status}, #{createdAt})")
    int insert(ArtifactPO po);

    @Select("SELECT * FROM artifact WHERE workspace_id = #{workspaceId} AND id = #{id}")
    ArtifactPO findById(@Param("workspaceId") String workspaceId, @Param("id") String id);

    @Select("SELECT * FROM artifact WHERE workspace_id = #{workspaceId} AND conversation_id = #{conversationId} " +
            "AND type = #{type} ORDER BY version DESC LIMIT 1")
    ArtifactPO findLatest(@Param("workspaceId") String workspaceId,
                          @Param("conversationId") String conversationId,
                          @Param("type") String type);

    @Select("SELECT * FROM artifact WHERE workspace_id = #{workspaceId} AND conversation_id = #{conversationId} " +
            "ORDER BY created_at DESC LIMIT #{limit}")
    List<ArtifactPO> listByConversation(@Param("workspaceId") String workspaceId,
                                        @Param("conversationId") String conversationId,
                                        @Param("limit") int limit);

    @Delete("DELETE FROM artifact WHERE workspace_id = #{workspaceId} AND conversation_id = #{conversationId}")
    int deleteByConversation(@Param("workspaceId") String workspaceId,
                             @Param("conversationId") String conversationId);
}
