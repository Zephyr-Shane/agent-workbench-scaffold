package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.AdkSessionPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface IAdkSessionDao {

    @Select("SELECT * FROM adk_sessions WHERE id = #{id} AND app_name = #{appName} AND user_id = #{userId}")
    AdkSessionPO findById(@Param("id") String id, @Param("appName") String appName, @Param("userId") String userId);

    @Select("SELECT * FROM adk_sessions WHERE app_name = #{appName} AND user_id = #{userId} ORDER BY last_update_time DESC")
    List<AdkSessionPO> listByAppAndUser(@Param("appName") String appName, @Param("userId") String userId);

    @Insert("INSERT INTO adk_sessions (id, app_name, user_id, state_json, created_at, last_update_time) " +
            "VALUES (#{id}, #{appName}, #{userId}, #{stateJson}, #{createdAt}, #{lastUpdateTime}) " +
            "ON DUPLICATE KEY UPDATE " +
            "state_json = VALUES(state_json), last_update_time = VALUES(last_update_time)")
    int upsert(AdkSessionPO po);

    @Update("UPDATE adk_sessions SET last_update_time = #{lastUpdateTime} WHERE id = #{id}")
    int updateLastUpdateTime(@Param("id") String id, @Param("lastUpdateTime") Long lastUpdateTime);

    @Delete("DELETE FROM adk_sessions WHERE id = #{id} AND app_name = #{appName} AND user_id = #{userId}")
    int deleteById(@Param("id") String id, @Param("appName") String appName, @Param("userId") String userId);

}
