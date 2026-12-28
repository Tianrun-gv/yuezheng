package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("question")
public class Question {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long versionId;
    private String about;
    private String content;
    private LocalDateTime askedAt;
    private String reply;
    private Long teacherId;
    private LocalDateTime repliedAt;
}
