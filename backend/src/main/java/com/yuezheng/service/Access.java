package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.config.Me;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 谁能碰哪条数据，都在这里判断：老师只能碰自己班的，学生只能碰自己的。 */
@Service
@RequiredArgsConstructor
public class Access {
    private final ClazzMemberMapper members;
    private final AssignmentMapper assignments;
    private final EssayMapper essays;
    private final EssayVersionMapper versions;
    private final TopicMapper topics;
    private final UserMapper users;

    /** 一版作文，连同它属于哪里。 */
    public record Paper(EssayVersion version, Essay essay, Assignment assignment) {
    }

    public void inClazz(long clazz) {
        if (members.belongs(clazz, Me.now().id()) == 0) throw ApiException.missing("这个班");
    }

    public Assignment assignment(long id) {
        Assignment a = assignments.selectById(id);
        if (a == null || members.belongs(a.getClazzId(), Me.now().id()) == 0) throw ApiException.missing("这次作业");
        return a;
    }

    /** 老师看一版作文。lock 为 true 时锁住，准备修改。 */
    public Paper paper(long versionId, boolean lock) {
        EssayVersion v = lock ? versions.lock(versionId) : versions.selectById(versionId);
        if (v == null) throw ApiException.missing("这篇作文");
        Essay e = essays.selectById(v.getEssayId());
        Assignment a = assignments.selectById(e.getAssignmentId());
        if (members.belongs(a.getClazzId(), Me.now().id()) == 0) throw ApiException.missing("这篇作文");
        return new Paper(v, e, a);
    }

    /** 学生自己的一版作文，n 为 null 时取最新一版。会锁住，准备修改。 */
    public Paper mine(long assignmentId, Integer n) {
        Assignment a = assignment(assignmentId);
        Essay e = essays.selectOne(Wrappers.<Essay>lambdaQuery().eq(Essay::getAssignmentId, assignmentId).eq(Essay::getStudentId, Me.now().id()));
        EssayVersion v = e == null ? null : versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, e.getId())
                .eq(n != null, EssayVersion::getN, n).orderByDesc(EssayVersion::getN).last("LIMIT 1")).stream().findFirst().orElse(null);
        if (v == null) throw ApiException.missing("这篇作文");
        return new Paper(versions.lock(v.getId()), e, a);
    }

    /** 写操作记录用：哪个班、哪篇、谁的第几版。 */
    Audit.About about(Paper p) {
        return new Audit.About(p.assignment().getClazzId(), p.version().getId(), p.assignment().getTopicId(),
                users.selectById(p.essay().getStudentId()).getName() + "，《" + topics.selectById(p.assignment().getTopicId()).getName() + "》第 " + p.version().getN() + " 版");
    }

    /** 能看的题目：内置的和自己建的。 */
    public Topic topic(long id) {
        Topic t = topics.selectById(id);
        if (t == null || t.getOwnerId() != null && t.getOwnerId() != Me.now().id()) throw ApiException.missing("这道题");
        return t;
    }

    public Topic ownTopic(long id) {
        Topic t = topic(id);
        if (t.getOwnerId() == null) throw new ApiException(403, "内置的题目不能直接改，请先复制一份");
        return t;
    }
}
