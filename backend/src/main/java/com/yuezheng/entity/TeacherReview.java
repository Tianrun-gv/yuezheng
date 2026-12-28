package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("teacher_review")
public class TeacherReview {
    @TableId(type = IdType.INPUT)
    private Long versionId;
    private Boolean accepted;
    private Integer punct;
    private Boolean showStem;
    private String note;
    private String offTypos;
    private String moreTypos;
    private String offAdvice;
    private String outcome;
    private LocalDateTime updatedAt;
}
