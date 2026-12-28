package com.yuezheng.service;

import com.yuezheng.common.Json;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.*;

/** 把一份 AI 草稿存下来，老师的意见从头开始。要在事务里用。 */
@Component
@RequiredArgsConstructor
public class DraftStore {
    private final AiDraftMapper drafts;
    private final AiDraftItemMapper items;
    private final EssayVersionMapper versions;
    private final ReviewStore store;

    /** look 是复核 agent 的结果，只留它找到的原句。它的结论没过安全线，不给老师看。 */
    void put(EssayVersion v, JsonNode draft, JsonNode look, String recordedAt) {
        AiDraft d = new AiDraft();
        d.setVersionId(v.getId());
        d.setStatus(draft.path("status").asString());
        List<String> codes = new ArrayList<>();
        draft.path("flags").forEach(f -> codes.add(f.path("code").asString()));
        d.setFlags(String.join(",", codes));
        d.setContent(Json.write(draft));
        d.setEvidence(look != null && look.path("ok").asBoolean() ? Json.write(look.path("evidence")) : null);
        d.setModel(draft.path("model").asString());
        d.setGrader(draft.path("version").asString());
        d.setRecordedAt(recordedAt);
        d.setCreatedAt(LocalDateTime.now());
        drafts.insert(d);
        for (Map.Entry<String, JsonNode> x : draft.path("items").properties()) {
            AiDraftItem i = new AiDraftItem();
            i.setDraftId(d.getId());
            i.setDim(x.getKey());
            i.setScore(x.getValue().path("score").asInt());
            i.setReason(Audit.cut(x.getValue().path("reason").asString(), 600));
            items.insert(i);
        }
        v.setDraftId(d.getId());
        v.setStatus("done");
        v.setMessage(null);
        versions.updateById(v);
        store.reset(v.getId());
        store.settle(v.getId(), draft);
    }
}
