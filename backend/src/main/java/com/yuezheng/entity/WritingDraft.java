package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("writing_draft")
public class WritingDraft {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long assignmentId;
    private Long studentId;
    private String title;
    private String content;
    private LocalDateTime updatedAt;
}
