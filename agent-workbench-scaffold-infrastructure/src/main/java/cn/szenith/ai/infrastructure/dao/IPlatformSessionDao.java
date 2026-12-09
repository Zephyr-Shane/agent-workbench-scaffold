package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.PlatformSessionPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IPlatformSessionDao {

    @Select("SELECT * FROM platform_session WHERE user_id = #{userId} AND agent_type = #{agentType} ORDER BY last_modified DESC")
    List<PlatformSessionPO> listByUserAndType(@Param("userId") String userId, @Param("agentType") String agentType);

    @Select("SELECT * FROM platform_session WHERE user_id = #{userId} AND agent_type = #{agentType} " +
            "AND backend_session_id = #{backendSessionId} AND session_key != #{sessionKey} " +
            "ORDER BY last_modified DESC LIMIT 1")
    PlatformSessionPO findByBackendSessionId(@Param("userId") String userId, @Param("agentType") String agentType,
                                             @Param("backendSessionId") String backendSessionId,
                                             @Param("sessionKey") String sessionKey);

    @Insert("INSERT INTO platform_session (session_key, user_id, user_type, agent_type, agent_id, backend_session_id, title, messages_json, drawio_xml, manual_edited_at, ppt_json, last_modified) " +
            "VALUES (#{sessionKey}, #{userId}, #{userType}, #{agentType}, #{agentId}, #{backendSessionId}, #{title}, #{messagesJson}, #{drawioXml}, #{manualEditedAt}, #{pptJson}, #{lastModified}) " +
            "ON DUPLICATE KEY UPDATE " +
            "user_type = VALUES(user_type), agent_type = VALUES(agent_type), agent_id = VALUES(agent_id), " +
            "backend_session_id = VALUES(backend_session_id), title = VALUES(title), messages_json = VALUES(messages_json), " +
            "drawio_xml = VALUES(drawio_xml), manual_edited_at = VALUES(manual_edited_at), ppt_json = VALUES(ppt_json), last_modified = VALUES(last_modified)")
    int upsert(PlatformSessionPO po);

    @Delete("DELETE FROM platform_session WHERE session_key = #{sessionKey} AND user_id = #{userId}")
    int deleteBySessionKey(@Param("sessionKey") String sessionKey, @Param("userId") String userId);

    @Select("SELECT COUNT(*) FROM platform_session WHERE session_key = #{sessionKey} AND user_id = #{userId}")
    int countBySessionKeyAndUser(@Param("sessionKey") String sessionKey, @Param("userId") String userId);

    @Select("SELECT COUNT(*) FROM platform_session WHERE session_key = #{sessionKey}")
    int countBySessionKey(@Param("sessionKey") String sessionKey);

}
