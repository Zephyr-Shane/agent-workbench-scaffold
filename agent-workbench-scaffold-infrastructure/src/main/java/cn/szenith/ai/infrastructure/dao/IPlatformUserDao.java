package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.PlatformUserPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface IPlatformUserDao {

    @Select("SELECT * FROM platform_user WHERE username = #{username}")
    PlatformUserPO findByUsername(@Param("username") String username);

}
