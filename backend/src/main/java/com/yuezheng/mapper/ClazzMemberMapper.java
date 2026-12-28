package com.yuezheng.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yuezheng.entity.ClazzMember;
import com.yuezheng.entity.Clazz;
import com.yuezheng.entity.User;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface ClazzMemberMapper extends BaseMapper<ClazzMember> {
    @Select("SELECT c.* FROM clazz c JOIN clazz_member m ON m.clazz_id = c.id WHERE m.user_id = #{user} ORDER BY c.id")
    List<Clazz> clazzesOf(long user);

    @Select("SELECT u.* FROM sys_user u JOIN clazz_member m ON m.user_id = u.id WHERE m.clazz_id = #{clazz} AND u.role = #{role} AND u.enabled = TRUE ORDER BY u.id")
    List<User> people(long clazz, String role);

    @Select("SELECT COUNT(*) FROM clazz_member WHERE clazz_id = #{clazz} AND user_id = #{user}")
    int belongs(long clazz, long user);
}
