package com.yuezheng.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yuezheng.entity.EssayVersion;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

public interface EssayVersionMapper extends BaseMapper<EssayVersion> {
    /** 读出来并锁住这一行，同一篇的操作一个一个来。要在事务里用。 */
    @Select("SELECT * FROM essay_version WHERE id = #{id} FOR UPDATE")
    EssayVersion lock(long id);

    @Select("SELECT id FROM essay_version WHERE status = 'queued' ORDER BY id LIMIT 1")
    Long nextQueued();

    @Update("UPDATE essay_version SET status = 'running', message = NULL WHERE id = #{id} AND status = 'queued'")
    int claim(long id);

    /** 上次没评完就关掉的，重新排队。 */
    @Update("UPDATE essay_version SET status = 'queued' WHERE status = 'running'")
    int requeue();

    /** 每个学生在这些作业里最新一版的进度，SQL 在 EssayVersionMapper.xml。 */
    List<Progress> latest(@Param("assignments") Collection<Long> assignments, @Param("student") Long student);

    /** 老师在同一道题上，对疑似偏题的作文最后怎么定的，最近的在前。 */
    List<PastCall> pastCalls(@Param("topic") long topic, @Param("teacher") long teacher, @Param("except") long except);

    record Progress(Long assignmentId, Long studentId, String student, Long versionId, Integer n, String title, String status,
                    String draftStatus, String flags, Integer finalScore, String outcome, Boolean everPublished) {
    }

    record PastCall(String content, Integer score) {
    }
}
