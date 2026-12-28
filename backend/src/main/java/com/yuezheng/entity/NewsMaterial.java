package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("news_material")
public class NewsMaterial {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String title;
    private String source;
    private String url;
    private LocalDate publishedOn;
    private String themes;
    private String status;
    private LocalDateTime updatedAt;
}
