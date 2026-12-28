package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ai_draft")
public class AiDraft {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long versionId;
    private String status;
    private String flags;
    private String content;
    private String evidence;
    private String model;
    private String grader;
    private String recordedAt;
    private LocalDateTime createdAt;
}
