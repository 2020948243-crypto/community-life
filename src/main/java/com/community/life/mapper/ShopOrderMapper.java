package com.community.life.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.community.life.entity.ShopOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ShopOrderMapper extends BaseMapper<ShopOrder> {

    /**
     * 用 status 本身做 CAS：只有当前还是 fromStatus，才迁到 toStatus。
     * 返回 0 说明别人已经改过了 —— 在关单场景里这恰恰是「幂等命中」，
     * 不是错误，直接返回成功即可。
     * <p>
     * 对比「update ... where id=?」：后者没有条件，两个线程同时关单，
     * 库存会被回滚两次，用户凭空多出库存。
     */
    @Update("update t_shop_order set status = #{toStatus}, close_time = now(), update_time = now() "
            + "where id = #{id} and status = #{fromStatus}")
    int casStatus(@Param("id") Long id,
                  @Param("fromStatus") String fromStatus,
                  @Param("toStatus") String toStatus);

    /** 支付回调专用的 CAS：顺带写 pay_time */
    @Update("update t_shop_order set status = 'PAID', pay_time = now(), update_time = now() "
            + "where id = #{id} and status = 'CREATED'")
    int casToPaid(@Param("id") Long id);

    /**
     * 超时关单的扫表兜底。
     * 走 idx_order_close(status, create_time)，避免全表扫。
     * limit 限制单批数量，防止一次捞出几十万行把内存打爆。
     */
    @Select("select * from t_shop_order "
            + "where status = 'CREATED' and create_time < #{deadline} "
            + "order by id limit #{limit}")
    List<ShopOrder> selectTimeoutOrders(@Param("deadline") LocalDateTime deadline,
                                        @Param("limit") int limit);

    /** 幂等查询：同一用户同一幂等键，最多一条（唯一索引保证） */
    @Select("select * from t_shop_order where user_id = #{userId} and idem_key = #{idemKey}")
    ShopOrder selectByIdemKey(@Param("userId") Long userId, @Param("idemKey") String idemKey);

    /** 商户接单：PAID -> ACCEPTED，顺带写 accept_time */
    @Update("update t_shop_order set status = 'ACCEPTED', accept_time = now(), update_time = now() "
            + "where id = #{id} and status = 'PAID'")
    int casToAccepted(@Param("id") Long id);

    /** 商户完成订单：ACCEPTED -> COMPLETED，顺带写 complete_time */
    @Update("update t_shop_order set status = 'COMPLETED', complete_time = now(), update_time = now() "
            + "where id = #{id} and status = 'ACCEPTED'")
    int casToCompleted(@Param("id") Long id);

    /**
     * 商户订单列表：游标分页（id desc），status 可选。
     * shopIds 由 Service 保证非空；避免拼出非法的 in () 。
     */
    @Select("<script>"
            + "select * from t_shop_order where shop_id in "
            + "<foreach collection='shopIds' item='shopId' open='(' separator=',' close=')'>#{shopId}</foreach> "
            + "<if test=\"status != null and status != ''\"> and status = #{status}</if> "
            + "<if test=\"lastId != null\"> and id &lt; #{lastId}</if> "
            + "order by id desc limit #{limit}"
            + "</script>")
    List<ShopOrder> selectMerchantOrders(@Param("shopIds") List<Long> shopIds,
                                         @Param("status") String status,
                                         @Param("lastId") Long lastId,
                                         @Param("limit") int limit);
}
