package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.SignRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface SignRecordMapper extends BaseMapper<SignRecord> {

    /** 查最近一段时间的签到日期（倒序），用于 Java 侧计算连续签到天数 */
    @Select("select sign_date from t_sign_record "
            + "where user_id = #{userId} and sign_date between #{startDate} and #{endDate} "
            + "order by sign_date desc")
    List<LocalDate> selectDatesBetween(@Param("userId") Long userId,
                                       @Param("startDate") LocalDate startDate,
                                       @Param("endDate") LocalDate endDate);

    /** 当月签到次数，Redis bitmap 不存在或异常时的 DB 回退统计 */
    @Select("select count(*) from t_sign_record "
            + "where user_id = #{userId} and sign_date between #{startDate} and #{endDate}")
    int countBetween(@Param("userId") Long userId,
                     @Param("startDate") LocalDate startDate,
                     @Param("endDate") LocalDate endDate);
}
