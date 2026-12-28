package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("showcase")
public class Showcase {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long versionId;
    private Long teacherId;
    private String note;
    private String status;
    private LocalDateTime askedAt;
    private LocalDateTime decidedAt;
}
