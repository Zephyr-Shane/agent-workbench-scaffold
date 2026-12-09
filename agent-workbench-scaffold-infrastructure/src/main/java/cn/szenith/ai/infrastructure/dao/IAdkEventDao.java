package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.AdkEventPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IAdkEventDao {

    @Select("SELECT * FROM adk_events WHERE session_id = #{sessionId} ORDER BY id ASC")
    List<AdkEventPO> listBySessionId(@Param("sessionId") String sessionId);

    @Insert("INSERT INTO adk_events (session_id, event_id, invocation_id, author, `timestamp`, event_json) " +
            "VALUES (#{sessionId}, #{eventId}, #{invocationId}, #{author}, #{timestamp}, #{eventJson}) " +
            "ON DUPLICATE KEY UPDATE event_json = VALUES(event_json)")
    int insert(AdkEventPO po);

    @Delete("DELETE FROM adk_events WHERE session_id = #{sessionId}")
    int deleteBySessionId(@Param("sessionId") String sessionId);

    @Select("SELECT COUNT(*) FROM adk_events WHERE session_id = #{sessionId}")
    long countBySessionId(@Param("sessionId") String sessionId);

}
