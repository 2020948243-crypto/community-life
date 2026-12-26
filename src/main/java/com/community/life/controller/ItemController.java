package com.community.life.controller;

import com.community.life.annotation.RequireRole;
import com.community.life.common.Result;
import com.community.life.dto.CreateItemRequest;
import com.community.life.dto.UpdateItemRequest;
import com.community.life.dto.UpdateStockRequest;
import com.community.life.enums.UserRole;
import com.community.life.service.ItemService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/item")
@RequiredArgsConstructor
public class ItemController {

    private final ItemService itemService;

    @PostMapping
    @RequireRole({UserRole.MERCHANT, UserRole.ADMIN})
    public Result<Long> create(@Valid @RequestBody CreateItemRequest req) {
        return Result.ok(itemService.create(req));
    }

    @PutMapping("/{id}")
    @RequireRole({UserRole.MERCHANT, UserRole.ADMIN})
    public Result<Void> update(@PathVariable Long id,
                               @Valid @RequestBody UpdateItemRequest req) {
        itemService.update(id, req);
        return Result.ok();
    }

    @PutMapping("/{id}/stock")
    @RequireRole({UserRole.MERCHANT, UserRole.ADMIN})
    public Result<Integer> updateStock(@PathVariable Long id,
                                       @Valid @RequestBody UpdateStockRequest req) {
        return Result.ok(itemService.updateStock(id, req));
    }
}
