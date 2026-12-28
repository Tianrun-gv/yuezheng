package com.yuezheng.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.common.Json;
import com.yuezheng.config.Me;
import com.yuezheng.entity.Photo;
import com.yuezheng.entity.User;
import com.yuezheng.mapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.*;

/** 手写稿照片：识别成文字，由人校对后再交。照片只有写的人和自己班的老师能看。 */
@Service
@RequiredArgsConstructor
public class PhotoService {
    static final int PAGES = 6, SIZE = 3 * 1024 * 1024;
    private final Access access;
    private final PhotoMapper photos;
    private final ClazzMemberMapper members;
    private final UserMapper users;
    private final AssignmentMapper assignments;
    private final AiClient ai;

    /** 传一页并识别。带上 replace 时换掉原来那页，识别没成功就不动它。识别要几十秒，不能放在事务里。 */
    public Map<String, Object> add(long assignmentId, long student, JsonNode body) {
        own(assignmentId, student);
        byte[] image = jpeg(body);
        Long old = Json.none(body.get("replace")) ? null : Input.id(body, "replace", "照片");
        if (old != null) page(assignmentId, student, old);
        else if (photos.selectCount(pending(assignmentId, student)) >= PAGES) throw ApiException.conflict("一篇最多传 " + PAGES + " 页");
        JsonNode found = ai.read(image);
        Photo p = old == null ? new Photo() : page(assignmentId, student, old);
        p.setAssignmentId(assignmentId);
        p.setStudentId(student);
        p.setUploaderId(Me.now().id());
        p.setImage(image);
        p.setFound(Json.write(Map.of("title", found.path("title").asString(), "text", found.path("text").asString(), "doubts", found.path("doubts"))));
        p.setCreatedAt(LocalDateTime.now());
        if (old == null) photos.insert(p);
        else if (photos.update(p, pending(assignmentId, student).eq(Photo::getId, old)) == 0) throw ApiException.missing("这张照片");
        return shown(p);
    }

    private Photo page(long assignmentId, long student, long id) {
        Photo p = photos.selectOne(pending(assignmentId, student).eq(Photo::getId, id));
        if (p == null) throw ApiException.missing("这张照片");
        return p;
    }

    /** 传了还没交的几页。 */
    public List<Map<String, Object>> waiting(long assignmentId, long student) {
        own(assignmentId, student);
        return photos.selectList(pending(assignmentId, student).select(Photo::getId, Photo::getFound).orderByAsc(Photo::getId)).stream().map(PhotoService::shown).toList();
    }

    public void remove(long assignmentId, long student, long id) {
        own(assignmentId, student);
        if (photos.delete(pending(assignmentId, student).eq(Photo::getId, id)) == 0) throw ApiException.missing("这张照片");
    }

    /** 照片原图。 */
    public byte[] image(long id) {
        Photo p = photos.selectById(id);
        Me me = Me.now();
        boolean mine = p != null && p.getStudentId() == me.id() && (p.getVersionId() != null || p.getUploaderId() == me.id());
        boolean teach = p != null && me.role().equals("TEACHER") && (p.getVersionId() != null || p.getUploaderId() == me.id())
                && members.belongs(assignments.selectById(p.getAssignmentId()).getClazzId(), me.id()) > 0;
        if (!mine && !teach) throw ApiException.missing("这张照片");
        return p.getImage();
    }

    List<Long> of(long versionId) {
        return photos.selectList(Wrappers.<Photo>lambdaQuery().select(Photo::getId).eq(Photo::getVersionId, versionId).orderByAsc(Photo::getId)).stream().map(Photo::getId).toList();
    }

    /** 交作文时，把自己传的几页跟这一版放在一起。 */
    @Transactional
    public void attach(long assignmentId, long student, long versionId) {
        photos.update(Wrappers.<Photo>lambdaUpdate().set(Photo::getVersionId, versionId)
                .eq(Photo::getAssignmentId, assignmentId).eq(Photo::getStudentId, student).eq(Photo::getUploaderId, Me.now().id()).isNull(Photo::getVersionId));
    }

    private static LambdaQueryWrapper<Photo> pending(long assignmentId, long student) {
        return Wrappers.<Photo>lambdaQuery().eq(Photo::getAssignmentId, assignmentId).eq(Photo::getStudentId, student).eq(Photo::getUploaderId, Me.now().id()).isNull(Photo::getVersionId);
    }

    private void own(long assignmentId, long student) {
        long clazz = access.assignment(assignmentId).getClazzId();
        if (student == Me.now().id()) return;
        User u = users.selectById(student);
        if (u == null || !u.getRole().equals("STUDENT") || members.belongs(clazz, student) == 0) throw ApiException.missing("这位学生");
    }

    private static Map<String, Object> shown(Photo p) {
        return Map.of("id", p.getId(), "found", Json.read(p.getFound()));
    }

    /** 页面会先把照片转成 JPEG，顺便去掉拍摄地点。 */
    private static byte[] jpeg(JsonNode body) {
        String s = Input.text(body, "image", SIZE / 3 * 4 + 100, "照片", true), head = "data:image/jpeg;base64,";
        byte[] b = {};
        if (s.startsWith(head)) try {
            b = Base64.getDecoder().decode(s.substring(head.length()));
        } catch (IllegalArgumentException ignored) {
            // 下面统一报错
        }
        if (b.length < 100 || (b[0] & 0xff) != 0xff || (b[1] & 0xff) != 0xd8) throw ApiException.bad("照片要用 JPEG 格式");
        return b;
    }
}
