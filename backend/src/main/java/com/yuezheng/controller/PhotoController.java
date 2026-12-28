package com.yuezheng.controller;

import com.yuezheng.config.Me;
import com.yuezheng.service.PhotoService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/** 手写稿照片。学生传自己的；老师替学生录入时，带上学生编号。 */
@RestController
@RequiredArgsConstructor
public class PhotoController {
    private final PhotoService photos;

    @GetMapping("/api/photos/{id}")
    ResponseEntity<byte[]> image(@PathVariable long id) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore()).body(photos.image(id));
    }

    @GetMapping("/api/student/assignments/{id}/photos")
    List<Map<String, Object>> mine(@PathVariable long id) {
        return photos.waiting(id, Me.now().id());
    }

    @PostMapping("/api/student/assignments/{id}/photos")
    Map<String, Object> add(@PathVariable long id, @RequestBody JsonNode body) {
        return photos.add(id, Me.now().id(), body);
    }

    @DeleteMapping("/api/student/assignments/{id}/photos/{photo}")
    void remove(@PathVariable long id, @PathVariable long photo) {
        photos.remove(id, Me.now().id(), photo);
    }

    @GetMapping("/api/teacher/assignments/{id}/students/{student}/photos")
    List<Map<String, Object>> theirs(@PathVariable long id, @PathVariable long student) {
        return photos.waiting(id, student);
    }

    @PostMapping("/api/teacher/assignments/{id}/students/{student}/photos")
    Map<String, Object> addFor(@PathVariable long id, @PathVariable long student, @RequestBody JsonNode body) {
        return photos.add(id, student, body);
    }

    @DeleteMapping("/api/teacher/assignments/{id}/students/{student}/photos/{photo}")
    void removeFor(@PathVariable long id, @PathVariable long student, @PathVariable long photo) {
        photos.remove(id, student, photo);
    }
}
