package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("teacher_review_item")
public class TeacherReviewItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long versionId;
    private String dim;
    private Integer score;
    private String comment;
    private String reason;
    private String note;
}
