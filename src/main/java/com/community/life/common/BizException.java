package com.community.life.common;

import lombok.Getter;

/**
 * 业务异常。
 * <p>
 * 继承 RuntimeException 的原因：
 * 1. 受检异常会污染整条调用链的签名；
 * 2. Spring 的 @Transactional 默认只对 RuntimeException 回滚，
 *    若继承 Exception，抛异常时事务不回滚，会留下半截数据。
 */
@Getter
public class BizException extends RuntimeException {

    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public BizException(String message) {
        this(400, message);
    }
}
