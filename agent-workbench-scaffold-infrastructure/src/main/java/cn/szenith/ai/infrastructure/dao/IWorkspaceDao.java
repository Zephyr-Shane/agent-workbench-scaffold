package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.WorkspacePO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface IWorkspaceDao {

    /**
     * 幂等插入租户。
     *
     * <p>不要用 {@code INSERT IGNORE}：它会把「列超长」等错误降级成 warning 并
     * 截断写入（MySQL 行为），造成 id 被截断的孤儿行，且下次仍查不到、反复重试。
     * 这里用 {@code ON DUPLICATE KEY UPDATE} 只吞掉主键冲突，其它错误照常抛出。</p>
     */
    @Insert("INSERT INTO workspace (id, name, owner_id, plan, created_at) " +
            "VALUES (#{id}, #{name}, #{ownerId}, #{plan}, #{createdAt}) " +
            "ON DUPLICATE KEY UPDATE id = id")
    int insertIfAbsent(WorkspacePO po);

    @Select("SELECT * FROM workspace WHERE id = #{id}")
    WorkspacePO findById(@Param("id") String id);
}
