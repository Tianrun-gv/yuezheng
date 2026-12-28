package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("essay_version")
public class EssayVersion {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long essayId;
    private Integer n;
    private String title;
    private String content;
    private String status;
    private String message;
    private Integer tries;
    private String feedback;
    private Long draftId;
    private Long publicationId;
    private LocalDateTime submittedAt;
}
