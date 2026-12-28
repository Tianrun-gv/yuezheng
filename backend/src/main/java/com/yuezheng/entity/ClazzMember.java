package com.yuezheng.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("clazz_member")
public class ClazzMember {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long clazzId;
    private Long userId;
}
