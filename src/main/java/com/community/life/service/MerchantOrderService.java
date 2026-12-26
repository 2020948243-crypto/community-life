package com.community.life.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.MerchantOrderListVO;
import com.community.life.dto.MerchantOrderVO;
import com.community.life.entity.Item;
import com.community.life.entity.Shop;
import com.community.life.entity.ShopOrder;
import com.community.life.enums.OrderStatus;
import com.community.life.mapper.ItemMapper;
import com.community.life.mapper.ShopMapper;
import com.community.life.mapper.ShopOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 商户订单视角：列表、接单、完成。
 * <p>
 * 接单/完成故意不加 @Transactional：CAS 返回 0 后需要在自动提交的新语句里重新读状态。
 * 如果整个方法在 REPEATABLE READ 事务里，并发失败方会读到旧快照 PAID，
 * 误判成「当前状态不能接单」，而实际应该是幂等成功。
 */
@Service
@RequiredArgsConstructor
public class MerchantOrderService {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final ShopOrderMapper orderMapper;
    private final ShopMapper shopMapper;
    private final ItemMapper itemMapper;
    private final ShopService shopService;

    public MerchantOrderListVO listMerchantOrders(String status, Long lastId, int limit) {
        Long userId = UserContext.getUserId();
        List<Long> shopIds = "ADMIN".equals(UserContext.getRole())
                ? shopMapper.selectAllIds()
                : shopMapper.selectIdsByMerchantId(userId);
        if (shopIds == null || shopIds.isEmpty()) {
            return new MerchantOrderListVO(Collections.emptyList(), null);
        }

        int pageSize = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        String normalizedStatus = (status == null || status.isBlank()) ? null : status.trim();
        List<ShopOrder> orders = orderMapper.selectMerchantOrders(
                shopIds, normalizedStatus, lastId, pageSize);
        if (orders.isEmpty()) {
            return new MerchantOrderListVO(Collections.emptyList(), null);
        }

        List<Long> itemIds = orders.stream()
                .map(ShopOrder::getItemId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, String> itemNameMap = itemIds.isEmpty()
                ? Collections.emptyMap()
                : itemMapper.selectBatchIds(itemIds).stream()
                        .collect(Collectors.toMap(Item::getId, Item::getName));

        List<MerchantOrderVO> list = new ArrayList<>(orders.size());
        for (ShopOrder order : orders) {
            MerchantOrderVO vo = new MerchantOrderVO();
            vo.setOrderNo(order.getOrderNo());
            vo.setStatus(order.getStatus());
            vo.setItemId(order.getItemId());
            vo.setItemName(itemNameMap.get(order.getItemId()));
            vo.setQuantity(order.getQuantity());
            vo.setAmountInCent(order.getAmountInCent());
            vo.setCreateTime(order.getCreateTime());
            vo.setPayTime(order.getPayTime());
            vo.setAcceptTime(order.getAcceptTime());
            vo.setCompleteTime(order.getCompleteTime());
            list.add(vo);
        }

        Long nextCursor = orders.size() == pageSize
                ? orders.get(orders.size() - 1).getId() : null;
        return new MerchantOrderListVO(list, nextCursor);
    }

    /** 接单：PAID -> ACCEPTED；重复接单幂等成功，其它状态 400 */
    public void accept(String orderNo) {
        ShopOrder order = requireOrder(orderNo);
        assertCanOperate(order);

        int affected = orderMapper.casToAccepted(order.getId());
        if (affected == 1) {
            return;
        }
        // CAS 失败后自动提交模式下重新读，能看到并发赢家已提交的最新状态
        ShopOrder latest = orderMapper.selectById(order.getId());
        if (latest == null) {
            throw new BizException(404, "订单不存在");
        }
        if (OrderStatus.ACCEPTED.name().equals(latest.getStatus())) {
            return;
        }
        throw new BizException(400, "当前订单状态不能接单");
    }

    /** 完成：ACCEPTED -> COMPLETED；重复完成幂等成功，其它状态 400 */
    public void complete(String orderNo) {
        ShopOrder order = requireOrder(orderNo);
        assertCanOperate(order);

        int affected = orderMapper.casToCompleted(order.getId());
        if (affected == 1) {
            return;
        }
        ShopOrder latest = orderMapper.selectById(order.getId());
        if (latest == null) {
            throw new BizException(404, "订单不存在");
        }
        if (OrderStatus.COMPLETED.name().equals(latest.getStatus())) {
            return;
        }
        throw new BizException(400, "当前订单状态不能完成");
    }

    private ShopOrder requireOrder(String orderNo) {
        ShopOrder order = orderMapper.selectOne(
                new LambdaQueryWrapper<ShopOrder>().eq(ShopOrder::getOrderNo, orderNo));
        if (order == null) {
            throw new BizException(404, "订单不存在");
        }
        return order;
    }

    /** 复用店铺归属校验：非 ADMIN 只能操作自己店铺的订单 */
    private void assertCanOperate(ShopOrder order) {
        Shop shop = shopService.requireShop(order.getShopId());
        shopService.assertOwnedByCurrentUser(shop);
    }
}
