package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.Shop;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ShopMapper extends BaseMapper<Shop> {

    /** 商户名下所有店铺 id，用于商户订单列表过滤 */
    @Select("select id from t_shop where merchant_id = #{merchantId} order by id")
    List<Long> selectIdsByMerchantId(@Param("merchantId") Long merchantId);

    /** ADMIN 查看全部订单时取全部店铺 id */
    @Select("select id from t_shop order by id")
    List<Long> selectAllIds();
}
