package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("topic_exemplar")
public class TopicExemplar {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long topicId;
    private Integer seq;
    private String title;
    private String content;
    private String grade;
    private String note;
    private String source;
}
