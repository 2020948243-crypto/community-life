package com.community.life.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MybatisPlusConfig {

    /**
     * 分页插件。
     * 没有这个 Bean，Page 查询会退化成「查全表再内存分页」——
     * 数据量小的时候完全看不出问题，上线后就是慢查询。
     * <p>
     * 注意这里【没有】加 OptimisticLockerInnerInterceptor（@Version 乐观锁插件）：
     * 本项目的库存扣减用的是「update ... where stock >= ?」条件更新，
     * 一条 SQL 就完成了判断+扣减，比「查出来比较版本号再 update」少一次往返，
     * 也不会有版本号冲突重试的问题。
     * 乐观锁插件适合「读到对象、在内存里改一堆字段、再整体写回」的场景。
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}
