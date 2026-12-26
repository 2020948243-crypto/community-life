package com.community.life.annotation;

import com.community.life.enums.UserRole;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口级角色要求。
 * <p>
 * 放在方法或类上，由 AuthInterceptor 在请求进入时校验。
 * 相比在 Service 里写 if(role != ADMIN) 的好处：
 * 1. 权限声明和业务代码分离，改权限不用动业务逻辑；
 * 2. 一眼能看出这个接口谁能调，便于审计。
 * <p>
 * 注解带 RUNTIME 才能在运行时通过反射读到 —— 这是自定义注解最常见的坑
 * （写成 CLASS 就只能被编译期处理，反射读不到）。
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequireRole {

    /** 允许的角色，任意一个匹配即通过 */
    UserRole[] value();
}
