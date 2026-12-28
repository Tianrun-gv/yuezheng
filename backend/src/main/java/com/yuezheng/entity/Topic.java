package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("topic")
public class Topic {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String code;
    private Long ownerId;
    private String name;
    private String genre;
    private Integer minChars;
    private String material;
    private String requirements;
    private String source;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
