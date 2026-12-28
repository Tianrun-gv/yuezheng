package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("topic_card")
public class TopicCard {
    @TableId(type = IdType.INPUT)
    private Long topicId;
    private String content;
    private String author;
    private String topicHash;
    private LocalDateTime updatedAt;
}
