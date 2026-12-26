package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.User;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface UserMapper extends BaseMapper<User> {

    /** 签到加积分：一条 update 原子累加，避免先查再改的并发覆盖 */
    @org.apache.ibatis.annotations.Update(
            "update t_user set points = points + #{reward} where id = #{userId}")
    int addPoints(@org.apache.ibatis.annotations.Param("userId") Long userId,
                  @org.apache.ibatis.annotations.Param("reward") int reward);
}
