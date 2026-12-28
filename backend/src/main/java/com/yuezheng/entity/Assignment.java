package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("assignment")
public class Assignment {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long topicId;
    private Long clazzId;
    private Long teacherId;
    private LocalDateTime dueAt;
    private Boolean timed;
    private Boolean allowGuide;
    private LocalDateTime createdAt;
}
