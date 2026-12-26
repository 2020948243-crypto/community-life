package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.dto.ShopItemVO;
import com.community.life.entity.Item;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ItemMapper extends BaseMapper<Item> {

    /**
     * 店铺上架商品 + 库存：一条 left join 查完，避免逐条查库存 N+1。
     * 没有库存记录的历史商品按 stock=0 返回。
     */
    @Select("select i.id, i.name, i.price_in_cent, i.image, coalesce(s.stock, 0) as stock "
            + "from t_item i left join t_item_stock s on s.item_id = i.id "
            + "where i.shop_id = #{shopId} and i.status = 1 "
            + "order by i.id")
    List<ShopItemVO> selectShopItems(@Param("shopId") Long shopId);
}
