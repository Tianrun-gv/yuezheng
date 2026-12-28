package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("recheck")
public class Recheck {
    @TableId(type = IdType.INPUT)
    private Long versionId;
    private Long baseId;
    private String content;
    private String teacher;
    private LocalDateTime createdAt;
}
