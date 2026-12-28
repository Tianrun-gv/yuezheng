package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("guide_message")
public class GuideMessage {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long assignmentId;
    private Long studentId;
    private Integer n;
    private String who;
    private String kind;
    private String content;
    private String question;
    private String ref;
    private String steps;
    private LocalDateTime createdAt;
}
