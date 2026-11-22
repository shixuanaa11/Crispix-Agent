package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.MessageSkill;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * Skill 消息载荷 Mapper。
 * <p>基础 CRUD（含 {@code insert}）由 {@link BaseMapper} 提供。
 */
public interface MessageSkillMapper extends BaseMapper<MessageSkill> {

    /** 查询某消息段下所有 skill 操作记录（按时间升序）。 */
    @Select("SELECT * FROM message_skill WHERE session_id = #{sessionId} AND isDelete = 0 ORDER BY id ASC")
    List<MessageSkill> selectBySessionId(@Param("sessionId") String sessionId);

    /** 查询某消息段内被深读（activated）的 skill。 */
    @Select("SELECT * FROM message_skill WHERE session_id = #{sessionId} AND action = 'activated' AND isDelete = 0")
    List<MessageSkill> selectActivatedBySessionId(@Param("sessionId") String sessionId);
}
