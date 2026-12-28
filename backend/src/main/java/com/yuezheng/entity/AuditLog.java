package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("audit_log")
public class AuditLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long whoId;
    private String who;
    private String event;
    private Long clazzId;
    private Long versionId;
    private Long topicId;
    private String target;
    private String detail;
    private LocalDateTime createdAt;
}
