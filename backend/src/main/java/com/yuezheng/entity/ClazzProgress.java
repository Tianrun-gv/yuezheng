package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("clazz_progress")
public class ClazzProgress {
    @TableId(type = IdType.INPUT)
    private Long clazzId;
    private String book;
    private LocalDateTime updatedAt;
}
