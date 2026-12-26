package com.community.life.common;

/**
 * 当前登录用户上下文。
 * <p>
 * 用 ThreadLocal 保存，由 AuthInterceptor 在请求进入时写入、在 afterCompletion 中清除。
 * 不清除会导致线程池复用时的用户串号，这是 ThreadLocal 最经典的坑。
 */
public final class UserContext {

    private static final ThreadLocal<Long> USER_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> ROLE = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(Long userId, String role) {
        USER_ID.set(userId);
        ROLE.set(role);
    }

    public static Long getUserId() {
        Long id = USER_ID.get();
        if (id == null) {
            throw new BizException(401, "未登录");
        }
        return id;
    }

    /**
     * 可选获取当前用户 id：公开接口（如笔记列表）用它判断是否带了 token，
     * 匿名时返回 null，不抛 401。
     */
    public static Long getUserIdOrNull() {
        return USER_ID.get();
    }

    public static String getRole() {
        return ROLE.get();
    }

    public static void clear() {
        USER_ID.remove();
        ROLE.remove();
    }
}
