package com.yuezheng.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yuezheng.entity.Question;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface QuestionMapper extends BaseMapper<Question> {
    /** 一篇作文各版的疑问，从早到晚。 */
    @Select("SELECT q.* FROM question q JOIN essay_version v ON v.id = q.version_id WHERE v.essay_id = #{essay} ORDER BY q.id")
    List<Question> ofEssay(long essay);

    /** 这位老师的班里还没回复的疑问。已经不在班里的学生不算。 */
    @Select("""
            SELECT e.assignment_id, e.student_id
            FROM question q
            JOIN essay_version v ON v.id = q.version_id
            JOIN essay e ON e.id = v.essay_id
            JOIN assignment a ON a.id = e.assignment_id
            JOIN clazz_member t ON t.clazz_id = a.clazz_id AND t.user_id = #{teacher}
            JOIN clazz_member s ON s.clazz_id = a.clazz_id AND s.user_id = e.student_id
            WHERE q.reply IS NULL""")
    List<Open> open(long teacher);

    /** 我各次作业最近一条疑问有没有回复，旧的在前。 */
    @Select("""
            SELECT e.assignment_id, CASE WHEN q.reply IS NULL THEN 0 ELSE 1 END AS replied
            FROM question q
            JOIN essay_version v ON v.id = q.version_id
            JOIN essay e ON e.id = v.essay_id
            WHERE e.student_id = #{student} ORDER BY q.id""")
    List<Mine> mine(long student);

    record Open(Long assignmentId, Long studentId) {
    }

    record Mine(Long assignmentId, Integer replied) {
    }
}
