package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("ai_draft_item")
public class AiDraftItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long draftId;
    private String dim;
    private Integer score;
    private String reason;
}
