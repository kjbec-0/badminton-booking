package com.zkw.badminton.common;

import jakarta.servlet.http.HttpServletRequest;

/** 读取拦截器写入的登录用户；未启用鉴权（attribute 为空）时退化为信任请求参数。 */
public final class AuthContext {
    public static final String ATTR = "authUserId";

    private AuthContext() {}

    public static Long current(HttpServletRequest request) {
        Object v = request.getAttribute(ATTR);
        return v instanceof Long l ? l : null;
    }

    /** 请求里声明的 userId 必须与登录用户一致。 */
    public static void requireSame(HttpServletRequest request, Long userId) {
        Long cur = current(request);
        if (cur != null && !cur.equals(userId)) {
            throw new BizException(403, "登录用户与请求中的 userId 不一致");
        }
    }

    /** 以登录用户为准；参数可省略，若提供则必须一致。 */
    public static Long resolve(HttpServletRequest request, Long paramUserId) {
        Long cur = current(request);
        if (cur == null) {
            if (paramUserId == null) {
                throw new BizException(400, "userId 不能为空");
            }
            return paramUserId;
        }
        if (paramUserId != null && !cur.equals(paramUserId)) {
            throw new BizException(403, "登录用户与请求中的 userId 不一致");
        }
        return cur;
    }
}
