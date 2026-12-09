package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.PlatformAssetPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IPlatformAssetDao {

    @Select("SELECT * FROM platform_asset WHERE user_id = #{userId} AND session_key = #{sessionKey} " +
            "ORDER BY id DESC LIMIT 50")
    List<PlatformAssetPO> listBySession(@Param("userId") String userId, @Param("sessionKey") String sessionKey);

    @Insert("INSERT INTO platform_asset (session_key, user_id, agent_type, asset_type, summary, content, created_at) " +
            "VALUES (#{sessionKey}, #{userId}, #{agentType}, #{assetType}, #{summary}, #{content}, #{createdAt})")
    @org.apache.ibatis.annotations.Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(PlatformAssetPO po);

    @Select("SELECT COUNT(*) FROM platform_asset WHERE session_key = #{sessionKey}")
    long countBySession(@Param("sessionKey") String sessionKey);

    /** 删除某会话最旧的 n 条快照（数量上限治理用） */
    @Delete("DELETE FROM platform_asset WHERE session_key = #{sessionKey} AND id IN " +
            "(SELECT id FROM (SELECT id FROM platform_asset WHERE session_key = #{sessionKey} ORDER BY id ASC LIMIT #{limit}) t)")
    int deleteOldest(@Param("sessionKey") String sessionKey, @Param("limit") int limit);

    /** 会话删除时级联清理快照 */
    @Delete("DELETE FROM platform_asset WHERE session_key = #{sessionKey}")
    int deleteBySessionKey(@Param("sessionKey") String sessionKey);

}
