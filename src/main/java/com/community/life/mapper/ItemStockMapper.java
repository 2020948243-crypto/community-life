package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.ItemStock;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ItemStockMapper extends BaseMapper<ItemStock> {

    /**
     * 条件更新扣减库存 —— 这是整个项目最重要的一条 SQL。
     * <p>
     * 把「判断库存够不够」和「扣减」压进同一条语句，
     * 由数据库的行锁保证原子性。返回 0 表示库存不足（或商品不存在）。
     * <p>
     * 不要写成 select -> if(stock >= qty) -> update 的写法：
     * 两个线程同时读到 1，都会通过判断，最后超卖 1 件。
     * 这就是「先查再改」在并发下的经典失效。
     * <p>
     * 也不要依赖 stock >= 0 的 check 约束兜底：它只会把错误从「超卖」
     * 变成「抛异常」，请求照样失败，还得额外捕获。
     */
    @Update("update t_item_stock set stock = stock - #{quantity} "
            + "where item_id = #{itemId} and stock >= #{quantity}")
    int deduct(@Param("itemId") Long itemId, @Param("quantity") Integer quantity);

    /**
     * 回滚库存（关单时用）。这里是加法，加回去一定成功，不需要条件。
     * 但要注意幂等：关单动作本身必须靠订单状态 CAS 保证只执行一次，
     * 否则库存会被加两遍。
     */
    @Update("update t_item_stock set stock = stock + #{quantity} where item_id = #{itemId}")
    int restore(@Param("itemId") Long itemId, @Param("quantity") Integer quantity);

    /** 历史数据可能没有库存行：先 insert ignore 再 update，保证绝对值设置一定生效 */
    @Insert("insert ignore into t_item_stock(item_id, stock) values (#{itemId}, 0)")
    int insertIgnore(@Param("itemId") Long itemId);

    /** 商户库存管理：绝对值设置，不是扣减（扣减走 deduct 条件更新） */
    @Update("update t_item_stock set stock = #{stock} where item_id = #{itemId}")
    int updateStockAbsolute(@Param("itemId") Long itemId, @Param("stock") int stock);
}
