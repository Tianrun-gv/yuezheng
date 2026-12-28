package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("agent_run")
public class AgentRun {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long versionId;
    private String kind;
    private String status;
    private String verdict;
    private String result;
    private Integer calls;
    private BigDecimal seconds;
    private String model;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
