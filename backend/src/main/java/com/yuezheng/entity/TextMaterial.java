package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("text_material")
public class TextMaterial {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String title;
    private String author;
    private String book;
    private String themes;
    private String about;
    private Boolean enabled;
    private String checkedBy;
    private LocalDateTime updatedAt;
}
