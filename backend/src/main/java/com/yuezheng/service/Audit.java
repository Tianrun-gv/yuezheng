package com.yuezheng.service;

import com.yuezheng.config.Me;
import com.yuezheng.entity.AuditLog;
import com.yuezheng.mapper.AuditLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/** 操作记录，只增不改。 */
@Service
@RequiredArgsConstructor
public class Audit {
    private final AuditLogMapper logs;

    /** 这件事和哪个班、哪篇、哪道题有关，没有就填 null。 */
    public record About(Long clazzId, Long versionId, Long topicId, String target) {
        public static About of(String target) {
            return new About(null, null, null, target);
        }
    }

    public void me(String event, About about, String detail) {
        Me me = Me.now();
        write(me.id(), me.name(), event, about, detail);
    }

    public void ai(String event, About about, String detail) {
        write(null, "AI", event, about, detail);
    }

    private void write(Long id, String who, String event, About about, String detail) {
        AuditLog x = new AuditLog();
        x.setWhoId(id);
        x.setWho(who);
        x.setEvent(event);
        x.setClazzId(about.clazzId());
        x.setVersionId(about.versionId());
        x.setTopicId(about.topicId());
        x.setTarget(cut(about.target(), 120));
        x.setDetail(cut(detail, 1000));
        x.setCreatedAt(LocalDateTime.now());
        logs.insert(x);
    }

    static String cut(String s, int n) {
        return s == null ? "" : s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }
}
