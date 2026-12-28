package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("publication")
public class Publication {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long versionId;
    private String content;
    private Integer finalScore;
    private Long teacherId;
    private LocalDateTime publishedAt;
}
