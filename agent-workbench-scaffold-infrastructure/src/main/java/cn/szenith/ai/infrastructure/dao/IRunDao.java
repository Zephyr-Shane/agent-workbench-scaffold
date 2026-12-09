package cn.szenith.ai.infrastructure.dao;

import cn.szenith.ai.infrastructure.dao.po.RunPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface IRunDao {

    @Insert("INSERT INTO run (id, turn_id, workspace_id, runtime, runtime_session_id, status, error_code, last_seq, started_at, ended_at) " +
            "VALUES (#{id}, #{turnId}, #{workspaceId}, #{runtime}, #{runtimeSessionId}, #{status}, #{errorCode}, #{lastSeq}, #{startedAt}, #{endedAt})")
    int insert(RunPO po);

    @Select("SELECT * FROM run WHERE workspace_id = #{workspaceId} AND id = #{id}")
    RunPO findById(@Param("workspaceId") String workspaceId, @Param("id") String id);

    /**
     * 原子自增 seq；行锁由数据库保证。调用方需在同一事务内读取 last_seq。
     */
    @Update("UPDATE run SET last_seq = last_seq + 1 WHERE workspace_id = #{workspaceId} AND id = #{id}")
    int incrementSeq(@Param("workspaceId") String workspaceId, @Param("id") String id);

    @Select("SELECT last_seq FROM run WHERE workspace_id = #{workspaceId} AND id = #{id}")
    Long currentSeq(@Param("workspaceId") String workspaceId, @Param("id") String id);

    @Update("UPDATE run SET status = #{status}, error_code = #{errorCode}, ended_at = #{endedAt} " +
            "WHERE workspace_id = #{workspaceId} AND id = #{id}")
    int updateStatus(@Param("workspaceId") String workspaceId, @Param("id") String id,
                     @Param("status") String status, @Param("errorCode") String errorCode,
                     @Param("endedAt") long endedAt);

    @Update("UPDATE run SET status = 'CANCELLED', ended_at = #{endedAt} " +
            "WHERE workspace_id = #{workspaceId} AND id = #{id} AND status = 'RUNNING'")
    int cancelIfRunning(@Param("workspaceId") String workspaceId, @Param("id") String id,
                        @Param("endedAt") long endedAt);

    /**
     * 抢占启动权：只有 start_claimed_at 为 NULL 或已过期（进程崩溃残留）的 RUNNING run 能被抢到。
     * 返回 1 表示本次请求获得执行权，返回 0 表示已有其它请求在执行。
     */
    @Update("UPDATE run SET start_claimed_at = #{now} " +
            "WHERE workspace_id = #{workspaceId} AND id = #{id} AND status = 'RUNNING' " +
            "AND (start_claimed_at IS NULL OR start_claimed_at < #{staleBefore})")
    int claimStart(@Param("workspaceId") String workspaceId, @Param("id") String id,
                   @Param("now") long now, @Param("staleBefore") long staleBefore);

    @Update("UPDATE run SET start_claimed_at = NULL " +
            "WHERE workspace_id = #{workspaceId} AND id = #{id} AND status = 'RUNNING'")
    int releaseStart(@Param("workspaceId") String workspaceId, @Param("id") String id);

    /**
     * 会话下所有 run（按 turn 关联），用于批量投影成本/延迟指标。
     */
    @Select("SELECT r.* FROM run r JOIN turn t ON t.id = r.turn_id AND t.workspace_id = r.workspace_id " +
            "WHERE r.workspace_id = #{workspaceId} AND t.conversation_id = #{conversationId} " +
            "ORDER BY r.started_at DESC, t.seq DESC")
    List<RunPO> listByConversation(@Param("workspaceId") String workspaceId,
                                   @Param("conversationId") String conversationId);

    /** 会话下所有 run id，用于删除会话时级联清理事件日志 */
    @Select("SELECT r.id FROM run r JOIN turn t ON t.id = r.turn_id AND t.workspace_id = r.workspace_id " +
            "WHERE r.workspace_id = #{workspaceId} AND t.conversation_id = #{conversationId}")
    List<String> listIdsByConversation(@Param("workspaceId") String workspaceId,
                                       @Param("conversationId") String conversationId);

    @Delete("DELETE FROM run WHERE workspace_id = #{workspaceId} AND turn_id IN " +
            "(SELECT id FROM turn WHERE workspace_id = #{workspaceId} AND conversation_id = #{conversationId})")
    int deleteByConversation(@Param("workspaceId") String workspaceId,
                             @Param("conversationId") String conversationId);
}
