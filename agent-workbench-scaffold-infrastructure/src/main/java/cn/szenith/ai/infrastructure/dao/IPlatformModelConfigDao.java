package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.PlatformModelConfigPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface IPlatformModelConfigDao {

    @Select("SELECT * FROM platform_model_config WHERE user_id = #{userId}")
    List<PlatformModelConfigPO> listByUser(@Param("userId") String userId);

    @Insert("INSERT INTO platform_model_config (user_id, config_key, name, base_url, api_key, completions_path, model, enabled, selected) " +
            "VALUES (#{userId}, #{configKey}, #{name}, #{baseUrl}, #{apiKey}, #{completionsPath}, #{model}, #{enabled}, #{selected}) " +
            "ON DUPLICATE KEY UPDATE " +
            "name = VALUES(name), base_url = VALUES(base_url), api_key = VALUES(api_key), " +
            "completions_path = VALUES(completions_path), model = VALUES(model), " +
            "enabled = VALUES(enabled), selected = VALUES(selected)")
    int upsert(PlatformModelConfigPO po);

    @Delete("DELETE FROM platform_model_config WHERE user_id = #{userId} AND config_key = #{configKey}")
    int deleteByConfigKey(@Param("userId") String userId, @Param("configKey") String configKey);

}
