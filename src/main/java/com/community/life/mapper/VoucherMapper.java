package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.Voucher;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface VoucherMapper extends BaseMapper<Voucher> {

    /**
     * 账面库存扣减。注意条件和商品库存一样，把判断压进 where。
     * 返回 0 表示账面已扣完 —— 说明 Redis 和 DB 数据不一致了，
     * 这种情况要打日志告警，而不是静默失败。
     */
    @Update("update t_voucher set stock = stock - 1 where id = #{id} and stock > 0")
    int deductStock(@Param("id") Long id);
}
