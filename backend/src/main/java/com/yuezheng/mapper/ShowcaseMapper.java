package com.yuezheng.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yuezheng.entity.Showcase;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

public interface ShowcaseMapper extends BaseMapper<Showcase> {
    /** 这个人所在的班里，学生同意公开的作文，新的在前。写的人离开这个班后就不再显示，因为他自己已经收不回了。 */
    @Select("""
            SELECT c.id, a.id AS assignment_id, e.student_id, t.name AS topic, a.due_at, v.title, v.content, c.note, c.decided_at,
                   CASE WHEN EXISTS (SELECT 1 FROM essay x WHERE x.assignment_id = a.id AND x.student_id = #{user}) THEN 1 ELSE 0 END AS handed
            FROM showcase c
            JOIN essay_version v ON v.id = c.version_id
            JOIN essay e ON e.id = v.essay_id
            JOIN assignment a ON a.id = e.assignment_id
            JOIN topic t ON t.id = a.topic_id
            JOIN clazz_member m ON m.clazz_id = a.clazz_id AND m.user_id = #{user}
            JOIN clazz_member w ON w.clazz_id = a.clazz_id AND w.user_id = e.student_id
            WHERE c.status = 'SHARED'
            ORDER BY c.decided_at DESC, c.id DESC""")
    List<Shared> shared(long user);

    @Select("""
            SELECT DISTINCT e.student_id
            FROM showcase c
            JOIN essay_version v ON v.id = c.version_id
            JOIN essay e ON e.id = v.essay_id
            WHERE c.status = 'SHARED' AND e.assignment_id = #{assignment}""")
    List<Long> studentsOf(long assignment);

    /** 老师想分享、在等我决定的作业。 */
    @Select("""
            SELECT DISTINCT e.assignment_id
            FROM showcase c
            JOIN essay_version v ON v.id = c.version_id
            JOIN essay e ON e.id = v.essay_id
            WHERE c.status = 'ASKED' AND e.student_id = #{student}""")
    List<Long> invited(long student);

    record Shared(Long id, Long assignmentId, Long studentId, String topic, LocalDateTime dueAt, String title, String content, String note,
                  LocalDateTime decidedAt, Integer handed) {
    }
}
